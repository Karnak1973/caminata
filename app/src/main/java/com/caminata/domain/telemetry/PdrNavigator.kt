package com.caminata.domain.telemetry

import com.caminata.domain.ml.StrideCalibrator
import com.caminata.domain.model.ImuSample
import kotlin.math.cos
import kotlin.math.sin

data class PdrStepUpdate(
    val timestampMs: Long,
    val relXM: Double,
    val relYM: Double,
    val stepLengthM: Double,
    val headingDeg: Float,
    val cadenceSpm: Int,
    val accelStdMps2: Double,
    val magneticInterference: Boolean
)

/**
 * Integrates StepDetector + AhrsHeadingFilter + ML StrideCalibrator for GPS-free
 * Pedestrian Dead Reckoning (PDR):
 *   x_s = x_{s-1} + L_step(f_s, sigma_a) * sin(psi_s)
 *   y_s = y_{s-1} + L_step(f_s, sigma_a) * cos(psi_s)
 */
class PdrNavigator(
    private val stepDetector: StepDetector = StepDetector(),
    private val headingFilter: AhrsHeadingFilter = AhrsHeadingFilter(),
    private val strideCalibrator: StrideCalibrator = StrideCalibrator()
) {
    private var relXM: Double = 0.0
    private var relYM: Double = 0.0
    private var heightCm: Float = 170f
    var lastHeadingDeg: Float = 0f
        private set
    var magneticInterference: Boolean = false
        private set

    fun reset(heightCm: Float = 170f, initialHeadingDeg: Double? = null) {
        this.heightCm = heightCm
        relXM = 0.0
        relYM = 0.0
        stepDetector.reset()
        headingFilter.reset(initialHeadingDeg)
        lastHeadingDeg = headingFilter.currentHeadingDeg()
        magneticInterference = false
    }

    fun getStrideCalibrator(): StrideCalibrator = strideCalibrator

    fun onImuSample(sample: ImuSample): PdrStepUpdate? {
        val heading = headingFilter.update(sample)
        lastHeadingDeg = heading.headingDeg
        magneticInterference = heading.magneticInterference

        val step = stepDetector.onAccelerometerSample(sample.ax, sample.ay, sample.az, sample.timestampMs)
            ?: return null

        val cadenceSpm = (60.0 / step.stepPeriodSec).coerceIn(40.0, 210.0)
        val stepLenM = strideCalibrator.estimateStrideMeters(
            cadenceSpm = cadenceSpm,
            accelStdMps2 = step.accelStdMps2,
            heightCm = heightCm
        )
        val psiRad = Math.toRadians(heading.headingDeg.toDouble())
        relXM += stepLenM * sin(psiRad)
        relYM += stepLenM * cos(psiRad)

        return PdrStepUpdate(
            timestampMs = step.timestampMs,
            relXM = relXM,
            relYM = relYM,
            stepLengthM = stepLenM,
            headingDeg = heading.headingDeg,
            cadenceSpm = cadenceSpm.toInt(),
            accelStdMps2 = step.accelStdMps2,
            magneticInterference = heading.magneticInterference
        )
    }
}
