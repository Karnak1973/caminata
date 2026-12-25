package com.caminata.domain.prescription

import com.caminata.domain.model.ChallengeProgress
import com.caminata.domain.model.ChallengeStatus
import com.caminata.domain.model.CoachingCue
import com.caminata.domain.model.WalkChallenge
import kotlin.math.abs
import kotlin.math.roundToInt

data class ChallengeEvaluation(
    val progress: ChallengeProgress,
    val cue: CoachingCue?
)

/**
 * Evaluates live progress against a user-defined walking challenge (distance + target time)
 * and produces actionable offline Spanish voice prompts whenever the user slows down,
 * falls behind projected finish time, hits the 50% milestone, expires, or completes the goal.
 */
class ChallengeCoach(
    private val warmupMs: Long = 45_000L,
    private val cooldownMs: Long = 90_000L,
    private val behindDelayThresholdSec: Int = 45,
    private val slightlyBehindDelaySec: Int = 15,
    private val unrealisticMinPaceSecPerKm: Float = 330f // faster than 5:30 /km walking
) {
    private var lastCueTimestampMs: Long? = null
    private var completedAnnounced: Boolean = false
    private var expiredAnnounced: Boolean = false
    private var halfwayAnnounced: Boolean = false

    fun reset() {
        lastCueTimestampMs = null
        completedAnnounced = false
        expiredAnnounced = false
        halfwayAnnounced = false
    }

    fun evaluate(
        challenge: WalkChallenge,
        distanceM: Float,
        elapsedSec: Int,
        currentSpeedMps: Float,
        currentCadenceSpm: Int,
        timestampMs: Long,
        ttsEnabled: Boolean,
        baseStrideMeters: Double = 0.72
    ): ChallengeEvaluation {
        val targetDistM = challenge.targetDistanceM
        val targetDurSec = challenge.targetDurationSec
        val fraction = (distanceM / targetDistM).coerceIn(0f, 1f)
        val remainingDistM = (targetDistM - distanceM).coerceAtLeast(0f)
        val remainingTimeSec = targetDurSec - elapsedSec

        // 1. Challenge completed
        if (distanceM >= targetDistM) {
            val delta = elapsedSec - targetDurSec
            val advice = if (delta <= 0) {
                "¡Objetivo cumplido con ${formatMinutesRounded(abs(delta))} de margen!"
            } else {
                "Reto completado ${formatMinutesRounded(delta)} después del tiempo objetivo."
            }
            val progress = ChallengeProgress(
                challenge = challenge,
                status = ChallengeStatus.COMPLETED,
                completionFraction = 1f,
                remainingDistanceM = 0f,
                remainingTimeSec = remainingTimeSec,
                projectedFinishSec = elapsedSec,
                delaySec = delta,
                requiredPaceSecPerKm = null,
                actionAdvice = advice
            )
            val cue = if (ttsEnabled && !completedAnnounced) {
                completedAnnounced = true
                lastCueTimestampMs = timestampMs
                CoachingCue(timestampMs, advice, "challenge_completed")
            } else {
                null
            }
            return ChallengeEvaluation(progress, cue)
        }

        // 2. Time expired before reaching target distance
        if (remainingTimeSec <= 0) {
            val remKm = remainingDistM / 1000f
            val advice = "Tiempo objetivo cumplido. Te faltan ${formatDistanceEs(remKm)} km para cerrar el reto; mantén paso constante hasta terminar."
            val progress = ChallengeProgress(
                challenge = challenge,
                status = ChallengeStatus.TIME_EXPIRED,
                completionFraction = fraction,
                remainingDistanceM = remainingDistM,
                remainingTimeSec = remainingTimeSec,
                projectedFinishSec = null,
                delaySec = abs(remainingTimeSec),
                requiredPaceSecPerKm = null,
                actionAdvice = advice
            )
            val cue = if (ttsEnabled && !expiredAnnounced) {
                expiredAnnounced = true
                lastCueTimestampMs = timestampMs
                CoachingCue(timestampMs, advice, "challenge_time_expired")
            } else {
                null
            }
            return ChallengeEvaluation(progress, cue)
        }

        // 3. Active projection blending average speed and current instantaneous speed
        val avgSpeed = if (elapsedSec > 0) distanceM / elapsedSec else 0f
        val effectiveSpeed = when {
            currentSpeedMps >= 0.35f && avgSpeed >= 0.35f -> 0.55f * avgSpeed + 0.45f * currentSpeedMps
            currentSpeedMps >= 0.35f -> currentSpeedMps
            avgSpeed >= 0.35f -> avgSpeed
            else -> 0f
        }

        val projectedFinishSec = if (effectiveSpeed >= 0.25f) {
            (elapsedSec + remainingDistM / effectiveSpeed).roundToInt()
        } else {
            null
        }

        val delaySec = projectedFinishSec?.let { it - targetDurSec }
            ?: if (elapsedSec >= 30) {
                // Stopped early: estimate delay conservatively using remaining distance at target pace
                val estRemAtTarget = remainingDistM / challenge.targetSpeedMps.coerceAtLeast(0.5f)
                (elapsedSec + estRemAtTarget - targetDurSec).roundToInt()
            } else {
                0
            }

        val requiredPaceSecPerKm = (remainingTimeSec / (remainingDistM / 1000f)).coerceIn(60f, 3599f)
        val requiredSpeedMps = 1000.0 / requiredPaceSecPerKm.toDouble()
        val requiredCadence = ((requiredSpeedMps / baseStrideMeters.coerceIn(0.45, 1.15)) * 60.0).roundToInt()
        val cadenceDelta = if (currentCadenceSpm > 0) {
            (requiredCadence - currentCadenceSpm).coerceIn(4, 25)
        } else {
            null
        }

        val status = when {
            requiredPaceSecPerKm < unrealisticMinPaceSecPerKm && delaySec >= slightlyBehindDelaySec -> ChallengeStatus.UNREALISTIC
            delaySec >= behindDelayThresholdSec -> ChallengeStatus.BEHIND
            delaySec >= slightlyBehindDelaySec -> ChallengeStatus.SLIGHTLY_BEHIND
            else -> ChallengeStatus.ON_TRACK
        }

        val reqPaceText = formatPaceSpeech(requiredPaceSecPerKm)
        val delayText = formatMinutesRounded(delaySec.coerceAtLeast(0))
        val advice = when (status) {
            ChallengeStatus.ON_TRACK -> {
                if (delaySec <= -30) {
                    "Vas bien: llevas ${formatMinutesRounded(abs(delaySec))} de ventaja. Mantén el ritmo actual."
                } else {
                    "Vas en tiempo para completar tu reto. Sostén la cadencia."
                }
            }
            ChallengeStatus.SLIGHTLY_BEHIND ->
                "Vas un poco justo ($delayText de retraso). Ajusta hacia $reqPaceText por km."
            ChallengeStatus.BEHIND -> {
                val cadencePart = cadenceDelta?.let { ", subiendo unos $it pasos por minuto" }.orEmpty()
                "Vas $delayText por detrás de tu reto. Acelera a $reqPaceText por km$cadencePart para llegar a tiempo."
            }
            ChallengeStatus.UNREALISTIC ->
                "El ritmo necesario ($reqPaceText/km) es muy exigente para caminata. Mantén un paso firme y constante para acercarte lo máximo posible."
            ChallengeStatus.COMPLETED, ChallengeStatus.TIME_EXPIRED -> ""
        }

        val progress = ChallengeProgress(
            challenge = challenge,
            status = status,
            completionFraction = fraction,
            remainingDistanceM = remainingDistM,
            remainingTimeSec = remainingTimeSec,
            projectedFinishSec = projectedFinishSec,
            delaySec = delaySec,
            requiredPaceSecPerKm = requiredPaceSecPerKm,
            actionAdvice = advice
        )

        val elapsedMs = elapsedSec * 1000L
        val canSpeak = ttsEnabled &&
            elapsedMs >= warmupMs &&
            (lastCueTimestampMs == null || (timestampMs - lastCueTimestampMs!!) >= cooldownMs)

        val cue = when {
            !canSpeak -> null
            status == ChallengeStatus.BEHIND -> {
                lastCueTimestampMs = timestampMs
                CoachingCue(timestampMs, advice, "challenge_behind")
            }
            status == ChallengeStatus.UNREALISTIC -> {
                lastCueTimestampMs = timestampMs
                CoachingCue(timestampMs, advice, "challenge_unrealistic")
            }
            fraction >= 0.5f && !halfwayAnnounced && status == ChallengeStatus.ON_TRACK -> {
                halfwayAnnounced = true
                lastCueTimestampMs = timestampMs
                CoachingCue(
                    timestampMs,
                    "Has llegado a la mitad del reto. $advice",
                    "challenge_halfway"
                )
            }
            else -> null
        }

        return ChallengeEvaluation(progress, cue)
    }

    private fun formatPaceSpeech(paceSecPerKm: Float): String {
        val total = paceSecPerKm.roundToInt().coerceIn(60, 3599)
        val min = total / 60
        val sec = total % 60
        return if (sec == 0) "$min:00" else "$min:${sec.toString().padStart(2, '0')}"
    }

    private fun formatMinutesRounded(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        return if (safe >= 90) {
            val mins = ((safe + 30) / 60).coerceAtLeast(1)
            if (mins == 1) "1 minuto" else "$mins minutos"
        } else {
            "$safe segundos"
        }
    }

    private fun formatDistanceEs(km: Float): String =
        String.format("%.2f", km).replace('.', ',')
}
