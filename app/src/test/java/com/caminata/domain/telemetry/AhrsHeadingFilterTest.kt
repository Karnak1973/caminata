package com.caminata.domain.telemetry

import com.caminata.domain.model.ImuSample
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AhrsHeadingFilterTest {

    @Test
    fun detectsAndRejectsMagneticInterferenceSpike() {
        val filter = AhrsHeadingFilter(interferenceToleranceRatio = 0.15)
        // Seed nominal Earth magnetic field (~45 uT north)
        val clean = ImuSample(
            timestampMs = 0L,
            ax = 0f, ay = 0f, az = 9.81f,
            gx = 0f, gy = 0f, gz = 0f,
            mx = 45f, my = 0f, mz = 0f
        )
        val r0 = filter.update(clean)
        assertFalse(r0.magneticInterference)

        // Sudden 120 uT magnetic disturbance (e.g., elevator / steel beam)
        val disturbed = clean.copy(timestampMs = 20L, mx = 0f, my = 120f, mz = 0f)
        val r1 = filter.update(disturbed)
        assertTrue("Must flag strong magnetic interference", r1.magneticInterference)
        // Heading should remain anchored near r0 instead of snapping 90 deg
        assertTrue(kotlin.math.abs(r1.headingDeg - r0.headingDeg) < 5f)
    }
}
