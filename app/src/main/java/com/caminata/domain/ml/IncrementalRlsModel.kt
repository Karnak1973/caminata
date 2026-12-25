package com.caminata.domain.ml

import com.caminata.domain.model.MlModelState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin Recursive Least Squares (online Ridge Regression with forgetting factor).
 * Runs in O(d^2) time (< 1 ms for d = 7) with zero external ML runtime dependencies.
 *
 * Update equations:
 *   k_t = P_{t-1} x_t / (lambda + x_t^T P_{t-1} x_t)
 *   w_t = w_{t-1} + k_t * (y_t - x_t^T w_{t-1})
 *   P_t = (1 / lambda) * (I - k_t x_t^T) P_{t-1}
 */
class IncrementalRlsModel(
    val modelKey: String,
    val dim: Int,
    val forgettingFactor: Double = 0.98,
    private val priorAlpha: Double = 1.0,
    private val minDiagCov: Double = 1e-4,
    private val maxDiagCov: Double = 100.0
) {
    val weights: DoubleArray = DoubleArray(dim)
    val cov: DoubleArray = DoubleArray(dim * dim)
    var updateCount: Int = 0
        private set

    init {
        reset()
    }

    fun reset(initialWeights: DoubleArray? = null) {
        if (initialWeights != null && initialWeights.size == dim) {
            initialWeights.copyInto(weights)
        } else {
            weights.fill(0.0)
        }
        cov.fill(0.0)
        val diag = 1.0 / max(1e-6, priorAlpha)
        for (i in 0 until dim) {
            cov[i * dim + i] = diag
        }
        updateCount = 0
    }

    fun predict(x: DoubleArray): Double {
        require(x.size == dim) { "Expected feature dim $dim, got ${x.size}" }
        var sum = 0.0
        for (i in 0 until dim) {
            sum += weights[i] * x[i]
        }
        return sum
    }

    fun update(x: DoubleArray, targetY: Double): Double {
        require(x.size == dim) { "Expected feature dim $dim, got ${x.size}" }

        // px = P_{t-1} * x_t
        val px = DoubleArray(dim)
        for (i in 0 until dim) {
            var s = 0.0
            val row = i * dim
            for (j in 0 until dim) {
                s += cov[row + j] * x[j]
            }
            px[i] = s
        }

        // denom = lambda + x_t^T * P_{t-1} * x_t
        var xPx = 0.0
        for (i in 0 until dim) {
            xPx += x[i] * px[i]
        }
        val denom = max(1e-9, forgettingFactor + xPx)
        val k = DoubleArray(dim) { i -> px[i] / denom }

        // prediction error
        val yHat = predict(x)
        val error = targetY - yHat

        // w_t = w_{t-1} + k_t * error
        for (i in 0 until dim) {
            weights[i] += k[i] * error
        }

        // P_t = (1 / lambda) * (P_{t-1} - k_t * px^T)
        val invLambda = 1.0 / forgettingFactor
        for (i in 0 until dim) {
            val row = i * dim
            for (j in 0 until dim) {
                cov[row + j] = (cov[row + j] - k[i] * px[j]) * invLambda
            }
        }

        // Enforce numerical symmetry and guard against covariance wind-up / collapse
        for (i in 0 until dim) {
            val diagIdx = i * dim + i
            cov[diagIdx] = min(maxDiagCov, max(minDiagCov, cov[diagIdx]))
            for (j in i + 1 until dim) {
                val avg = 0.5 * (cov[i * dim + j] + cov[j * dim + i])
                cov[i * dim + j] = avg
                cov[j * dim + i] = avg
            }
        }

        updateCount++
        return error
    }

    fun toState(schemaVersion: Int = 1, nowMs: Long = System.currentTimeMillis()): MlModelState =
        MlModelState(
            modelKey = modelKey,
            schemaVersion = schemaVersion,
            featureDim = dim,
            forgettingFactor = forgettingFactor,
            weightsBytes = BinaryVectorCodec.encode(weights),
            covMatrixBytes = BinaryVectorCodec.encode(cov),
            extraStatsBytes = null,
            updateCount = updateCount,
            lastUpdatedMs = nowMs
        )

    fun loadFromState(state: MlModelState): Boolean {
        if (state.featureDim != dim) return false
        val w = BinaryVectorCodec.decode(state.weightsBytes)
        val p = BinaryVectorCodec.decode(state.covMatrixBytes)
        if (w.size != dim || p.size != dim * dim) return false
        w.copyInto(weights)
        p.copyInto(cov)
        updateCount = state.updateCount
        return true
    }

    companion object {
        const val KEY_EFFORT = "rls_effort_v1"
        const val KEY_SPEED = "rls_speed_v1"
        const val BIOMETRIC_DIM = 7
    }
}

object BiometricFeatureExtractor {
    /**
     * Normalized 7-feature biometric vector:
     *   [1.0, cadenceNorm, grade, grade^2, fatigue7dNorm, kmAccumNorm, hrRatio]
     */
    fun build(
        cadenceSpm: Double,
        grade: Double,
        fatigue7d: Double,
        kmAccumulated: Double,
        hrBpm: Int? = null,
        maxHrBpm: Int? = null
    ): DoubleArray {
        val g = grade.coerceIn(-0.25, 0.25)
        val hrRatio = if (hrBpm != null && maxHrBpm != null && maxHrBpm > 100) {
            (hrBpm.toDouble() / maxHrBpm.toDouble()).coerceIn(0.3, 1.05)
        } else {
            0.0
        }
        return doubleArrayOf(
            1.0,
            ((cadenceSpm - 110.0) / 25.0).coerceIn(-3.0, 4.0),
            g,
            g * g,
            (fatigue7d / 20.0).coerceIn(0.0, 3.0),
            (kmAccumulated / 10.0).coerceIn(0.0, 5.0),
            hrRatio
        )
    }
}

object BinaryVectorCodec {
    fun encode(values: DoubleArray): ByteArray {
        val buffer = ByteBuffer.allocate(values.size * 8).order(ByteOrder.LITTLE_ENDIAN)
        for (v in values) buffer.putDouble(v)
        return buffer.array()
    }

    fun decode(bytes: ByteArray): DoubleArray {
        val count = bytes.size / 8
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return DoubleArray(count) { buffer.double }
    }
}
