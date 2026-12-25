package com.caminata.domain.telemetry

import com.caminata.domain.model.LocationFix
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.random.Random

class KalmanFilter2DTest {

    @Test
    fun reducesRmsPositionErrorUnderGaussianNoise() {
        val filter = KalmanFilter2D()
        val rng = Random(42)
        val baseLat = 40.4168
        val baseLon = -3.7038
        val cosLat = cos(Math.toRadians(baseLat))
        val speedNorthMps = 1.4 // ~5 km/h

        var rawSqErrorSum = 0.0
        var filteredSqErrorSum = 0.0
        val count = 60

        for (i in 0 until count) {
            val tSec = i * 2.0
            val trueNorthM = tSec * speedNorthMps
            val trueEastM = 0.0

            val noiseEast = rng.nextDouble(-6.0, 6.0)
            val noiseNorth = rng.nextDouble(-6.0, 6.0)
            val measLat = baseLat + Math.toDegrees((trueNorthM + noiseNorth) / 6_371_000.0)
            val measLon = baseLon + Math.toDegrees((trueEastM + noiseEast) / (6_371_000.0 * cosLat))

            val res = filter.update(
                LocationFix(
                    timestampMs = (tSec * 1000).toLong(),
                    lat = measLat,
                    lon = measLon,
                    accuracyM = 6f
                )
            )
            assertFalse("Valid noisy fix should not be rejected", res.rejectedAsOutlier)

            if (i >= 5) {
                rawSqErrorSum += noiseEast * noiseEast + noiseNorth * noiseNorth
                val estEastM = Math.toRadians(res.lon - baseLon) * 6_371_000.0 * cosLat
                val estNorthM = Math.toRadians(res.lat - baseLat) * 6_371_000.0
                val errE = estEastM - trueEastM
                val errN = estNorthM - trueNorthM
                filteredSqErrorSum += errE * errE + errN * errN
            }
        }

        val samples = count - 5
        val rawRms = sqrt(rawSqErrorSum / samples)
        val filteredRms = sqrt(filteredSqErrorSum / samples)
        assertTrue(
            "Expected filtered RMS ($filteredRms) < raw RMS ($rawRms)",
            filteredRms < rawRms
        )
    }

    @Test
    fun rejectsUrbanMultipathSpikeAndRecoversAfterTunnel() {
        val filter = KalmanFilter2D()
        val baseLat = 40.4168
        val baseLon = -3.7038
        val metersToDegLat = 1.0 / 111_194.9

        // Build steady track heading north
        for (i in 0 until 8) {
            val res = filter.update(
                LocationFix(
                    timestampMs = i * 2_000L,
                    lat = baseLat + (i * 2.8) * metersToDegLat,
                    lon = baseLon,
                    accuracyM = 5f
                )
            )
            assertFalse(res.rejectedAsOutlier)
        }

        // Inject sudden 180 m urban bounce
        val spike = filter.update(
            LocationFix(
                timestampMs = 16_000L,
                lat = baseLat + (22.4 + 180.0) * metersToDegLat,
                lon = baseLon,
                accuracyM = 5f
            )
        )
        assertTrue("180 m spike must be rejected by Mahalanobis gate", spike.rejectedAsOutlier)

        // Simulate 3 consecutive legitimate fixes after exiting a tunnel (180 m ahead)
        val r1 = filter.update(LocationFix(18_000L, baseLat + 200.0 * metersToDegLat, baseLon, 5f))
        val r2 = filter.update(LocationFix(20_000L, baseLat + 202.8 * metersToDegLat, baseLon, 5f))
        val r3 = filter.update(LocationFix(22_000L, baseLat + 205.6 * metersToDegLat, baseLon, 5f))

        // spike (1st) and r1 (2nd) are rejected; r2 (3rd consecutive outlier) re-anchors the filter
        assertTrue(r1.rejectedAsOutlier)
        assertFalse("3rd consecutive outlier should re-anchor the filter", r2.rejectedAsOutlier)
        assertTrue("Expected reanchored flag on reset fix", r2.reanchored)
        assertFalse("Following fix should track normally", r3.rejectedAsOutlier)
        assertFalse(r3.reanchored)
        assertTrue(hypot(r3.relXM, r3.relYM - 205.6) < 10.0)
    }
}
