package com.caminata.domain.telemetry

import kotlin.math.pow

data class ElevationState(
    val currentAltitudeM: Float?,
    val cumulativeGainM: Float,
    val cumulativeLossM: Float
)

/**
 * Computes cumulative elevation gain/loss using barometric pressure when available
 * (calibrated against the first valid GPS altitude) or EMA-smoothed GPS altitude.
 * Applies a vertical hysteresis deadband (+-2.5 m by default) to prevent artificial gain inflation.
 */
class ElevationProcessor(
    private val hysteresisMeters: Double = 2.5,
    private val gpsSmoothingAlpha: Double = 0.25
) {
    private var referencePressureHpa: Double? = null
    private var referenceAltitudeM: Double? = null
    private var smoothedAltitudeM: Double? = null
    private var anchorAltitudeM: Double? = null
    private var gainM: Double = 0.0
    private var lossM: Double = 0.0
    private var lastBarometerTimestampMs: Long = 0L

    fun reset() {
        referencePressureHpa = null
        referenceAltitudeM = null
        smoothedAltitudeM = null
        anchorAltitudeM = null
        gainM = 0.0
        lossM = 0.0
        lastBarometerTimestampMs = 0L
    }

    fun onBarometerSample(pressureHpa: Float, timestampMs: Long): ElevationState {
        if (pressureHpa <= 300f || pressureHpa >= 1150f) return currentState()
        val p = pressureHpa.toDouble()
        val refP = referencePressureHpa
        if (refP == null) {
            referencePressureHpa = p
            referenceAltitudeM = smoothedAltitudeM ?: 0.0
            lastBarometerTimestampMs = timestampMs
            return updateAltitude(referenceAltitudeM ?: 0.0)
        }
        val baseAlt = referenceAltitudeM ?: 0.0
        // International barometric formula relative to calibration reference
        val relativeAlt = 44_330.0 * (1.0 - (p / refP).pow(0.190294957))
        lastBarometerTimestampMs = timestampMs
        return updateAltitude(baseAlt + relativeAlt)
    }

    fun onGpsAltitude(altitudeM: Double, accuracyM: Float, timestampMs: Long): ElevationState {
        // Ignore very coarse vertical fixes when barometer is actively supplying relative heights
        val hasFreshBarometer = referencePressureHpa != null &&
            (timestampMs - lastBarometerTimestampMs) < 10_000L

        if (hasFreshBarometer) {
            if (referenceAltitudeM == null && accuracyM <= 20f) {
                referenceAltitudeM = altitudeM
            }
            return currentState()
        }

        if (accuracyM > 35f && smoothedAltitudeM != null) {
            return currentState()
        }

        val prev = smoothedAltitudeM
        val filtered = if (prev == null) {
            altitudeM
        } else {
            prev + gpsSmoothingAlpha * (altitudeM - prev)
        }
        return updateAltitude(filtered)
    }

    private fun updateAltitude(altM: Double): ElevationState {
        smoothedAltitudeM = altM
        val anchor = anchorAltitudeM
        if (anchor == null) {
            anchorAltitudeM = altM
            return currentState()
        }

        val delta = altM - anchor
        if (delta >= hysteresisMeters) {
            gainM += delta
            anchorAltitudeM = altM
        } else if (delta <= -hysteresisMeters) {
            lossM += -delta
            anchorAltitudeM = altM
        }
        return currentState()
    }

    fun currentState(): ElevationState = ElevationState(
        currentAltitudeM = smoothedAltitudeM?.toFloat(),
        cumulativeGainM = gainM.toFloat(),
        cumulativeLossM = lossM.toFloat()
    )
}
