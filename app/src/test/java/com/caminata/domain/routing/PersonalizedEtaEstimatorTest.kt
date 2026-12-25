package com.caminata.domain.routing

import com.caminata.domain.model.LatLon
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalizedEtaEstimatorTest {

    @Test
    fun differentiatesWorkoutWeightLossAndRelaxAndFlagsSteepSlope() {
        val estimator = PersonalizedEtaEstimator(segmentLengthM = 50.0)
        val baseLat = 40.4168
        val baseLon = -3.7038
        val metersToDegLat = 1.0 / 111_194.9

        // 1 km uphill path with 8% grade (80 m gain over 1000 m)
        val route = listOf(
            LatLon(baseLat, baseLon),
            LatLon(baseLat + 1000.0 * metersToDegLat, baseLon)
        )
        val uphillDem = object : ElevationProvider {
            override fun elevationAt(lat: Double, lon: Double): Double {
                val distM = (lat - baseLat) / metersToDegLat
                return 600.0 + distM * 0.08
            }
        }

        val eta = estimator.estimate(route, uphillDem, speedModel = null, fatigue7d = 0.0)
        assertTrue(eta.workoutEta.durationSec < eta.weightLossEta.durationSec)
        assertTrue(eta.weightLossEta.durationSec < eta.relaxEta.durationSec)
        assertTrue("8% climb must trigger Relax slope warning", eta.relaxSlopeWarning)
        assertTrue("Expected gain ~80m, got ${eta.elevationGainM}", eta.elevationGainM in 75f..85f)
    }
}
