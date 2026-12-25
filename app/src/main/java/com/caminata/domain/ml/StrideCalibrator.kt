package com.caminata.domain.ml

import com.caminata.domain.model.MlModelState
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class StrideCalibrationSegment(
    val gpsDistanceM: Double,
    val stepCount: Int,
    val durationSec: Double,
    val avgAccuracyM: Double,
    val straightnessRatio: Double,
    val accelStdMps2: Double
) {
    fun isCleanForCalibration(): Boolean =
        avgAccuracyM < 8.0 &&
            straightnessRatio > 0.92 &&
            durationSec >= 15.0 &&
            stepCount >= 20 &&
            gpsDistanceM >= 10.0
}

/**
 * Incremental Weinberg + step-frequency stride length calibrator:
 *   L_step(f, sigma_a) = theta_0 + theta_1 * f + theta_2 * sqrt(sigma_a)
 * Blends smoothly from height-based cold-start (0.415 * height_m) into learned RLS weights.
 */
class StrideCalibrator(
    private val rls: IncrementalRlsModel = IncrementalRlsModel(
        modelKey = MODEL_KEY,
        dim = 3,
        forgettingFactor = 0.97,
        priorAlpha = 2.0
    )
) {
    val updateCount: Int
        get() = rls.updateCount

    fun observeSegment(segment: StrideCalibrationSegment): Boolean {
        if (!segment.isCleanForCalibration()) return false
        val stepLenM = (segment.gpsDistanceM / segment.stepCount).coerceIn(0.40, 1.25)
        val cadenceHz = (segment.stepCount / segment.durationSec).coerceIn(0.8, 3.5)
        val x = features(cadenceHz, segment.accelStdMps2)
        rls.update(x, stepLenM)
        return true
    }

    fun estimateStrideMeters(
        cadenceSpm: Double,
        accelStdMps2: Double,
        heightCm: Float
    ): Double {
        val coldStart = (heightCm.coerceIn(120f, 220f) / 100.0) * 0.415
        if (rls.updateCount == 0) return coldStart

        val cadenceHz = (cadenceSpm / 60.0).coerceIn(0.8, 3.5)
        val learned = rls.predict(features(cadenceHz, accelStdMps2)).coerceIn(0.42, 1.20)
        val confidence = min(1.0, rls.updateCount / 15.0)
        return (1.0 - confidence) * coldStart + confidence * learned
    }

    fun toState(nowMs: Long = System.currentTimeMillis()): MlModelState = rls.toState(nowMs = nowMs)

    fun loadFromState(state: MlModelState): Boolean = rls.loadFromState(state)

    private fun features(cadenceHz: Double, accelStdMps2: Double): DoubleArray =
        doubleArrayOf(1.0, cadenceHz, sqrt(max(0.0, accelStdMps2)))

    companion object {
        const val MODEL_KEY = "stride_rls_v1"
    }
}
