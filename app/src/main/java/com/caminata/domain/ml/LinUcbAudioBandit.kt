package com.caminata.domain.ml

import com.caminata.domain.model.AudioArmBucket
import com.caminata.domain.model.AudioTrack
import com.caminata.domain.model.MlModelState
import com.caminata.domain.model.WalkMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Disjoint LinUCB Contextual Bandit for 100% offline audio bucket recommendation.
 * Uses Sherman-Morrison rank-1 updates to maintain A_a^{-1} directly in O(d^2).
 *
 * Context vector c_t (dim = 6):
 *   [1.0, isWeightLoss, isPaceProgression, isRelax, fatigue7dNorm, expectedDurationNorm]
 */
class LinUcbAudioBandit(
    private val alphaUcb: Double = 0.35
) {
    private class ArmState(val arm: AudioArmBucket) {
        val aInv = DoubleArray(CONTEXT_DIM * CONTEXT_DIM)
        val b = DoubleArray(CONTEXT_DIM)
        var updates: Int = 0

        init {
            reset()
        }

        fun reset() {
            aInv.fill(0.0)
            for (i in 0 until CONTEXT_DIM) aInv[i * CONTEXT_DIM + i] = 1.0
            b.fill(0.0)
            updates = 0
        }
    }

    private val arms: Map<AudioArmBucket, ArmState> =
        AudioArmBucket.entries.associateWith { ArmState(it) }

    val totalUpdates: Int
        get() = arms.values.sumOf { it.updates }

    fun reset() {
        arms.values.forEach { it.reset() }
    }

    fun recommendArm(
        mode: WalkMode,
        context: DoubleArray,
        availableArms: Set<AudioArmBucket> = AudioArmBucket.entries.toSet()
    ): AudioArmBucket {
        require(context.size == CONTEXT_DIM)
        val candidates = availableArms.ifEmpty { AudioArmBucket.entries.toSet() }
        return candidates.maxByOrNull { scoreArm(it, mode, context) } ?: AudioArmBucket.MUSIC_116_128
    }

    fun scoreArm(arm: AudioArmBucket, mode: WalkMode, context: DoubleArray): Double {
        val state = arms[arm] ?: return 0.0
        val aInvC = DoubleArray(CONTEXT_DIM)
        for (i in 0 until CONTEXT_DIM) {
            var s = 0.0
            val row = i * CONTEXT_DIM
            for (j in 0 until CONTEXT_DIM) {
                s += state.aInv[row + j] * context[j]
            }
            aInvC[i] = s
        }

        // theta = A^{-1} * b
        var exploit = 0.0
        for (i in 0 until CONTEXT_DIM) {
            var thetaI = 0.0
            val row = i * CONTEXT_DIM
            for (j in 0 until CONTEXT_DIM) {
                thetaI += state.aInv[row + j] * state.b[j]
            }
            exploit += thetaI * context[i]
        }

        var variance = 0.0
        for (i in 0 until CONTEXT_DIM) {
            variance += context[i] * aInvC[i]
        }
        val explore = alphaUcb * sqrt(max(0.0, variance))
        // Mild domain prior so cold-start aligns immediately with walk intent
        val prior = coldStartPrior(arm, mode) * (1.0 / (1.0 + state.updates * 0.25))
        return exploit + explore + prior
    }

    fun update(arm: AudioArmBucket, context: DoubleArray, reward: Double) {
        require(context.size == CONTEXT_DIM)
        val r = reward.coerceIn(0.0, 1.0)
        val state = arms[arm] ?: return

        // Sherman-Morrison update: A^{-1} <- A^{-1} - (A^{-1} c c^T A^{-1}) / (1 + c^T A^{-1} c)
        val aInvC = DoubleArray(CONTEXT_DIM)
        for (i in 0 until CONTEXT_DIM) {
            var s = 0.0
            val row = i * CONTEXT_DIM
            for (j in 0 until CONTEXT_DIM) {
                s += state.aInv[row + j] * context[j]
            }
            aInvC[i] = s
        }
        var denom = 1.0
        for (i in 0 until CONTEXT_DIM) denom += context[i] * aInvC[i]
        val invDenom = 1.0 / max(1e-9, denom)

        for (i in 0 until CONTEXT_DIM) {
            val row = i * CONTEXT_DIM
            for (j in 0 until CONTEXT_DIM) {
                state.aInv[row + j] -= aInvC[i] * aInvC[j] * invDenom
            }
            state.b[i] += r * context[i]
        }
        state.updates++
    }

    /**
     * Ranks tracks within the winning bucket applying harmonic BPM matching (1x or 0.5x cadence)
     * in workout modes and a recency cooldown penalty so playlists stay fresh.
     */
    fun rankTracks(
        tracks: List<AudioTrack>,
        winningArm: AudioArmBucket,
        mode: WalkMode,
        nowMs: Long = System.currentTimeMillis()
    ): List<AudioTrack> {
        val targetCadence = (mode.targetCadenceMinSpm + mode.targetCadenceMaxSpm) / 2.0
        val cooldownMs = 3L * 24L * 60L * 60L * 1000L // prefer tracks not played in last 3 days

        return tracks
            .filter { !it.userExcluded }
            .sortedByDescending { track ->
                var score = if (track.armBucket == winningArm) 1.0 else 0.0
                if (mode != WalkMode.RELAX && track.bpm != null) {
                    val bpm = track.bpm.toDouble()
                    val ratio1x = abs(bpm - targetCadence) / targetCadence
                    val ratioHalf = abs(bpm - targetCadence * 0.5) / (targetCadence * 0.5)
                    val bestDiff = minOf(ratio1x, ratioHalf)
                    if (bestDiff <= 0.06) score += 0.45
                    else if (bestDiff <= 0.12) score += 0.2
                }
                val lastPlayed = track.lastPlayedMs
                if (lastPlayed != null && (nowMs - lastPlayed) < cooldownMs) {
                    score -= 0.35
                }
                score
            }
    }

    fun toStates(nowMs: Long = System.currentTimeMillis()): List<MlModelState> =
        arms.values.map { state ->
            MlModelState(
                modelKey = modelKeyFor(state.arm),
                schemaVersion = 1,
                featureDim = CONTEXT_DIM,
                forgettingFactor = null,
                weightsBytes = BinaryVectorCodec.encode(state.b),
                covMatrixBytes = BinaryVectorCodec.encode(state.aInv),
                extraStatsBytes = null,
                updateCount = state.updates,
                lastUpdatedMs = nowMs
            )
        }

    fun loadStates(states: List<MlModelState>) {
        for (modelState in states) {
            if (!modelState.modelKey.startsWith(KEY_PREFIX)) continue
            val armName = modelState.modelKey.removePrefix(KEY_PREFIX).removeSuffix(KEY_SUFFIX)
            val arm = AudioArmBucket.entries.firstOrNull { it.name == armName } ?: continue
            val state = arms[arm] ?: continue
            if (modelState.featureDim != CONTEXT_DIM) continue
            val b = BinaryVectorCodec.decode(modelState.weightsBytes)
            val aInv = BinaryVectorCodec.decode(modelState.covMatrixBytes)
            if (b.size != CONTEXT_DIM || aInv.size != CONTEXT_DIM * CONTEXT_DIM) continue
            b.copyInto(state.b)
            aInv.copyInto(state.aInv)
            state.updates = modelState.updateCount
        }
    }

    private fun coldStartPrior(arm: AudioArmBucket, mode: WalkMode): Double = when (mode) {
        WalkMode.WEIGHT_LOSS -> when (arm) {
            AudioArmBucket.MUSIC_116_128 -> 0.40
            AudioArmBucket.MUSIC_100_115 -> 0.25
            AudioArmBucket.PODCAST_VOICE -> 0.15
            else -> 0.05
        }
        WalkMode.PACE_PROGRESSION -> when (arm) {
            AudioArmBucket.MUSIC_129_142 -> 0.45
            AudioArmBucket.MUSIC_143_PLUS -> 0.30
            AudioArmBucket.MUSIC_116_128 -> 0.20
            else -> 0.0
        }
        WalkMode.RELAX -> when (arm) {
            AudioArmBucket.PODCAST_VOICE -> 0.45
            AudioArmBucket.AMBIENT_NATURE -> 0.40
            AudioArmBucket.MUSIC_100_115 -> 0.20
            else -> 0.0
        }
    }

    companion object {
        const val CONTEXT_DIM = 6
        const val KEY_PREFIX = "bandit_"
        const val KEY_SUFFIX = "_v1"

        fun modelKeyFor(arm: AudioArmBucket): String = "$KEY_PREFIX${arm.name}$KEY_SUFFIX"

        fun buildContext(
            mode: WalkMode,
            fatigue7d: Double,
            expectedDurationMin: Double = 35.0
        ): DoubleArray = doubleArrayOf(
            1.0,
            if (mode == WalkMode.WEIGHT_LOSS) 1.0 else 0.0,
            if (mode == WalkMode.PACE_PROGRESSION) 1.0 else 0.0,
            if (mode == WalkMode.RELAX) 1.0 else 0.0,
            (fatigue7d / 20.0).coerceIn(0.0, 2.5),
            (expectedDurationMin / 60.0).coerceIn(0.1, 3.0)
        )

        fun computeCompositeReward(
            rating1to5: Int?,
            completionRatio: Double,
            cadenceAdherence: Double
        ): Double {
            val explicit = ((rating1to5 ?: 3).coerceIn(1, 5) - 1) / 4.0
            val implicit = 0.6 * completionRatio.coerceIn(0.0, 1.0) +
                0.4 * cadenceAdherence.coerceIn(0.0, 1.0)
            return (0.7 * explicit + 0.3 * implicit).coerceIn(0.0, 1.0)
        }
    }
}
