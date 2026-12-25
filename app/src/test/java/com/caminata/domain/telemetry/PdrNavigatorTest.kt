package com.caminata.domain.telemetry

import com.caminata.domain.model.ImuSample
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

class PdrNavigatorTest {

    @Test
    fun advancesRelativePositionDuringSimulatedWalk() {
        val nav = PdrNavigator()
        nav.reset(heightCm = 175f, initialHeadingDeg = 0.0) // heading north (+Y)

        var stepEvents = 0
        var lastX = 0.0
        var lastY = 0.0

        for (i in 0 until 600) {
            val tMs = i * 20L
            val az = (9.81 + 2.5 * sin(2.0 * PI * 2.0 * (tMs / 1000.0))).toFloat()
            val update = nav.onImuSample(
                ImuSample(
                    timestampMs = tMs,
                    ax = 0f, ay = 0f, az = az,
                    gx = 0f, gy = 0f, gz = 0f,
                    mx = 45f, my = 0f, mz = 0f
                )
            )
            if (update != null) {
                stepEvents++
                lastX = update.relXM
                lastY = update.relYM
            }
        }

        val totalDist = hypot(lastX, lastY)
        assertTrue("Expected >= 15 steps, got $stepEvents", stepEvents >= 15)
        assertTrue("Expected displacement > 10 m, got $totalDist", totalDist > 10.0)
    }
}
