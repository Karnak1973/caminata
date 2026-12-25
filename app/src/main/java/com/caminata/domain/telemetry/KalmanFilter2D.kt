package com.caminata.domain.telemetry

import com.caminata.domain.model.LocationFix
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Result of passing a raw GPS fix through the 2D ENU constant-velocity Kalman filter.
 */
data class KalmanUpdateResult(
    val timestampMs: Long,
    val lat: Double,
    val lon: Double,
    val relXM: Double,
    val relYM: Double,
    val vxMps: Double,
    val vyMps: Double,
    val speedMps: Double,
    val headingDeg: Float,
    val rejectedAsOutlier: Boolean,
    val mahalanobisDistanceSq: Double,
    val reanchored: Boolean = false
)

/**
 * Constant-velocity 2D Kalman filter operating on a local tangent ENU plane.
 * State vector: x = [px, py, vx, vy]^T
 * Features adaptive measurement covariance scaled by GPS accuracy^2 and
 * Mahalanobis distance gating to reject urban multipath spikes.
 */
class KalmanFilter2D(
    private val processAccelNoiseMps2: Double = 0.35,
    private val mahalanobisThresholdSq: Double = 13.82, // 99.9% quantile of chi^2(df=2)
    private val maxConsecutiveRejectsBeforeReset: Int = 3
) {
    private var originLat: Double = 0.0
    private var originLon: Double = 0.0
    private var cosOriginLat: Double = 1.0
    private var lastTimestampMs: Long = 0L
    private var initialized: Boolean = false
    private var consecutiveRejects: Int = 0

    // State vector [px, py, vx, vy]
    private val x = DoubleArray(4)
    // 4x4 state covariance matrix stored row-major
    private val p = DoubleArray(16)

    fun reset() {
        initialized = false
        consecutiveRejects = 0
        lastTimestampMs = 0L
        x.fill(0.0)
        p.fill(0.0)
    }

    fun isInitialized(): Boolean = initialized

    fun update(fix: LocationFix): KalmanUpdateResult {
        val sigma = max(3.0, min(50.0, fix.accuracyM.toDouble()))
        val rVar = sigma * sigma

        if (!initialized) {
            originLat = fix.lat
            originLon = fix.lon
            cosOriginLat = cos(Math.toRadians(originLat)).coerceAtLeast(1e-6)
            lastTimestampMs = fix.timestampMs
            initialized = true
            consecutiveRejects = 0

            x[0] = 0.0
            x[1] = 0.0
            x[2] = 0.0
            x[3] = 0.0

            p.fill(0.0)
            p[0] = rVar
            p[5] = rVar
            p[10] = 4.0 // initial velocity variance (m/s)^2
            p[15] = 4.0

            return buildResult(
                timestampMs = fix.timestampMs,
                rejected = false,
                mahalanobisSq = 0.0,
                fallbackBearingDeg = fix.bearingDeg
            )
        }

        val dt = ((fix.timestampMs - lastTimestampMs) / 1000.0).coerceIn(0.0, 120.0)
        if (dt <= 0.0) {
            return buildResult(
                timestampMs = lastTimestampMs,
                rejected = false,
                mahalanobisSq = 0.0,
                fallbackBearingDeg = fix.bearingDeg
            )
        }

        // Convert incoming WGS84 fix to ENU meters
        val zX = lonToEastM(fix.lon)
        val zY = latToNorthM(fix.lat)

        // 1. Predict step: x_pred = F * x
        val pxPred = x[0] + x[2] * dt
        val pyPred = x[1] + x[3] * dt
        val vxPred = x[2]
        val vyPred = x[3]

        val pPred = predictCovariance(dt)

        // 2. Innovation y = z - H * x_pred
        val yX = zX - pxPred
        val yY = zY - pyPred

        // Innovation covariance S = H * P_pred * H^T + R (2x2 symmetric)
        val s00 = pPred[0] + rVar
        val s01 = pPred[1]
        val s10 = pPred[4]
        val s11 = pPred[5] + rVar

        val detS = s00 * s11 - s01 * s10
        if (detS <= 1e-12) {
            return buildResult(fix.timestampMs, rejected = true, mahalanobisSq = Double.POSITIVE_INFINITY, fix.bearingDeg)
        }
        val invDetS = 1.0 / detS
        val invS00 = s11 * invDetS
        val invS01 = -s01 * invDetS
        val invS10 = -s10 * invDetS
        val invS11 = s00 * invDetS

        // Mahalanobis squared distance dM^2 = y^T * S^-1 * y
        val dMSq = yX * (invS00 * yX + invS01 * yY) + yY * (invS10 * yX + invS11 * yY)

        if (dMSq > mahalanobisThresholdSq) {
            consecutiveRejects++
            if (consecutiveRejects >= maxConsecutiveRejectsBeforeReset) {
                // Likely emerging from a tunnel or stale initial cached fix -> softly re-anchor
                val jumpDistM = hypot(zX - x[0], zY - x[1])
                if (jumpDistM > REANCHOR_ORIGIN_RESET_THRESHOLD_M) {
                    originLat = fix.lat
                    originLon = fix.lon
                    cosOriginLat = cos(Math.toRadians(originLat)).coerceAtLeast(1e-6)
                    x[0] = 0.0
                    x[1] = 0.0
                } else {
                    x[0] = zX
                    x[1] = zY
                }
                x[2] = 0.0
                x[3] = 0.0
                p.fill(0.0)
                p[0] = rVar
                p[5] = rVar
                p[10] = 4.0
                p[15] = 4.0
                lastTimestampMs = fix.timestampMs
                consecutiveRejects = 0
                return buildResult(
                    timestampMs = fix.timestampMs,
                    rejected = false,
                    mahalanobisSq = dMSq,
                    fallbackBearingDeg = fix.bearingDeg,
                    reanchored = true
                )
            }
            // Keep prediction, do not corrupt state with multipath spike
            return buildResult(
                timestampMs = fix.timestampMs,
                rejected = true,
                mahalanobisSq = dMSq,
                fallbackBearingDeg = fix.bearingDeg,
                overrideX = pxPred,
                overrideY = pyPred,
                overrideVx = vxPred,
                overrideVy = vyPred
            )
        }

        consecutiveRejects = 0

        // 3. Kalman gain K = P_pred * H^T * S^-1 (4x2 matrix)
        // P_pred * H^T is simply columns 0 and 1 of P_pred
        val k00 = pPred[0] * invS00 + pPred[1] * invS10
        val k01 = pPred[0] * invS01 + pPred[1] * invS11
        val k10 = pPred[4] * invS00 + pPred[5] * invS10
        val k11 = pPred[4] * invS01 + pPred[5] * invS11
        val k20 = pPred[8] * invS00 + pPred[9] * invS10
        val k21 = pPred[8] * invS01 + pPred[9] * invS11
        val k30 = pPred[12] * invS00 + pPred[13] * invS10
        val k31 = pPred[12] * invS01 + pPred[13] * invS11

        // 4. Update state
        x[0] = pxPred + k00 * yX + k01 * yY
        x[1] = pyPred + k10 * yX + k11 * yY
        x[2] = vxPred + k20 * yX + k21 * yY
        x[3] = vyPred + k30 * yX + k31 * yY

        // 5. Update covariance P = (I - K * H) * P_pred
        val kRows = arrayOf(
            doubleArrayOf(k00, k01),
            doubleArrayOf(k10, k11),
            doubleArrayOf(k20, k21),
            doubleArrayOf(k30, k31)
        )
        for (i in 0 until 4) {
            for (j in 0 until 4) {
                val khp = kRows[i][0] * pPred[j] + kRows[i][1] * pPred[4 + j]
                p[i * 4 + j] = pPred[i * 4 + j] - khp
            }
        }
        // Enforce numerical symmetry
        for (i in 0 until 4) {
            for (j in i + 1 until 4) {
                val avg = 0.5 * (p[i * 4 + j] + p[j * 4 + i])
                p[i * 4 + j] = avg
                p[j * 4 + i] = avg
            }
        }

        lastTimestampMs = fix.timestampMs
        return buildResult(fix.timestampMs, rejected = false, mahalanobisSq = dMSq, fix.bearingDeg)
    }

    private fun predictCovariance(dt: Double): DoubleArray {
        // Compute FP = F * P
        val fp = DoubleArray(16)
        for (j in 0 until 4) {
            fp[j] = p[j] + dt * p[8 + j]
            fp[4 + j] = p[4 + j] + dt * p[12 + j]
            fp[8 + j] = p[8 + j]
            fp[12 + j] = p[12 + j]
        }
        // Compute FPF^T = FP * F^T
        val out = DoubleArray(16)
        for (i in 0 until 4) {
            val row = i * 4
            out[row] = fp[row] + dt * fp[row + 2]
            out[row + 1] = fp[row + 1] + dt * fp[row + 3]
            out[row + 2] = fp[row + 2]
            out[row + 3] = fp[row + 3]
        }
        // Add discrete white-noise acceleration process noise Q
        val q = processAccelNoiseMps2 * processAccelNoiseMps2
        val dt2 = dt * dt
        val dt3 = dt2 * dt
        val dt4 = dt3 * dt
        out[0] += 0.25 * dt4 * q
        out[2] += 0.5 * dt3 * q
        out[5] += 0.25 * dt4 * q
        out[7] += 0.5 * dt3 * q
        out[8] += 0.5 * dt3 * q
        out[10] += dt2 * q
        out[13] += 0.5 * dt3 * q
        out[15] += dt2 * q
        return out
    }

    private fun buildResult(
        timestampMs: Long,
        rejected: Boolean,
        mahalanobisSq: Double,
        fallbackBearingDeg: Float?,
        reanchored: Boolean = false,
        overrideX: Double = x[0],
        overrideY: Double = x[1],
        overrideVx: Double = x[2],
        overrideVy: Double = x[3]
    ): KalmanUpdateResult {
        val speed = hypot(overrideVx, overrideVy)
        val heading = if (speed >= 0.35) {
            ((Math.toDegrees(atan2(overrideVx, overrideVy)) + 360.0) % 360.0).toFloat()
        } else {
            fallbackBearingDeg ?: 0f
        }
        return KalmanUpdateResult(
            timestampMs = timestampMs,
            lat = northMToLat(overrideY),
            lon = eastMToLon(overrideX),
            relXM = overrideX,
            relYM = overrideY,
            vxMps = overrideVx,
            vyMps = overrideVy,
            speedMps = speed,
            headingDeg = heading,
            rejectedAsOutlier = rejected,
            mahalanobisDistanceSq = mahalanobisSq,
            reanchored = reanchored
        )
    }

    private fun lonToEastM(lon: Double): Double =
        Math.toRadians(lon - originLon) * EARTH_RADIUS_M * cosOriginLat

    private fun latToNorthM(lat: Double): Double =
        Math.toRadians(lat - originLat) * EARTH_RADIUS_M

    private fun eastMToLon(eastM: Double): Double =
        originLon + Math.toDegrees(eastM / (EARTH_RADIUS_M * cosOriginLat))

    private fun northMToLat(northM: Double): Double =
        originLat + Math.toDegrees(northM / EARTH_RADIUS_M)

    companion object {
        private const val EARTH_RADIUS_M = 6_371_000.0
        private const val REANCHOR_ORIGIN_RESET_THRESHOLD_M = 1_000.0
    }
}
