package com.caminata.domain.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ElevationProcessorTest {

    @Test
    fun ignoresSmallNoiseOnFlatTerrain() {
        val processor = ElevationProcessor(hysteresisMeters = 2.5, gpsSmoothingAlpha = 1.0)
        val samples = listOf(100.0, 101.2, 99.1, 101.5, 98.8, 100.9, 99.5, 100.2)
        samples.forEachIndexed { idx, alt ->
            processor.onGpsAltitude(alt, accuracyM = 5f, timestampMs = idx * 2_000L)
        }
        val state = processor.currentState()
        assertEquals(0f, state.cumulativeGainM, 0.01f)
        assertEquals(0f, state.cumulativeLossM, 0.01f)
    }

    @Test
    fun accumulatesRealClimbAndDescent() {
        val processor = ElevationProcessor(hysteresisMeters = 2.5, gpsSmoothingAlpha = 1.0)
        val samples = listOf(100.0, 103.0, 107.0, 112.0, 109.0, 104.0)
        samples.forEachIndexed { idx, alt ->
            processor.onGpsAltitude(alt, accuracyM = 5f, timestampMs = idx * 2_000L)
        }
        val state = processor.currentState()
        assertTrue("Expected gain ~12m, got ${state.cumulativeGainM}", state.cumulativeGainM in 11.5f..12.5f)
        assertTrue("Expected loss ~8m, got ${state.cumulativeLossM}", state.cumulativeLossM in 7.5f..8.5f)
    }
}
