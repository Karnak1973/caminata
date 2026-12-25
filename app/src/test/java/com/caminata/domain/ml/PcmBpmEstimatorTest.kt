package com.caminata.domain.ml

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class PcmBpmEstimatorTest {

    @Test
    fun detectsSynthetic120BpmPulseTrain() {
        val sampleRate = 11_025
        val durationSec = 10
        val totalSamples = sampleRate * durationSec
        val samples = ShortArray(totalSamples)
        val beatIntervalSamples = sampleRate / 2 // 2 beats per second = 120 BPM

        for (i in 0 until totalSamples) {
            val posInBeat = i % beatIntervalSamples
            val envelope = if (posInBeat < 600) 1.0 - (posInBeat / 600.0) else 0.0
            val tone = sin(2.0 * PI * 220.0 * i / sampleRate)
            samples[i] = (envelope * tone * 24000.0).toInt().toShort()
        }

        val estimated = PcmBpmEstimator.estimateBpm(samples, sampleRateHz = sampleRate)
        assertNotNull("Expected valid BPM estimate", estimated)
        assertTrue("Expected BPM ~120, got $estimated", abs(estimated!! - 120) <= 6)
    }
}
