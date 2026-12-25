package com.caminata.domain.telemetry

import com.caminata.domain.model.LocationFix
import com.caminata.domain.model.WalkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionMetricsAccumulatorTest {

    @Test
    fun emitsExactKmSplitsForSyntheticWalk() {
        val accumulator = SessionMetricsAccumulator()
        accumulator.startSession(
            sessionId = "test-session",
            mode = WalkMode.PACE_PROGRESSION,
            startTimeMs = 0L,
            baseStrideMeters = 0.72,
            ttsEnabled = false
        )

        val baseLat = 40.4168
        val baseLon = -3.7038
        val metersToDegLat = 1.0 / 111_194.9
        val stepM = 3.0 // 1.5 m/s over 2s interval
        val totalFixes = 770 // ~2310 m

        val emittedSplits = mutableListOf<Int>()
        for (i in 0..totalFixes) {
            val distM = i * stepM
            val output = accumulator.onLocationFix(
                LocationFix(
                    timestampMs = i * 2_000L,
                    lat = baseLat + distM * metersToDegLat,
                    lon = baseLon,
                    accuracyM = 4f,
                    altitudeM = 650.0 + (i / 100.0)
                )
            )
            output?.newSplit?.let { emittedSplits.add(it.kmIndex) }
        }

        assertEquals(listOf(1, 2), emittedSplits)
        val telemetry = accumulator.currentTelemetry()
        assertTrue("Expected distance >= 2250 m, got ${telemetry.totalDistanceM}", telemetry.totalDistanceM >= 2250f)
        assertEquals(2, telemetry.completedSplits.size)
    }

    @Test
    fun staleInitialFixReanchorDoesNotInflateDistanceOrSplits() {
        val accumulator = SessionMetricsAccumulator()
        accumulator.startSession(
            sessionId = "stale-fix-test",
            mode = WalkMode.WEIGHT_LOSS,
            startTimeMs = 0L,
            baseStrideMeters = 0.72,
            ttsEnabled = false
        )

        // Stale cached initial fix in Mountain View, CA
        accumulator.onLocationFix(
            LocationFix(timestampMs = 0L, lat = 37.421998, lon = -122.084, accuracyM = 5f, altitudeM = 10.0)
        )

        // Real walk in Madrid (~10,459 km away): 10 valid steps heading north (~3 m each)
        val baseLat = 40.4168
        val baseLon = -3.7038
        val metersToDegLat = 1.0 / 111_194.9
        var splitsEmitted = 0

        for (i in 0 until 12) {
            val out = accumulator.onLocationFix(
                LocationFix(
                    timestampMs = (i + 1) * 2_000L,
                    lat = baseLat + (i * 3.0) * metersToDegLat,
                    lon = baseLon,
                    accuracyM = 5f,
                    altitudeM = 650.0
                )
            )
            if (out?.newSplit != null) splitsEmitted++
        }

        val telemetry = accumulator.currentTelemetry()
        assertEquals("Re-anchor jump must not emit fake km splits", 0, splitsEmitted)
        assertTrue(
            "Expected distance < 60 m after re-anchor, got ${telemetry.totalDistanceM}",
            telemetry.totalDistanceM in 15f..60f
        )
        assertEquals(2, telemetry.rejectedOutliersCount)
        assertTrue(
            "Expected stale Mountain View point removed from path",
            telemetry.pathCoordinates.all { it.lat > 40.0 }
        )
    }
}
