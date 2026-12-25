package com.caminata.domain.prescription

import com.caminata.domain.model.WalkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CoachingEngineTest {

    @Test
    fun relaxModeNeverEmitsPerformanceCue() {
        val engine = CoachingEngine()
        for (i in 0..20) {
            val cue = engine.evaluateSample(
                mode = WalkMode.RELAX,
                cadenceSpm = 70, // intentionally very slow
                timestampMs = i * 5_000L,
                ttsEnabled = true
            )
            assertNull(cue)
        }
    }

    @Test
    fun weightLossTriggersAndRespectsCooldown() {
        val engine = CoachingEngine(windowMs = 30_000L, cooldownMs = 90_000L, hysteresisSpm = 4, minSamplesForAlert = 5)
        var firstCueTime: Long? = null
        var secondCueTime: Long? = null

        for (i in 0..40) {
            val ts = i * 5_000L
            val cue = engine.evaluateSample(
                mode = WalkMode.WEIGHT_LOSS,
                cadenceSpm = 90, // below 108 - 4 = 104
                timestampMs = ts,
                ttsEnabled = true
            )
            if (cue != null) {
                if (firstCueTime == null) {
                    firstCueTime = ts
                    assertEquals("cadence_low", cue.reason)
                } else if (secondCueTime == null) {
                    secondCueTime = ts
                }
            }
        }

        assertNotNull("Expected first low-cadence cue", firstCueTime)
        assertNotNull("Expected second cue after cooldown", secondCueTime)
        assertTrueCooldown(firstCueTime!!, secondCueTime!!, 90_000L)
    }

    private fun assertTrueCooldown(firstMs: Long, secondMs: Long, minCooldownMs: Long) {
        assertEquals(true, (secondMs - firstMs) >= minCooldownMs)
    }
}
