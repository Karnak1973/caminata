package com.caminata.domain.telemetry

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class DetectedStep(
    val timestampMs: Long,
    val stepPeriodSec: Double,
    val accelStdMps2: Double
)

/**
 * Pure-Kotlin inertial step detector for Pedestrian Dead Reckoning (PDR).
 * Operates on 3-axis accelerometer samples (~50 Hz):
 *  - High-pass gravity removal + low-pass smoothing (approximating 0.8-3.5 Hz walking band)
 *  - Adaptive peak-valley threshold over a 2-second rolling window
 *  - Strict 280 ms refractory period to suppress double-counting
 */
class StepDetector(
    private val refractoryPeriodMs: Long = 280L,
    private val minPeakToValleyMps2: Double = 1.15
) {
    private var gravityMag: Double = 9.81
    private var smoothedDynamic: Double = 0.0
    private var prevDynamic: Double = 0.0
    private var prevPrevDynamic: Double = 0.0
    private var lastStepTimestampMs: Long = -1L

    private val recentValues = ArrayDeque<Pair<Long, Double>>()
    private val strideSamples = ArrayDeque<Double>()

    fun reset() {
        gravityMag = 9.81
        smoothedDynamic = 0.0
        prevDynamic = 0.0
        prevPrevDynamic = 0.0
        lastStepTimestampMs = -1L
        recentValues.clear()
        strideSamples.clear()
    }

    fun onAccelerometerSample(
        ax: Float,
        ay: Float,
        az: Float,
        timestampMs: Long
    ): DetectedStep? {
        val rawMag = sqrt((ax * ax + ay * ay + az * az).toDouble())

        // High-pass via slow gravity baseline (~0.8 Hz corner) + low-pass (~3.5 Hz smoothing)
        gravityMag += 0.04 * (rawMag - gravityMag)
        val dynamic = rawMag - gravityMag
        smoothedDynamic += 0.35 * (dynamic - smoothedDynamic)

        recentValues.addLast(timestampMs to smoothedDynamic)
        strideSamples.addLast(dynamic)
        while (recentValues.isNotEmpty() && timestampMs - recentValues.first().first > WINDOW_MS) {
            recentValues.removeFirst()
        }
        while (strideSamples.size > MAX_STRIDE_SAMPLES) {
            strideSamples.removeFirst()
        }

        val isLocalPeak = prevDynamic > prevPrevDynamic && prevDynamic >= smoothedDynamic
        val peakValue = prevDynamic

        prevPrevDynamic = prevDynamic
        prevDynamic = smoothedDynamic

        if (!isLocalPeak || recentValues.size < 10) return null

        var minVal = Double.POSITIVE_INFINITY
        var maxVal = Double.NEGATIVE_INFINITY
        for ((_, v) in recentValues) {
            if (v < minVal) minVal = v
            if (v > maxVal) maxVal = v
        }
        val peakToValley = maxVal - minVal
        if (peakToValley < minPeakToValleyMps2) return null

        val adaptiveThreshold = minVal + 0.62 * peakToValley
        if (peakValue < max(0.35, adaptiveThreshold)) return null

        val sinceLast = if (lastStepTimestampMs < 0L) Long.MAX_VALUE else timestampMs - lastStepTimestampMs
        if (sinceLast < refractoryPeriodMs) return null

        val periodSec = if (lastStepTimestampMs < 0L) 0.55 else (sinceLast / 1000.0).coerceIn(0.28, 1.5)
        lastStepTimestampMs = timestampMs

        val std = computeStd(strideSamples)
        strideSamples.clear()

        return DetectedStep(
            timestampMs = timestampMs,
            stepPeriodSec = periodSec,
            accelStdMps2 = std
        )
    }

    private fun computeStd(values: ArrayDeque<Double>): Double {
        if (values.size < 2) return 0.5
        val mean = values.average()
        var sumSq = 0.0
        for (v in values) {
            val d = v - mean
            sumSq += d * d
        }
        return min(6.0, sqrt(sumSq / values.size))
    }

    companion object {
        private const val WINDOW_MS = 2_000L
        private const val MAX_STRIDE_SAMPLES = 100
    }
}
