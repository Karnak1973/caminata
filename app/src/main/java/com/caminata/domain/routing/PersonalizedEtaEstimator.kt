package com.caminata.domain.routing

import com.caminata.domain.ml.BiometricFeatureExtractor
import com.caminata.domain.ml.IncrementalRlsModel
import com.caminata.domain.model.LatLon
import com.caminata.domain.model.ModeEtaEstimate
import com.caminata.domain.model.MultiModeEtaComparison
import com.caminata.domain.model.WalkMode
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Estimates personalized walking times across a polyline by discretizing into ~50 m segments,
 * sampling slope from a DEM provider, and blending Tobler's hiking function prior with the
 * user's learned RLS speed model (`rls_speed_v1`).
 */
class PersonalizedEtaEstimator(
    private val segmentLengthM: Double = 50.0
) {
    fun estimate(
        polyline: List<LatLon>,
        elevationProvider: ElevationProvider,
        speedModel: IncrementalRlsModel?,
        fatigue7d: Double = 0.0
    ): MultiModeEtaComparison {
        if (polyline.size < 2) {
            val zero = ModeEtaEstimate(WalkMode.WEIGHT_LOSS, 0, 0f, false)
            return MultiModeEtaComparison(
                distanceM = 0f,
                elevationGainM = 0f,
                elevationLossM = 0f,
                maxGradePercent = 0f,
                relaxSlopeWarning = false,
                workoutEta = zero.copy(mode = WalkMode.PACE_PROGRESSION),
                weightLossEta = zero,
                relaxEta = zero.copy(mode = WalkMode.RELAX)
            )
        }

        val samples = resamplePolyline(polyline, segmentLengthM)
        var totalDistM = 0.0
        var elevGainM = 0.0
        var elevLossM = 0.0
        var maxAbsGrade = 0.0

        val useMl = speedModel != null && speedModel.updateCount >= 10
        val beta = if (useMl) min(1.0, speedModel!!.updateCount / 30.0) else 0.0

        var workoutSec = 0.0
        var weightLossSec = 0.0
        var relaxSec = 0.0

        var prevAlt = elevationProvider.elevationAt(samples.first().lat, samples.first().lon)
        for (i in 1 until samples.size) {
            val p0 = samples[i - 1]
            val p1 = samples[i]
            val dist = haversineMeters(p0.lat, p0.lon, p1.lat, p1.lon)
            if (dist < 0.5) continue
            totalDistM += dist

            val alt = elevationProvider.elevationAt(p1.lat, p1.lon)
            val grade = if (prevAlt != null && alt != null) {
                val dz = alt - prevAlt
                if (dz > 0.0) elevGainM += dz else elevLossM += -dz
                (dz / dist).coerceIn(-0.35, 0.35)
            } else {
                0.0
            }
            prevAlt = alt
            if (abs(grade) > maxAbsGrade) maxAbsGrade = abs(grade)

            val kmSoFar = totalDistM / 1000.0
            workoutSec += dist / predictSpeedMps(WalkMode.PACE_PROGRESSION, grade, kmSoFar, fatigue7d, speedModel, beta)
            weightLossSec += dist / predictSpeedMps(WalkMode.WEIGHT_LOSS, grade, kmSoFar, fatigue7d, speedModel, beta)
            relaxSec += dist / predictSpeedMps(WalkMode.RELAX, grade, kmSoFar, fatigue7d, speedModel, beta)
        }

        val maxGradePct = (maxAbsGrade * 100.0).toFloat()
        return MultiModeEtaComparison(
            distanceM = totalDistM.toFloat(),
            elevationGainM = elevGainM.toFloat(),
            elevationLossM = elevLossM.toFloat(),
            maxGradePercent = maxGradePct,
            relaxSlopeWarning = maxGradePct > 5.0f,
            workoutEta = ModeEtaEstimate(
                mode = WalkMode.PACE_PROGRESSION,
                durationSec = workoutSec.toInt(),
                avgSpeedMps = if (workoutSec > 0.0) (totalDistM / workoutSec).toFloat() else 0f,
                usedLearnedWeights = useMl
            ),
            weightLossEta = ModeEtaEstimate(
                mode = WalkMode.WEIGHT_LOSS,
                durationSec = weightLossSec.toInt(),
                avgSpeedMps = if (weightLossSec > 0.0) (totalDistM / weightLossSec).toFloat() else 0f,
                usedLearnedWeights = useMl
            ),
            relaxEta = ModeEtaEstimate(
                mode = WalkMode.RELAX,
                durationSec = relaxSec.toInt(),
                avgSpeedMps = if (relaxSec > 0.0) (totalDistM / relaxSec).toFloat() else 0f,
                usedLearnedWeights = useMl
            )
        )
    }

    private fun predictSpeedMps(
        mode: WalkMode,
        grade: Double,
        kmSoFar: Double,
        fatigue7d: Double,
        speedModel: IncrementalRlsModel?,
        beta: Double
    ): Double {
        val scale = when (mode) {
            WalkMode.PACE_PROGRESSION -> 1.12
            WalkMode.WEIGHT_LOSS -> 0.96
            WalkMode.RELAX -> 0.78
        }
        val tobler = toblerSpeedMps(grade) * scale
        if (speedModel == null || beta <= 0.0) return max(0.45, tobler)

        val targetCadence = (mode.targetCadenceMinSpm + mode.targetCadenceMaxSpm) / 2.0
        val x = BiometricFeatureExtractor.build(
            cadenceSpm = targetCadence,
            grade = grade,
            fatigue7d = fatigue7d,
            kmAccumulated = kmSoFar
        )
        val mlSpeed = speedModel.predict(x).coerceIn(0.45, 3.2)
        return max(0.45, (1.0 - beta) * tobler + beta * mlSpeed)
    }

    private fun resamplePolyline(points: List<LatLon>, stepM: Double): List<LatLon> {
        val out = mutableListOf(points.first())
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val dist = haversineMeters(a.lat, a.lon, b.lat, b.lon)
            if (dist > stepM) {
                val slices = (dist / stepM).toInt().coerceAtLeast(1)
                for (s in 1 until slices) {
                    val t = s.toDouble() / slices
                    out.add(LatLon(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t))
                }
            }
            out.add(b)
        }
        return out
    }

    companion object {
        /** Tobler's hiking function (m/s) as a physics-based cold-start prior. */
        fun toblerSpeedMps(grade: Double): Double =
            (6.0 / 3.6) * exp(-3.5 * abs(grade + 0.05))

        fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2) * sin(dLon / 2)
            val c = 2.0 * atan2(sqrt(a), sqrt(max(0.0, 1.0 - a)))
            return r * c
        }
    }
}
