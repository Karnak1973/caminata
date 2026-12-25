package com.caminata.domain.telemetry

import com.caminata.domain.model.ImuSample
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class HeadingEstimate(
    val headingDeg: Float,
    val magneticInterference: Boolean
)

/**
 * Complementary AHRS heading estimator fusing gyroscope Z-rate integration with
 * tilt-compensated magnetometer heading.
 * Automatically rejects magnetic anomalies when ||m|| deviates > 15% from nominal field strength.
 */
class AhrsHeadingFilter(
    private val gyroWeight: Double = 0.96,
    private val interferenceToleranceRatio: Double = 0.15
) {
    private var headingRad: Double = 0.0
    private var initialized: Boolean = false
    private var lastTimestampMs: Long = 0L
    private var nominalFieldUt: Double? = null
    private var gravityX: Double = 0.0
    private var gravityY: Double = 0.0
    private var gravityZ: Double = 9.81

    var magneticInterference: Boolean = false
        private set

    fun reset(initialHeadingDeg: Double? = null) {
        if (initialHeadingDeg != null) {
            headingRad = Math.toRadians(normalizeDeg(initialHeadingDeg))
            initialized = true
        } else {
            headingRad = 0.0
            initialized = false
        }
        lastTimestampMs = 0L
        nominalFieldUt = null
        magneticInterference = false
    }

    fun update(sample: ImuSample): HeadingEstimate {
        // Low-pass gravity vector from accelerometer
        gravityX += 0.1 * (sample.ax - gravityX)
        gravityY += 0.1 * (sample.ay - gravityY)
        gravityZ += 0.1 * (sample.az - gravityZ)

        val magNorm = sqrt(
            (sample.mx * sample.mx + sample.my * sample.my + sample.mz * sample.mz).toDouble()
        )
        val hasMag = magNorm > 5.0
        var magHeadingRad: Double? = null

        if (hasMag) {
            val nominal = nominalFieldUt
            if (nominal == null) {
                // Only seed nominal Earth field inside a plausible terrestrial range (20..70 uT)
                if (magNorm in 20.0..70.0) {
                    nominalFieldUt = magNorm
                }
                magneticInterference = false
                magHeadingRad = computeTiltCompensatedHeading(sample.mx, sample.my, sample.mz)
            } else {
                val deviation = abs(magNorm - nominal) / nominal
                if (deviation > interferenceToleranceRatio) {
                    magneticInterference = true
                } else {
                    magneticInterference = false
                    // Slowly adapt nominal field when clean
                    nominalFieldUt = nominal + 0.005 * (magNorm - nominal)
                    magHeadingRad = computeTiltCompensatedHeading(sample.mx, sample.my, sample.mz)
                }
            }
        } else {
            magneticInterference = true
        }

        if (!initialized) {
            headingRad = magHeadingRad ?: 0.0
            lastTimestampMs = sample.timestampMs
            initialized = true
            return HeadingEstimate(headingDeg = currentHeadingDeg(), magneticInterference = magneticInterference)
        }

        val dtSec = ((sample.timestampMs - lastTimestampMs) / 1000.0).coerceIn(0.0, 0.5)
        lastTimestampMs = sample.timestampMs

        // Integrate yaw rate (compass heading increases clockwise, so negate counter-clockwise Z)
        val gyroPredicted = wrapAngle(headingRad - sample.gz.toDouble() * dtSec)

        headingRad = if (magHeadingRad != null && !magneticInterference) {
            val diff = wrapAngle(magHeadingRad - gyroPredicted)
            wrapAngle(gyroPredicted + (1.0 - gyroWeight) * diff)
        } else {
            gyroPredicted
        }

        return HeadingEstimate(headingDeg = currentHeadingDeg(), magneticInterference = magneticInterference)
    }

    fun currentHeadingDeg(): Float = normalizeDeg(Math.toDegrees(headingRad)).toFloat()

    private fun computeTiltCompensatedHeading(mx: Float, my: Float, mz: Float): Double {
        val gNorm = sqrt(gravityX * gravityX + gravityY * gravityY + gravityZ * gravityZ).coerceAtLeast(1e-6)
        val ax = gravityX / gNorm
        val ay = gravityY / gNorm
        val az = gravityZ / gNorm

        val roll = atan2(ay, az)
        val pitch = atan2(-ax, sqrt(ay * ay + az * az))

        val sinR = sin(roll)
        val cosR = cos(roll)
        val sinP = sin(pitch)
        val cosP = cos(pitch)

        val mxH = mx * cosP + mz * sinP
        val myH = mx * sinR * sinP + my * cosR - mz * sinR * cosP
        return wrapAngle(atan2(-myH, mxH))
    }

    private fun wrapAngle(rad: Double): Double {
        var a = rad
        while (a > PI) a -= 2.0 * PI
        while (a < -PI) a += 2.0 * PI
        return a
    }

    private fun normalizeDeg(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0
}
