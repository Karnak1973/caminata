package com.caminata.domain.model

import com.caminata.domain.routing.NavigationProgress

data class UserProfile(
    val id: Int = 1,
    val heightCm: Float = 170f,
    val weightKg: Float? = null,
    val ageYears: Int? = null,
    val maxHrBpm: Int? = null,
    val preferredMode: WalkMode = WalkMode.WEIGHT_LOSS,
    val preferredTtsIntervalSec: Int = 180,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    /** Cold-start stride length approximation (m) before ML calibration in Phase 2/3. */
    val estimatedBaseStrideMeters: Double
        get() = (heightCm.coerceIn(120f, 220f) / 100.0) * 0.415
}

data class WalkSession(
    val sessionId: String,
    val profileId: Int = 1,
    val mode: WalkMode,
    val trackingSource: TrackingSource,
    val startTimeMs: Long,
    val endTimeMs: Long? = null,
    val totalDistanceM: Float = 0f,
    val movingDurationSec: Int = 0,
    val avgCadenceSpm: Float = 0f,
    val elevationGainM: Float = 0f,
    val elevationLossM: Float = 0f,
    val perceivedEffort: Int? = null,
    val audioRating: Int? = null,
    val fatigue7dSnapshot: Float = 0f,
    val notes: String? = null
) {
    val avgSpeedMps: Float
        get() = if (movingDurationSec > 0) totalDistanceM / movingDurationSec else 0f

    val avgPaceSecPerKm: Float?
        get() = if (totalDistanceM >= 50f && movingDurationSec > 0) {
            movingDurationSec / (totalDistanceM / 1000f)
        } else {
            null
        }
}

data class TrackPoint(
    val pointId: Long = 0L,
    val sessionId: String,
    val timestampMs: Long,
    val source: TrackingSource,
    val lat: Double?,
    val lon: Double?,
    val accuracyM: Float?,
    val relXM: Float,
    val relYM: Float,
    val speedMps: Float,
    val altitudeM: Float?,
    val headingDeg: Float?,
    val cadenceSpm: Int?,
    val heartRateBpm: Int?,
    val rejectedOutlier: Boolean = false
)

data class KmSplit(
    val splitId: Long = 0L,
    val sessionId: String,
    val kmIndex: Int,
    val durationSec: Int,
    val avgSpeedMps: Float,
    val avgCadenceSpm: Float,
    val elevGainM: Float,
    val elevLossM: Float,
    val avgGrade: Float,
    val avgHrBpm: Int? = null
) {
    val paceSecPerKm: Float
        get() = if (avgSpeedMps > 0.05f) 1000f / avgSpeedMps else durationSec.toFloat()
}

data class LocationFix(
    val timestampMs: Long,
    val lat: Double,
    val lon: Double,
    val accuracyM: Float,
    val altitudeM: Double? = null,
    val bearingDeg: Float? = null,
    val speedMps: Float? = null,
    val provider: String = "fused"
)

data class HeartRateSample(
    val timestampMs: Long,
    val bpm: Int
)

data class LatLon(
    val lat: Double,
    val lon: Double
)

data class LiveTelemetry(
    val sessionId: String? = null,
    val status: SessionStatus = SessionStatus.IDLE,
    val mode: WalkMode = WalkMode.WEIGHT_LOSS,
    val totalDistanceM: Float = 0f,
    val movingDurationSec: Int = 0,
    val currentSpeedMps: Float = 0f,
    val currentCadenceSpm: Int = 0,
    val elevationGainM: Float = 0f,
    val elevationLossM: Float = 0f,
    val currentAltitudeM: Float? = null,
    val lastAccuracyM: Float? = null,
    val currentHeartRateBpm: Int? = null,
    val currentLatLon: LatLon? = null,
    val currentHeadingDeg: Float? = null,
    val stepCount: Int = 0,
    val rejectedOutliersCount: Int = 0,
    val completedSplits: List<KmSplit> = emptyList(),
    val pathCoordinates: List<LatLon> = emptyList(),
    val relativePath: List<PdrPoint> = emptyList(),
    val trackingSource: TrackingSource = TrackingSource.GPS,
    val magneticInterference: Boolean = false,
    val calibratedStrideM: Float? = null,
    val activeChallenge: WalkChallenge? = null,
    val challengeProgress: ChallengeProgress? = null,
    val navigationProgress: NavigationProgress? = null,
    val isAutoPaused: Boolean = false,
    val autoPauseEnabled: Boolean = true,
    val ttsEnabled: Boolean = true,
    val locationProviderName: String = "Fused"
) {
    val currentPaceSecPerKm: Float?
        get() = if (currentSpeedMps >= 0.35f) 1000f / currentSpeedMps else null

    val avgPaceSecPerKm: Float?
        get() = if (totalDistanceM >= 50f && movingDurationSec > 0) {
            movingDurationSec / (totalDistanceM / 1000f)
        } else {
            null
        }
}

data class CoachingCue(
    val timestampMs: Long,
    val message: String,
    val reason: String
)

data class WalkSessionDetail(
    val session: WalkSession,
    val splits: List<KmSplit>,
    val trackPoints: List<TrackPoint>
)
