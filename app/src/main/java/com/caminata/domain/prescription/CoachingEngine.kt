package com.caminata.domain.prescription

import com.caminata.domain.ml.BiometricFeatureExtractor
import com.caminata.domain.ml.IncrementalRlsModel
import com.caminata.domain.model.CoachingCue
import com.caminata.domain.model.KmSplit
import com.caminata.domain.model.WalkMode
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Adaptive coaching engine (Phase 1 rules + Phase 2 ML/HR extensions).
 * - WEIGHT_LOSS: uses BLE HR Zone 2 (60-70% maxHR) when available, else RLS-predicted effort
 *   (2.5..3.3 when calibrated), falling back to cadence band.
 * - PACE_PROGRESSION: warns ahead of detected fatigue drop kilometer (k_drop) from FatigueCurveAnalyzer.
 * - RELAX: strictly silent on performance cues.
 */
class CoachingEngine(
    private val windowMs: Long = 30_000L,
    private val cooldownMs: Long = 90_000L,
    private val hysteresisSpm: Int = 4,
    private val minSamplesForAlert: Int = 5
) {
    private data class CadencePoint(val timestampMs: Long, val cadenceSpm: Int)

    private val recentCadences = ArrayDeque<CadencePoint>()
    private var lastCueTimestampMs: Long? = null
    private var sessionStartTimestampMs: Long? = null
    private var effortModel: IncrementalRlsModel? = null
    private var fatigueDropKm: Int? = null
    private var fatigueDropAlerted: Boolean = false

    fun reset() {
        recentCadences.clear()
        lastCueTimestampMs = null
        sessionStartTimestampMs = null
        fatigueDropAlerted = false
    }

    fun configureMl(
        effortModel: IncrementalRlsModel?,
        fatigueDropKm: Int?
    ) {
        this.effortModel = effortModel
        this.fatigueDropKm = fatigueDropKm
        this.fatigueDropAlerted = false
    }

    fun evaluateSample(
        mode: WalkMode,
        cadenceSpm: Int,
        timestampMs: Long,
        ttsEnabled: Boolean,
        heartRateBpm: Int? = null,
        maxHrBpm: Int? = null,
        fatigue7d: Double = 0.0,
        kmAccumulated: Double = 0.0,
        grade: Double = 0.0
    ): CoachingCue? {
        if (sessionStartTimestampMs == null) {
            sessionStartTimestampMs = timestampMs
        }
        if (cadenceSpm > 0) {
            recentCadences.addLast(CadencePoint(timestampMs, cadenceSpm))
        }
        while (recentCadences.isNotEmpty() && timestampMs - recentCadences.first().timestampMs > windowMs) {
            recentCadences.removeFirst()
        }

        if (!ttsEnabled || mode == WalkMode.RELAX) return null
        if (recentCadences.size < minSamplesForAlert) return null

        // Allow a 30s warm-up before issuing the first intensity alert
        val start = sessionStartTimestampMs ?: timestampMs
        if (timestampMs - start < windowMs) return null

        val lastCue = lastCueTimestampMs
        if (lastCue != null && timestampMs - lastCue < cooldownMs) return null

        val avgCadence = recentCadences.map { it.cadenceSpm }.average()

        val cue: CoachingCue? = if (mode == WalkMode.WEIGHT_LOSS && heartRateBpm != null && maxHrBpm != null && maxHrBpm >= 130) {
            val hrRatio = heartRateBpm.toDouble() / maxHrBpm.toDouble()
            when {
                hrRatio < 0.57 -> CoachingCue(
                    timestampMs,
                    "Tu pulso está en $heartRateBpm. Sube ligeramente el paso para entrar en Zona 2.",
                    "hr_low"
                )
                hrRatio > 0.73 -> CoachingCue(
                    timestampMs,
                    "Tu pulso subió a $heartRateBpm. Baja un poco la intensidad para mantenerte en Zona 2.",
                    "hr_high"
                )
                else -> null
            }
        } else {
            val rls = effortModel
            if (mode == WalkMode.WEIGHT_LOSS && rls != null && rls.updateCount >= 5) {
                val features = BiometricFeatureExtractor.build(
                    cadenceSpm = avgCadence,
                    grade = grade,
                    fatigue7d = fatigue7d,
                    kmAccumulated = kmAccumulated,
                    hrBpm = heartRateBpm,
                    maxHrBpm = maxHrBpm
                )
                val predictedEffort = rls.predict(features)
                when {
                    predictedEffort < 2.25 -> CoachingCue(
                        timestampMs,
                        "Esfuerzo estimado suave (${formatOneDecimal(predictedEffort)}). Sube un poco la cadencia.",
                        "ml_effort_low"
                    )
                    predictedEffort > 3.55 -> CoachingCue(
                        timestampMs,
                        "Esfuerzo estimado alto (${formatOneDecimal(predictedEffort)}). Modera para quedarte en Zona 2.",
                        "ml_effort_high"
                    )
                    else -> null
                }
            } else {
                evaluateCadenceFallback(mode, avgCadence, timestampMs)
            }
        }

        if (cue != null) {
            lastCueTimestampMs = timestampMs
        }
        return cue
    }

    private fun evaluateCadenceFallback(
        mode: WalkMode,
        avgCadence: Double,
        timestampMs: Long
    ): CoachingCue? {
        val lowerBound = mode.targetCadenceMinSpm - hysteresisSpm
        val upperBound = mode.targetCadenceMaxSpm + hysteresisSpm
        return when {
            avgCadence < lowerBound -> {
                val msg = when (mode) {
                    WalkMode.WEIGHT_LOSS ->
                        "Vas un poco suave, ${avgCadence.roundToInt()} pasos por minuto. Sube ligeramente el ritmo para mantener Zona 2."
                    WalkMode.PACE_PROGRESSION ->
                        "Tu cadencia ha bajado a ${avgCadence.roundToInt()}. Activa el paso para defender tu media."
                    WalkMode.RELAX -> return null
                }
                CoachingCue(timestampMs, msg, "cadence_low")
            }
            avgCadence > upperBound -> {
                val msg = when (mode) {
                    WalkMode.WEIGHT_LOSS ->
                        "Ritmo algo alto, ${avgCadence.roundToInt()} pasos por minuto. Relaja un poco para quedarte en Zona 2 sostenible."
                    WalkMode.PACE_PROGRESSION ->
                        "Cadencia muy alta, ${avgCadence.roundToInt()}. Reserva energía para el tramo final."
                    WalkMode.RELAX -> return null
                }
                CoachingCue(timestampMs, msg, "cadence_high")
            }
            else -> null
        }
    }

    fun buildKmSplitCue(
        mode: WalkMode,
        split: KmSplit,
        timestampMs: Long,
        ttsEnabled: Boolean
    ): CoachingCue? {
        if (!ttsEnabled || mode == WalkMode.RELAX) return null
        val paceSec = split.paceSecPerKm.roundToInt()
        val min = paceSec / 60
        val sec = paceSec % 60
        val paceText = if (sec == 0) "$min minutos exactos" else "$min minutos $sec segundos"
        val baseMessage = when (mode) {
            WalkMode.WEIGHT_LOSS ->
                "Kilómetro ${split.kmIndex} completado en $paceText. Cadencia media ${split.avgCadenceSpm.roundToInt()}."
            WalkMode.PACE_PROGRESSION ->
                String.format(
                    Locale("es", "ES"),
                    "Kilómetro %d en %s. Desnivel acumulado del tramo %.0f metros.",
                    split.kmIndex,
                    paceText,
                    split.elevGainM
                )
            WalkMode.RELAX -> return null
        }

        val dropKm = fatigueDropKm
        val extra = if (mode == WalkMode.PACE_PROGRESSION && dropKm != null && !fatigueDropAlerted && split.kmIndex == dropKm - 1) {
            fatigueDropAlerted = true
            " Atención: en el próximo kilómetro suele caer tu ritmo. Mantén cadencia constante."
        } else {
            ""
        }

        lastCueTimestampMs = timestampMs
        return CoachingCue(timestampMs, baseMessage + extra, "km_split_${split.kmIndex}")
    }

    private fun formatOneDecimal(value: Double): String =
        String.format(Locale.US, "%.1f", value)
}
