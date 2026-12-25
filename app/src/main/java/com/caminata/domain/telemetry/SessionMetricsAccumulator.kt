package com.caminata.domain.telemetry

import com.caminata.domain.model.KmSplit
import com.caminata.domain.model.LatLon
import com.caminata.domain.model.LiveTelemetry
import com.caminata.domain.model.LocationFix
import com.caminata.domain.model.PdrPoint
import com.caminata.domain.model.SessionStatus
import com.caminata.domain.model.TrackPoint
import com.caminata.domain.model.TrackingSource
import com.caminata.domain.model.WalkMode
import com.caminata.domain.model.WalkSession
import kotlin.math.hypot
import kotlin.math.roundToInt

data class ProcessedFixOutput(
    val trackPoint: TrackPoint,
    val newSplit: KmSplit?,
    val telemetry: LiveTelemetry
)

/**
 * Pure Kotlin accumulator that combines Kalman2D, ElevationProcessor, step cadence,
 * distance integration, and per-kilometer split generation.
 */
class SessionMetricsAccumulator(
    private val kalmanFilter: KalmanFilter2D = KalmanFilter2D(),
    private val elevationProcessor: ElevationProcessor = ElevationProcessor()
) {
    private var sessionId: String? = null
    private var mode: WalkMode = WalkMode.WEIGHT_LOSS
    private var trackingSource: TrackingSource = TrackingSource.GPS
    private var status: SessionStatus = SessionStatus.IDLE
    private var startTimeMs: Long = 0L
    private var lastActiveTimestampMs: Long = 0L
    private var baseStrideMeters: Double = 0.70
    private var magneticInterference: Boolean = false
    private var calibratedStrideM: Float? = null

    private var lastAcceptedX: Double? = null
    private var lastAcceptedY: Double? = null
    private var totalDistanceM: Double = 0.0
    private var movingDurationMs: Long = 0L
    private var rejectedOutliersCount: Int = 0
    private var currentSpeedMps: Double = 0.0
    private var currentHeadingDeg: Float? = null
    private var currentLatLon: LatLon? = null
    private var lastAccuracyM: Float? = null
    private var currentHeartRateBpm: Int? = null
    private var ttsEnabled: Boolean = true
    private var locationProviderName: String = "Fused"

    // Step cadence tracking over a 15-second sliding window
    private val stepTimestampsMs = ArrayDeque<Long>()
    private var totalStepCount: Int = 0
    private var lastCadenceSpm: Int = 0
    private var cadenceSamplesSum: Double = 0.0
    private var cadenceSamplesCount: Int = 0

    // Per-km split tracking
    private var nextKmIndex: Int = 1
    private var splitStartDistanceM: Double = 0.0
    private var splitStartDurationMs: Long = 0L
    private var splitStartElevGainM: Double = 0.0
    private var splitStartElevLossM: Double = 0.0
    private var splitCadenceSum: Double = 0.0
    private var splitCadenceCount: Int = 0
    private var splitHrSum: Double = 0.0
    private var splitHrCount: Int = 0
    private val completedSplits = mutableListOf<KmSplit>()
    private val pathCoordinates = mutableListOf<LatLon>()
    private val relativePath = mutableListOf<PdrPoint>()

    fun startSession(
        sessionId: String,
        mode: WalkMode,
        startTimeMs: Long,
        baseStrideMeters: Double,
        ttsEnabled: Boolean,
        trackingSource: TrackingSource = TrackingSource.GPS
    ) {
        kalmanFilter.reset()
        elevationProcessor.reset()
        this.sessionId = sessionId
        this.mode = mode
        this.trackingSource = trackingSource
        this.status = SessionStatus.TRACKING
        this.startTimeMs = startTimeMs
        this.lastActiveTimestampMs = startTimeMs
        this.baseStrideMeters = baseStrideMeters.coerceIn(0.45, 1.15)
        this.calibratedStrideM = baseStrideMeters.toFloat()
        this.magneticInterference = false
        this.ttsEnabled = ttsEnabled

        lastAcceptedX = null
        lastAcceptedY = null
        totalDistanceM = 0.0
        movingDurationMs = 0L
        rejectedOutliersCount = 0
        currentSpeedMps = 0.0
        currentHeadingDeg = null
        currentLatLon = null
        lastAccuracyM = null
        currentHeartRateBpm = null

        stepTimestampsMs.clear()
        totalStepCount = 0
        lastCadenceSpm = 0
        cadenceSamplesSum = 0.0
        cadenceSamplesCount = 0

        nextKmIndex = 1
        splitStartDistanceM = 0.0
        splitStartDurationMs = 0L
        splitStartElevGainM = 0.0
        splitStartElevLossM = 0.0
        splitCadenceSum = 0.0
        splitCadenceCount = 0
        splitHrSum = 0.0
        splitHrCount = 0
        completedSplits.clear()
        pathCoordinates.clear()
        relativePath.clear()
        if (trackingSource == TrackingSource.PDR) {
            relativePath.add(PdrPoint(0f, 0f, 0f))
        }
    }

    fun pause(nowMs: Long) {
        if (status == SessionStatus.TRACKING) {
            movingDurationMs += (nowMs - lastActiveTimestampMs).coerceAtLeast(0L)
            lastActiveTimestampMs = nowMs
            status = SessionStatus.PAUSED
            currentSpeedMps = 0.0
        }
    }

    fun resume(nowMs: Long) {
        if (status == SessionStatus.PAUSED) {
            lastActiveTimestampMs = nowMs
            status = SessionStatus.TRACKING
        }
    }

    fun setTtsEnabled(enabled: Boolean) {
        ttsEnabled = enabled
    }

    fun setLocationProviderName(name: String) {
        locationProviderName = name
    }

    fun onStepDetected(timestampMs: Long) {
        if (status != SessionStatus.TRACKING) return
        totalStepCount++
        stepTimestampsMs.addLast(timestampMs)
        pruneOldSteps(timestampMs)
        lastCadenceSpm = computeWindowCadence(timestampMs)
    }

    fun onBarometerSample(pressureHpa: Float, timestampMs: Long) {
        if (status != SessionStatus.TRACKING) return
        elevationProcessor.onBarometerSample(pressureHpa, timestampMs)
    }

    fun onHeartRateSample(bpm: Int) {
        currentHeartRateBpm = bpm
    }

    fun onPdrStep(step: PdrStepUpdate): ProcessedFixOutput? {
        val activeSessionId = sessionId ?: return null
        if (status != SessionStatus.TRACKING) return null

        val deltaMs = (step.timestampMs - lastActiveTimestampMs).coerceAtLeast(0L)
        movingDurationMs += deltaMs
        lastActiveTimestampMs = step.timestampMs

        totalStepCount++
        stepTimestampsMs.addLast(step.timestampMs)
        pruneOldSteps(step.timestampMs)

        totalDistanceM += step.stepLengthM
        calibratedStrideM = step.stepLengthM.toFloat()
        magneticInterference = step.magneticInterference
        currentHeadingDeg = step.headingDeg
        lastCadenceSpm = step.cadenceSpm
        currentSpeedMps = (step.cadenceSpm / 60.0) * step.stepLengthM

        cadenceSamplesSum += step.cadenceSpm
        cadenceSamplesCount++
        splitCadenceSum += step.cadenceSpm
        splitCadenceCount++
        currentHeartRateBpm?.let {
            splitHrSum += it
            splitHrCount++
        }

        val relPt = PdrPoint(step.relXM.toFloat(), step.relYM.toFloat(), step.headingDeg)
        relativePath.add(relPt)

        val elev = elevationProcessor.currentState()
        val newSplit = maybeCloseKmSplit(
            sessionId = activeSessionId,
            elevGainM = elev.cumulativeGainM.toDouble(),
            elevLossM = elev.cumulativeLossM.toDouble()
        )

        val point = TrackPoint(
            sessionId = activeSessionId,
            timestampMs = step.timestampMs,
            source = TrackingSource.PDR,
            lat = null,
            lon = null,
            accuracyM = null,
            relXM = relPt.relXM,
            relYM = relPt.relYM,
            speedMps = currentSpeedMps.toFloat(),
            altitudeM = elev.currentAltitudeM,
            headingDeg = step.headingDeg,
            cadenceSpm = step.cadenceSpm,
            heartRateBpm = currentHeartRateBpm,
            rejectedOutlier = false
        )
        return ProcessedFixOutput(point, newSplit, currentTelemetry())
    }

    fun onTick(nowMs: Long): LiveTelemetry {
        if (status == SessionStatus.TRACKING) {
            val delta = (nowMs - lastActiveTimestampMs).coerceAtLeast(0L)
            movingDurationMs += delta
            lastActiveTimestampMs = nowMs
            pruneOldSteps(nowMs)
            if (stepTimestampsMs.isNotEmpty()) {
                lastCadenceSpm = computeWindowCadence(nowMs)
            }
        }
        return currentTelemetry()
    }

    fun onLocationFix(fix: LocationFix): ProcessedFixOutput? {
        val activeSessionId = sessionId ?: return null
        if (status != SessionStatus.TRACKING) return null

        val deltaMs = (fix.timestampMs - lastActiveTimestampMs).coerceAtLeast(0L)
        movingDurationMs += deltaMs
        lastActiveTimestampMs = fix.timestampMs
        lastAccuracyM = fix.accuracyM

        val kfResult = kalmanFilter.update(fix)
        val elevState = fix.altitudeM?.let {
            elevationProcessor.onGpsAltitude(it, fix.accuracyM, fix.timestampMs)
        } ?: elevationProcessor.currentState()

        if (kfResult.rejectedAsOutlier) {
            rejectedOutliersCount++
            val rejectedPoint = TrackPoint(
                sessionId = activeSessionId,
                timestampMs = fix.timestampMs,
                source = TrackingSource.GPS,
                lat = fix.lat,
                lon = fix.lon,
                accuracyM = fix.accuracyM,
                relXM = kfResult.relXM.toFloat(),
                relYM = kfResult.relYM.toFloat(),
                speedMps = kfResult.speedMps.toFloat(),
                altitudeM = elevState.currentAltitudeM,
                headingDeg = kfResult.headingDeg,
                cadenceSpm = lastCadenceSpm.takeIf { it > 0 },
                heartRateBpm = currentHeartRateBpm,
                rejectedOutlier = true
            )
            return ProcessedFixOutput(rejectedPoint, newSplit = null, telemetry = currentTelemetry())
        }

        val coord = LatLon(kfResult.lat, kfResult.lon)
        val prevX = lastAcceptedX
        val prevY = lastAcceptedY
        if (kfResult.reanchored) {
            // Do not add teleport/tunnel-exit/stale-initial-fix jump distance or fake splits
            lastAcceptedX = kfResult.relXM
            lastAcceptedY = kfResult.relYM
            if (pathCoordinates.size <= 2 && pathCoordinates.isNotEmpty()) {
                val approxJumpM = hypot(
                    (coord.lat - pathCoordinates.last().lat) * 111_320.0,
                    (coord.lon - pathCoordinates.last().lon) * 85_000.0
                )
                if (approxJumpM > 500.0) {
                    pathCoordinates.clear()
                }
            }
        } else if (prevX != null && prevY != null) {
            val stepDist = hypot(kfResult.relXM - prevX, kfResult.relYM - prevY)
            // Ignore tiny stationary GPS jitter (< 0.8 m)
            if (stepDist >= 0.8) {
                totalDistanceM += stepDist
                lastAcceptedX = kfResult.relXM
                lastAcceptedY = kfResult.relYM
            }
        } else {
            lastAcceptedX = kfResult.relXM
            lastAcceptedY = kfResult.relYM
        }

        currentSpeedMps = kfResult.speedMps
        currentHeadingDeg = kfResult.headingDeg
        currentLatLon = coord
        if (pathCoordinates.isEmpty() ||
            hypot(
                (coord.lat - pathCoordinates.last().lat) * 111_320.0,
                (coord.lon - pathCoordinates.last().lon) * 85_000.0
            ) >= 1.5
        ) {
            pathCoordinates.add(coord)
        }

        // If hardware step detector isn't firing (e.g., emulator or missing sensor), estimate cadence
        pruneOldSteps(fix.timestampMs)
        val cadenceSpm = if (stepTimestampsMs.size >= 2) {
            computeWindowCadence(fix.timestampMs)
        } else if (currentSpeedMps >= 0.45) {
            ((currentSpeedMps / baseStrideMeters) * 60.0).roundToInt().coerceIn(50, 190)
        } else {
            0
        }
        lastCadenceSpm = cadenceSpm
        if (cadenceSpm > 0) {
            cadenceSamplesSum += cadenceSpm
            cadenceSamplesCount++
            splitCadenceSum += cadenceSpm
            splitCadenceCount++
        }
        currentHeartRateBpm?.let {
            splitHrSum += it
            splitHrCount++
        }

        val newSplit = maybeCloseKmSplit(
            sessionId = activeSessionId,
            elevGainM = elevState.cumulativeGainM.toDouble(),
            elevLossM = elevState.cumulativeLossM.toDouble()
        )

        val point = TrackPoint(
            sessionId = activeSessionId,
            timestampMs = fix.timestampMs,
            source = TrackingSource.GPS,
            lat = kfResult.lat,
            lon = kfResult.lon,
            accuracyM = fix.accuracyM,
            relXM = kfResult.relXM.toFloat(),
            relYM = kfResult.relYM.toFloat(),
            speedMps = kfResult.speedMps.toFloat(),
            altitudeM = elevState.currentAltitudeM,
            headingDeg = kfResult.headingDeg,
            cadenceSpm = cadenceSpm.takeIf { it > 0 },
            heartRateBpm = currentHeartRateBpm,
            rejectedOutlier = false
        )

        return ProcessedFixOutput(point, newSplit, currentTelemetry())
    }

    private fun maybeCloseKmSplit(
        sessionId: String,
        elevGainM: Double,
        elevLossM: Double
    ): KmSplit? {
        val targetDistM = nextKmIndex * 1000.0
        if (totalDistanceM < targetDistM) return null

        val splitDistM = (totalDistanceM - splitStartDistanceM).coerceAtLeast(1.0)
        val splitDurSec = ((movingDurationMs - splitStartDurationMs) / 1000.0).roundToInt().coerceAtLeast(1)
        val splitGain = (elevGainM - splitStartElevGainM).coerceAtLeast(0.0)
        val splitLoss = (elevLossM - splitStartElevLossM).coerceAtLeast(0.0)
        val avgGrade = ((splitGain - splitLoss) / splitDistM).coerceIn(-0.35, 0.35)

        val split = KmSplit(
            sessionId = sessionId,
            kmIndex = nextKmIndex,
            durationSec = splitDurSec,
            avgSpeedMps = (splitDistM / splitDurSec).toFloat(),
            avgCadenceSpm = if (splitCadenceCount > 0) (splitCadenceSum / splitCadenceCount).toFloat() else 0f,
            elevGainM = splitGain.toFloat(),
            elevLossM = splitLoss.toFloat(),
            avgGrade = avgGrade.toFloat(),
            avgHrBpm = if (splitHrCount > 0) (splitHrSum / splitHrCount).roundToInt() else null
        )

        completedSplits.add(split)
        nextKmIndex++
        splitStartDistanceM = totalDistanceM
        splitStartDurationMs = movingDurationMs
        splitStartElevGainM = elevGainM
        splitStartElevLossM = elevLossM
        splitCadenceSum = 0.0
        splitCadenceCount = 0
        splitHrSum = 0.0
        splitHrCount = 0

        return split
    }

    private fun pruneOldSteps(nowMs: Long) {
        while (stepTimestampsMs.isNotEmpty() && nowMs - stepTimestampsMs.first() > CADENCE_WINDOW_MS) {
            stepTimestampsMs.removeFirst()
        }
    }

    private fun computeWindowCadence(nowMs: Long): Int {
        if (stepTimestampsMs.size < 2) return 0
        val spanMs = (nowMs - stepTimestampsMs.first()).coerceAtLeast(1_000L)
        return ((stepTimestampsMs.size / (spanMs / 1000.0)) * 60.0).roundToInt().coerceIn(30, 210)
    }

    fun finishSession(endTimeMs: Long, fatigue7dSnapshot: Float): WalkSession? {
        val activeId = sessionId ?: return null
        if (status == SessionStatus.TRACKING) {
            movingDurationMs += (endTimeMs - lastActiveTimestampMs).coerceAtLeast(0L)
            lastActiveTimestampMs = endTimeMs
        }
        status = SessionStatus.FINISHED
        val elev = elevationProcessor.currentState()
        val avgCadence = if (cadenceSamplesCount > 0) (cadenceSamplesSum / cadenceSamplesCount).toFloat() else 0f
        return WalkSession(
            sessionId = activeId,
            mode = mode,
            trackingSource = trackingSource,
            startTimeMs = startTimeMs,
            endTimeMs = endTimeMs,
            totalDistanceM = totalDistanceM.toFloat(),
            movingDurationSec = (movingDurationMs / 1000L).toInt(),
            avgCadenceSpm = avgCadence,
            elevationGainM = elev.cumulativeGainM,
            elevationLossM = elev.cumulativeLossM,
            fatigue7dSnapshot = fatigue7dSnapshot
        )
    }

    fun buildSnapshotSession(fatigue7dSnapshot: Float): WalkSession? {
        val activeId = sessionId ?: return null
        val elev = elevationProcessor.currentState()
        val avgCadence = if (cadenceSamplesCount > 0) (cadenceSamplesSum / cadenceSamplesCount).toFloat() else 0f
        return WalkSession(
            sessionId = activeId,
            mode = mode,
            trackingSource = trackingSource,
            startTimeMs = startTimeMs,
            endTimeMs = null,
            totalDistanceM = totalDistanceM.toFloat(),
            movingDurationSec = (movingDurationMs / 1000L).toInt(),
            avgCadenceSpm = avgCadence,
            elevationGainM = elev.cumulativeGainM,
            elevationLossM = elev.cumulativeLossM,
            fatigue7dSnapshot = fatigue7dSnapshot
        )
    }

    fun currentTelemetry(): LiveTelemetry {
        val elev = elevationProcessor.currentState()
        return LiveTelemetry(
            sessionId = sessionId,
            status = status,
            mode = mode,
            totalDistanceM = totalDistanceM.toFloat(),
            movingDurationSec = (movingDurationMs / 1000L).toInt(),
            currentSpeedMps = currentSpeedMps.toFloat(),
            currentCadenceSpm = lastCadenceSpm,
            elevationGainM = elev.cumulativeGainM,
            elevationLossM = elev.cumulativeLossM,
            currentAltitudeM = elev.currentAltitudeM,
            lastAccuracyM = lastAccuracyM,
            currentHeartRateBpm = currentHeartRateBpm,
            currentLatLon = currentLatLon,
            currentHeadingDeg = currentHeadingDeg,
            stepCount = totalStepCount,
            rejectedOutliersCount = rejectedOutliersCount,
            completedSplits = completedSplits.toList(),
            pathCoordinates = pathCoordinates.toList(),
            relativePath = relativePath.toList(),
            trackingSource = trackingSource,
            magneticInterference = magneticInterference,
            calibratedStrideM = calibratedStrideM,
            ttsEnabled = ttsEnabled,
            locationProviderName = locationProviderName
        )
    }

    companion object {
        private const val CADENCE_WINDOW_MS = 15_000L
    }
}
