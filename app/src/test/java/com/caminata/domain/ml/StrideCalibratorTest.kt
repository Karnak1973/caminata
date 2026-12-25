package com.caminata.domain.ml

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class StrideCalibratorTest {

    @Test
    fun rejectsNoisyOrCurvedSegmentsAndLearnsStrideFromCleanOnes() {
        val calibrator = StrideCalibrator()
        val coldStart = calibrator.estimateStrideMeters(cadenceSpm = 120.0, accelStdMps2 = 1.0, heightCm = 175f)
        assertTrue(coldStart in 0.70..0.75)

        // Curved segment must be rejected
        assertFalse(
            calibrator.observeSegment(
                StrideCalibrationSegment(
                    gpsDistanceM = 30.0,
                    stepCount = 40,
                    durationSec = 20.0,
                    avgAccuracyM = 5.0,
                    straightnessRatio = 0.65,
                    accelStdMps2 = 1.0
                )
            )
        )

        // Feed 15 clean straight segments with true stride = 0.80 m
        repeat(15) {
            assertTrue(
                calibrator.observeSegment(
                    StrideCalibrationSegment(
                        gpsDistanceM = 32.0,
                        stepCount = 40,
                        durationSec = 20.0,
                        avgAccuracyM = 4.5,
                        straightnessRatio = 0.97,
                        accelStdMps2 = 1.0
                    )
                )
            )
        }

        val learned = calibrator.estimateStrideMeters(cadenceSpm = 120.0, accelStdMps2 = 1.0, heightCm = 175f)
        assertTrue("Expected learned stride close to 0.80 m, got $learned", abs(learned - 0.80) < 0.06)
    }
}
