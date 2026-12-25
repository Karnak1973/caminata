package com.caminata.domain.telemetry

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoPauseDetectorTest {

    @Test
    fun pausesAfterSixSecondsStoppedAndResumesOnThreeSteps() {
        val detector = AutoPauseDetector()
        assertEquals(AutoPauseTransition.NONE, detector.evaluate(0L, 0.1f, isCurrentlyAutoPaused = false))
        assertEquals(AutoPauseTransition.NONE, detector.evaluate(4_000L, 0.1f, isCurrentlyAutoPaused = false))
        assertEquals(AutoPauseTransition.AUTO_PAUSE, detector.evaluate(6_000L, 0.1f, isCurrentlyAutoPaused = false))

        assertEquals(AutoPauseTransition.NONE, detector.onStep(7_000L, isCurrentlyAutoPaused = true))
        assertEquals(AutoPauseTransition.NONE, detector.onStep(7_600L, isCurrentlyAutoPaused = true))
        assertEquals(AutoPauseTransition.AUTO_RESUME, detector.onStep(8_200L, isCurrentlyAutoPaused = true))
    }

    @Test
    fun resumesOnSustainedGpsWalkingSpeed() {
        val detector = AutoPauseDetector()
        assertEquals(AutoPauseTransition.NONE, detector.evaluate(1_000L, 1.1f, isCurrentlyAutoPaused = true))
        assertEquals(AutoPauseTransition.AUTO_RESUME, detector.evaluate(3_100L, 1.1f, isCurrentlyAutoPaused = true))
    }

    @Test
    fun neverAutoPausesWhenDisabled() {
        val detector = AutoPauseDetector()
        detector.setEnabled(false)
        assertEquals(AutoPauseTransition.NONE, detector.evaluate(0L, 0f, isCurrentlyAutoPaused = false))
        assertEquals(AutoPauseTransition.NONE, detector.evaluate(15_000L, 0f, isCurrentlyAutoPaused = false))
    }
}
