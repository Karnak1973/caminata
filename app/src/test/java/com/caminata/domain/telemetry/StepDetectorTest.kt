package com.caminata.domain.telemetry

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class StepDetectorTest {

    @Test
    fun countsSyntheticTwoHertzWalkingSteps() {
        val detector = StepDetector()
        var steps = 0
        // 10 seconds at 50 Hz = 500 samples, 2 Hz cadence = ~20 steps
        for (i in 0 until 500) {
            val tMs = i * 20L
            val az = (9.81 + 2.4 * sin(2.0 * PI * 2.0 * (tMs / 1000.0))).toFloat()
            if (detector.onAccelerometerSample(0f, 0f, az, tMs) != null) {
                steps++
            }
        }
        assertTrue("Expected ~18-21 steps, got $steps", steps in 17..22)
    }

    @Test
    fun ignoresSmallStationaryVibration() {
        val detector = StepDetector()
        var steps = 0
        for (i in 0 until 300) {
            val tMs = i * 20L
            val az = (9.81 + 0.15 * sin(2.0 * PI * 3.0 * (tMs / 1000.0))).toFloat()
            if (detector.onAccelerometerSample(0f, 0f, az, tMs) != null) steps++
        }
        assertTrue("Expected 0 steps on stationary tremor, got $steps", steps == 0)
    }
}
