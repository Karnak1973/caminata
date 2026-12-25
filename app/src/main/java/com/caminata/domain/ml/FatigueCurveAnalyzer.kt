package com.caminata.domain.ml

import com.caminata.domain.model.KmSplit
import com.caminata.domain.model.PaceProgressionPlan
import kotlin.math.roundToInt

/**
 * Analyzes historical per-kilometer splits to detect the critical fatigue drop kilometer (k_drop)
 * where pace slows by more than [dropThresholdRatio] vs. the early-kilometer baseline.
 */
class FatigueCurveAnalyzer(
    private val dropThresholdRatio: Double = 0.08
) {
    fun analyze(splits: List<KmSplit>): PaceProgressionPlan {
        if (splits.size < 4) {
            return PaceProgressionPlan(
                fatigueDropKm = null,
                baselineSpeedMps = splits.takeIf { it.isNotEmpty() }?.map { it.avgSpeedMps.toDouble() }?.average()?.toFloat(),
                strategyTitle = "Calibración inicial",
                strategySummary = "Registra al menos 4 parciales de kilómetro para detectar dónde cae tu ritmo."
            )
        }

        // Compute median speed for early kilometers (1..2) within realistic human walking bounds
        val earlySpeeds = splits.filter { it.kmIndex in 1..2 && it.avgSpeedMps in 0.4f..3.8f }
            .map { it.avgSpeedMps.toDouble() }
            .sorted()
        if (earlySpeeds.isEmpty()) {
            return PaceProgressionPlan(
                fatigueDropKm = null,
                baselineSpeedMps = null,
                strategyTitle = "Datos insuficientes",
                strategySummary = "Necesitas parciales de los primeros kilómetros para estimar tu curva de fatiga."
            )
        }

        val baselineSpeed = earlySpeeds[earlySpeeds.size / 2]
        val avgSpeedByKm = splits
            .filter { it.kmIndex >= 3 && it.avgSpeedMps in 0.35f..3.8f }
            .groupBy { it.kmIndex }
            .toSortedMap()
            .mapValues { (_, list) -> list.map { it.avgSpeedMps.toDouble() }.average() }

        val dropKm = avgSpeedByKm.entries.firstOrNull { (_, avgSpeed) ->
            avgSpeed < baselineSpeed * (1.0 - dropThresholdRatio)
        }?.key

        val basePaceSec = (1000.0 / baselineSpeed).roundToInt()

        return if (dropKm != null) {
            // Negative split prescription: start 5% conservative, push past dropKm - 1
            val firstHalfPace = (basePaceSec * 1.05).roundToInt()
            val secondHalfPace = (basePaceSec * 0.97).roundToInt()
            PaceProgressionPlan(
                fatigueDropKm = dropKm,
                baselineSpeedMps = baselineSpeed.toFloat(),
                strategyTitle = "Negative split (km $dropKm crítico)",
                strategySummary = "Tu ritmo suele caer en el km $dropKm. Empieza ~5% más suave " +
                    "(${formatPace(firstHalfPace)}/km) y progresa desde el km ${(dropKm - 1).coerceAtLeast(2)} " +
                    "hacia ${formatPace(secondHalfPace)}/km.",
                recommendedNegativeSplitFirstHalfPaceSec = firstHalfPace,
                recommendedSecondHalfPaceSec = secondHalfPace
            )
        } else {
            // No fatigue drop detected -> propose brisk walking intervals
            val fastPace = (basePaceSec * 0.93).roundToInt()
            PaceProgressionPlan(
                fatigueDropKm = null,
                baselineSpeedMps = baselineSpeed.toFloat(),
                strategyTitle = "Intervalos de caminata rápida",
                strategySummary = "Ritmo estable (${formatPace(basePaceSec)}/km). Prueba bloques de " +
                    "2 min rápidos (~${formatPace(fastPace)}/km) y 2 min de recuperación para subir la media.",
                recommendedNegativeSplitFirstHalfPaceSec = basePaceSec,
                recommendedSecondHalfPaceSec = fastPace
            )
        }
    }

    private fun formatPace(sec: Int): String = "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}"
}
