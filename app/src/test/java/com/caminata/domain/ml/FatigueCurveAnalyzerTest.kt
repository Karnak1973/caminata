package com.caminata.domain.ml

import com.caminata.domain.model.KmSplit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FatigueCurveAnalyzerTest {

    @Test
    fun detectsFatigueDropKilometerAndProposesNegativeSplit() {
        val analyzer = FatigueCurveAnalyzer(dropThresholdRatio = 0.08)
        val splits = listOf(
            split(1, 1.50f),
            split(2, 1.50f),
            split(3, 1.48f),
            split(4, 1.44f),
            split(5, 1.32f), // > 8% drop vs 1.50 baseline
            split(6, 1.28f)
        )

        val plan = analyzer.analyze(splits)
        assertEquals(5, plan.fatigueDropKm)
        assertTrue(plan.strategyTitle.contains("Negative split"))
    }

    @Test
    fun returnsIntervalsWhenPaceStaysStable() {
        val analyzer = FatigueCurveAnalyzer(dropThresholdRatio = 0.08)
        val splits = listOf(
            split(1, 1.45f),
            split(2, 1.46f),
            split(3, 1.45f),
            split(4, 1.44f),
            split(5, 1.43f)
        )

        val plan = analyzer.analyze(splits)
        assertNull(plan.fatigueDropKm)
        assertTrue(plan.strategyTitle.contains("Intervalos"))
    }

    private fun split(km: Int, speedMps: Float): KmSplit = KmSplit(
        sessionId = "s1",
        kmIndex = km,
        durationSec = (1000f / speedMps).toInt(),
        avgSpeedMps = speedMps,
        avgCadenceSpm = 118f,
        elevGainM = 5f,
        elevLossM = 5f,
        avgGrade = 0f
    )
}
