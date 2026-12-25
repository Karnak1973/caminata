package com.caminata.domain.prescription

import com.caminata.domain.model.ChallengeProgress
import com.caminata.domain.model.ChallengeStatus
import com.caminata.domain.model.CoachingCue
import com.caminata.domain.model.WalkChallenge
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class ChallengeEvaluation(
    val progress: ChallengeProgress,
    val cue: CoachingCue?
)

/**
 * Evaluates live progress against a user-defined walking challenge (distance + target time)
 * and produces actionable offline Spanish (es-ES) voice prompts using real schedule lag
 * (never exploding to multi-hour projections on slow starts) and natural km/h phrasing.
 */
class ChallengeCoach(
    private val warmupMs: Long = 45_000L,
    private val cooldownMs: Long = 90_000L,
    private val behindDelayThresholdSec: Int = 45,
    private val slightlyBehindDelaySec: Int = 15,
    private val unrealisticMinPaceSecPerKm: Float = 330f // faster than 5:30 /km (~10.9 km/h) walking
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
                "¡Objetivo cumplido con ${formatDurationSpeech(abs(delta))} de margen!"
            } else {
                "Reto completado ${formatDurationSpeech(delta)} después del tiempo objetivo."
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
            val advice = "Tiempo objetivo cumplido. Te faltan ${formatDistanceEs(remKm)} kilómetros para cerrar el reto; mantén paso constante hasta terminar."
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

        // 3. Real schedule lag (positive = behind schedule right now, negative = ahead)
        val targetSpeedMps = challenge.targetSpeedMps.coerceAtLeast(0.5f)
        val expectedElapsedSec = distanceM / targetSpeedMps
        val delaySec = (elapsedSec - expectedElapsedSec).roundToInt()

        // Blended speed used only for realistic finish projections & current km/h speech
        val avgSpeed = if (elapsedSec > 0) distanceM / elapsedSec else 0f
        val effectiveSpeed = when {
            currentSpeedMps >= 0.35f && avgSpeed >= 0.35f -> 0.55f * avgSpeed + 0.45f * currentSpeedMps
            currentSpeedMps >= 0.35f -> currentSpeedMps
            avgSpeed >= 0.35f -> avgSpeed
            else -> 0f
        }

        val maxReasonableFinishSec = (targetDurSec * 2).coerceAtLeast(targetDurSec + 1800)
        val projectedFinishSec = if (distanceM >= 150f && effectiveSpeed >= 0.55f) {
            (elapsedSec + remainingDistM / effectiveSpeed).roundToInt().coerceAtMost(maxReasonableFinishSec)
        } else {
            null
        }

        val requiredKmh = ((remainingDistM / remainingTimeSec.toFloat()) * 3.6f).coerceIn(0.5f, 25f)
        val requiredSpeedMps = requiredKmh / 3.6f
        val requiredPaceSecPerKm = (1000f / requiredSpeedMps).coerceIn(60f, 3599f)
        val currentKmh = effectiveSpeed * 3.6f
        val requiredCadence = ((requiredSpeedMps.toDouble() / baseStrideMeters.coerceIn(0.45, 1.15)) * 60.0).roundToInt()
        val cadenceDelta = if (currentCadenceSpm > 0) {
            (requiredCadence - currentCadenceSpm).takeIf { it >= 4 }?.coerceAtMost(25)
        } else {
            null
        }

        val status = when {
            requiredPaceSecPerKm < unrealisticMinPaceSecPerKm && delaySec >= slightlyBehindDelaySec -> ChallengeStatus.UNREALISTIC
            delaySec >= behindDelayThresholdSec -> ChallengeStatus.BEHIND
            delaySec >= slightlyBehindDelaySec -> ChallengeStatus.SLIGHTLY_BEHIND
            else -> ChallengeStatus.ON_TRACK
        }

        val reqKmhText = formatOneDecimalEs(requiredKmh)
        val currKmhText = formatOneDecimalEs(currentKmh)
        val delayText = formatDurationSpeech(delaySec.coerceAtLeast(0))
        val advice = when (status) {
            ChallengeStatus.ON_TRACK -> {
                if (delaySec <= -30) {
                    "Vas bien: llevas ${formatDurationSpeech(abs(delaySec))} de ventaja. Mantén el ritmo actual."
                } else {
                    "Vas en tiempo para completar tu reto. Mantén el ritmo actual."
                }
            }
            ChallengeStatus.SLIGHTLY_BEHIND ->
                "Llevas $delayText de retraso respecto al reto. Sube ligeramente hacia $reqKmhText kilómetros por hora."
            ChallengeStatus.BEHIND -> {
                val cadencePart = cadenceDelta?.let { ", subiendo unos $it pasos por minuto" }.orEmpty()
                if (currentKmh >= 1.5f) {
                    "Llevas $delayText de retraso respecto al reto. Vas a $currKmhText y necesitas $reqKmhText kilómetros por hora$cadencePart para llegar a tiempo."
                } else {
                    "Llevas $delayText de retraso respecto al reto. Sube a $reqKmhText kilómetros por hora$cadencePart para llegar a tiempo."
                }
            }
            ChallengeStatus.UNREALISTIC ->
                "Para cumplir el reto necesitarías ir a $reqKmhText kilómetros por hora, un ritmo demasiado exigente caminando. Mantén un paso firme y constante para acercarte lo máximo posible."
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
        val hasEnoughMovement = distanceM >= 120f || elapsedSec >= 90
        val canSpeak = ttsEnabled &&
            elapsedMs >= warmupMs &&
            hasEnoughMovement &&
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

    private fun formatDurationSpeech(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        return when {
            safe < 90 -> "$safe segundos"
            safe < 3600 -> {
                val mins = ((safe + 30) / 60).coerceAtLeast(1)
                if (mins == 1) "1 minuto" else "$mins minutos"
            }
            else -> {
                val hours = safe / 3600
                val remMins = ((safe % 3600) + 30) / 60
                val hText = if (hours == 1) "1 hora" else "$hours horas"
                when {
                    remMins <= 0 -> hText
                    remMins == 1 -> "$hText y 1 minuto"
                    else -> "$hText y $remMins minutos"
                }
            }
        }
    }

    private fun formatOneDecimalEs(value: Float): String =
        String.format(Locale("es", "ES"), "%.1f", value)

    private fun formatDistanceEs(km: Float): String =
        String.format(Locale("es", "ES"), "%.2f", km)
}
