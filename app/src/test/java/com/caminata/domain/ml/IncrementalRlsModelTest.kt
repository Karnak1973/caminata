package com.caminata.domain.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class IncrementalRlsModelTest {

    @Test
    fun learnsLinearRelationshipAndRoundTripsBinarySerialization() {
        val model = IncrementalRlsModel(modelKey = "test_rls", dim = 4, forgettingFactor = 0.99, priorAlpha = 0.1)
        val trueW = doubleArrayOf(2.0, 0.8, -1.5, 0.3)

        for (i in 0 until 80) {
            val x = doubleArrayOf(
                1.0,
                (i % 7 - 3) * 0.4,
                ((i * 3) % 11 - 5) * 0.05,
                (i % 5) * 0.2
            )
            val y = trueW.indices.sumOf { trueW[it] * x[it] }
            model.update(x, y)
        }

        val testX = doubleArrayOf(1.0, 0.5, 0.1, 0.4)
        val expected = trueW.indices.sumOf { trueW[it] * testX[it] }
        val predicted = model.predict(testX)
        assertTrue("Expected prediction close to $expected, got $predicted", abs(predicted - expected) < 0.05)

        val serialized = model.toState()
        val restored = IncrementalRlsModel(modelKey = "test_rls", dim = 4, forgettingFactor = 0.99)
        assertTrue(restored.loadFromState(serialized))
        assertEquals(80, restored.updateCount)
        assertEquals(predicted, restored.predict(testX), 1e-9)
    }
}
