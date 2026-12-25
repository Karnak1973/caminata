package com.caminata.domain.ml

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure-Kotlin PCM BPM estimator using short-frame energy envelope, rectified onset novelty,
 * and normalized autocorrelation in the walking/running tempo band (60..175 BPM).
 */
object PcmBpmEstimator {
    fun estimateBpm(
        samples: ShortArray,
        sampleRateHz: Int = 11_025,
        minBpm: Int = 60,
        maxBpm: Int = 175
    ): Int? {
        if (samples.size < sampleRateHz * 4) return null // require >= 4 seconds of audio

        val frameSize = max(128, (sampleRateHz * 0.023).roundToInt()) // ~23 ms windows
        val hopSize = frameSize
        val numFrames = samples.size / hopSize
        if (numFrames < 60) return null

        // 1. Frame energy envelope
        val energy = DoubleArray(numFrames)
        for (f in 0 until numFrames) {
            val start = f * hopSize
            var sumSq = 0.0
            for (i in 0 until frameSize) {
                val s = samples[start + i] / 32768.0
                sumSq += s * s
            }
            energy[f] = sumSq / frameSize
        }

        // 2. Rectified onset novelty curve (positive energy derivative)
        val onset = DoubleArray(numFrames)
        var meanOnset = 0.0
        for (f in 1 until numFrames) {
            val diff = max(0.0, energy[f] - energy[f - 1])
            onset[f] = diff
            meanOnset += diff
        }
        meanOnset /= numFrames
        if (meanOnset <= 1e-9) return null
        for (f in 0 until numFrames) {
            onset[f] -= meanOnset
        }

        // 3. Autocorrelation peak search across lag range matching [minBpm, maxBpm]
        val fps = sampleRateHz.toDouble() / hopSize
        val minLag = max(1, (fps * 60.0 / maxBpm).roundToInt())
        val maxLag = minOf(numFrames / 2, (fps * 60.0 / minBpm).roundToInt())
        if (minLag >= maxLag) return null

        var bestLag = -1
        var bestScore = Double.NEGATIVE_INFINITY
        for (lag in minLag..maxLag) {
            var corr = 0.0
            val count = numFrames - lag
            for (i in 0 until count) {
                corr += onset[i] * onset[i + lag]
            }
            val normalized = corr / count
            if (normalized > bestScore) {
                bestScore = normalized
                bestLag = lag
            }
        }
        if (bestLag <= 0 || bestScore <= 0.0) return null
        return ((fps * 60.0) / bestLag).roundToInt().coerceIn(minBpm, maxBpm)
    }
}
