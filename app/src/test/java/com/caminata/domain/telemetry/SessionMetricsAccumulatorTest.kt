package com.caminata.domain.telemetry

import com.caminata.domain.model.LatLon
import com.caminata.domain.model.LocationFix
import com.caminata.domain.model.TrackingSource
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

    @Test
    fun pdrStepsWithAnchorProjectRouteOntoMapCoordinates() {
        val accumulator = SessionMetricsAccumulator()
        val anchor = LatLon(40.4150, -3.6880)
        accumulator.startSession(
            sessionId = "pdr-proj-test",
            mode = WalkMode.WEIGHT_LOSS,
            startTimeMs = 0L,
            baseStrideMeters = 0.75,
            ttsEnabled = false,
            trackingSource = TrackingSource.PDR,
            pdrAnchorLatLon = anchor
        )

        var lastLat: Double? = null
        for (i in 1..10) {
            val out = accumulator.onPdrStep(
                PdrStepUpdate(
                    timestampMs = i * 500L,
                    relXM = 0.0,
                    relYM = i * 0.75, // 7.5 m north
                    stepLengthM = 0.75,
                    headingDeg = 0f,
                    cadenceSpm = 120,
                    accelStdMps2 = 1.0,
                    magneticInterference = false
                )
            )
            lastLat = out?.trackPoint?.lat
        }

        val telemetry = accumulator.currentTelemetry()
        val movedNorthM = ((telemetry.currentLatLon!!.lat - anchor.lat) * 111_194.9)
        assertTrue("Expected ~7.5 m northward shift, got $movedNorthM m", movedNorthM in 6.5..8.5)
        assertTrue("Expected projected trackPoint.lat", lastLat != null && lastLat > anchor.lat)
        assertTrue("Expected multiple map path coordinates", telemetry.pathCoordinates.size >= 4)
    }

    @Test
    fun pdrNetworkTriangulationAnchorsAndCorrectsDrift() {
        val accumulator = SessionMetricsAccumulator()
        accumulator.startSession(
            sessionId = "pdr-net-test",
            mode = WalkMode.RELAX,
            startTimeMs = 0L,
            baseStrideMeters = 0.72,
            ttsEnabled = false,
            trackingSource = TrackingSource.PDR,
            pdrAnchorLatLon = null
        )

        val anchorOut = accumulator.onNetworkTriangulationFix(
            LocationFix(
                timestampMs = 1_000L,
                lat = 40.4150,
                lon = -3.6880,
                accuracyM = 35f,
                provider = "network_triangulation"
            )
        )
        assertTrue("Expected anchor coordinate set", anchorOut?.telemetry?.currentLatLon != null)

        // Step happened recently, network fix is 50 m north -> should apply gentle 20% correction (~10 m max 15 m)
        accumulator.onPdrStep(
            PdrStepUpdate(
                timestampMs = 2_000L,
                relXM = 0.0,
                relYM = 1.0,
                stepLengthM = 1.0,
                headingDeg = 0f,
                cadenceSpm = 110,
                accelStdMps2 = 1.0,
                magneticInterference = false
            )
        )
        val beforeLat = accumulator.currentTelemetry().currentLatLon!!.lat
        accumulator.onNetworkTriangulationFix(
            LocationFix(
                timestampMs = 4_000L,
                lat = beforeLat + (50.0 / 111_194.9),
                lon = -3.6880,
                accuracyM = 40f,
                provider = "network_triangulation"
            )
        )
        val afterLat = accumulator.currentTelemetry().currentLatLon!!.lat
        val corrM = (afterLat - beforeLat) * 111_194.9
        assertTrue("Expected gentle drift correction (5..15 m), got $corrM m", corrM in 5.0..15.0)
    }
}
