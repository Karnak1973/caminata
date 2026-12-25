package com.caminata.domain.model

data class WalkChallenge(
    val targetDistanceKm: Float,
    val targetDurationMin: Int
) {
    val targetDistanceM: Float
        get() = targetDistanceKm.coerceIn(0.2f, 100f) * 1000f

    val targetDurationSec: Int
        get() = targetDurationMin.coerceIn(2, 600) * 60

    val targetPaceSecPerKm: Float
        get() = targetDurationSec / targetDistanceKm.coerceAtLeast(0.2f)

    val targetSpeedMps: Float
        get() = targetDistanceM / targetDurationSec.coerceAtLeast(1)
}

enum class ChallengeStatus(val label: String) {
    ON_TRACK("En tiempo"),
    SLIGHTLY_BEHIND("Ajustado"),
    BEHIND("Vas por detrás"),
    UNREALISTIC("Reto exigente"),
    COMPLETED("¡Completado!"),
    TIME_EXPIRED("Tiempo agotado")
}

data class ChallengeProgress(
    val challenge: WalkChallenge,
    val status: ChallengeStatus,
    val completionFraction: Float,
    val remainingDistanceM: Float,
    val remainingTimeSec: Int,
    val projectedFinishSec: Int?,
    val delaySec: Int,
    val requiredPaceSecPerKm: Float?,
    val actionAdvice: String
)
