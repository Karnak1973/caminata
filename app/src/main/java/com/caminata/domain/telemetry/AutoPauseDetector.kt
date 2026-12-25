package com.caminata.domain.telemetry

enum class AutoPauseTransition {
    NONE,
    AUTO_PAUSE,
    AUTO_RESUME
}

/**
 * Pure Kotlin detector for smart urban auto-pause at traffic lights and crosswalks.
 * - Pauses automatically after [stopDurationMs] with low speed (< [stopSpeedThresholdMps])
 *   and no recent step events.
 * - Resumes automatically on [resumeStepsRequired] steps inside [resumeStepWindowMs]
 *   OR sustained walking speed (>= [resumeSpeedThresholdMps]) for [resumeSpeedHoldMs].
 * - Never overrides a manual user pause.
 */
class AutoPauseDetector(
    private val stopSpeedThresholdMps: Float = 0.35f,
    private val stopDurationMs: Long = 6_000L,
    private val noStepGraceMs: Long = 4_000L,
    private val resumeStepsRequired: Int = 3,
    private val resumeStepWindowMs: Long = 5_000L,
    private val resumeSpeedThresholdMps: Float = 0.75f,
    private val resumeSpeedHoldMs: Long = 2_000L
) {
    private var enabled: Boolean = true
    private var stoppedSinceMs: Long? = null
    private var movingSinceMs: Long? = null
    private var lastStepMs: Long? = null
    private val resumeStepTimestamps = ArrayDeque<Long>()

    fun reset() {
        stoppedSinceMs = null
        movingSinceMs = null
        lastStepMs = null
        resumeStepTimestamps.clear()
    }

    fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
        if (!enabled) {
            stoppedSinceMs = null
            movingSinceMs = null
            resumeStepTimestamps.clear()
        }
    }

    fun onStep(timestampMs: Long, isCurrentlyAutoPaused: Boolean): AutoPauseTransition {
        lastStepMs = timestampMs
        stoppedSinceMs = null
        if (!enabled || !isCurrentlyAutoPaused) return AutoPauseTransition.NONE

        resumeStepTimestamps.addLast(timestampMs)
        while (resumeStepTimestamps.isNotEmpty() &&
            timestampMs - resumeStepTimestamps.first() > resumeStepWindowMs
        ) {
            resumeStepTimestamps.removeFirst()
        }
        return if (resumeStepTimestamps.size >= resumeStepsRequired) {
            resumeStepTimestamps.clear()
            movingSinceMs = null
            AutoPauseTransition.AUTO_RESUME
        } else {
            AutoPauseTransition.NONE
        }
    }

    fun evaluate(
        timestampMs: Long,
        speedMps: Float,
        isCurrentlyAutoPaused: Boolean
    ): AutoPauseTransition {
        if (!enabled) return AutoPauseTransition.NONE

        if (isCurrentlyAutoPaused) {
            if (speedMps >= resumeSpeedThresholdMps) {
                val start = movingSinceMs ?: timestampMs.also { movingSinceMs = it }
                if (timestampMs - start >= resumeSpeedHoldMs) {
                    movingSinceMs = null
                    resumeStepTimestamps.clear()
                    return AutoPauseTransition.AUTO_RESUME
                }
            } else {
                movingSinceMs = null
            }
            return AutoPauseTransition.NONE
        }

        val recentStep = lastStepMs != null && (timestampMs - lastStepMs!!) < noStepGraceMs
        if (speedMps < stopSpeedThresholdMps && !recentStep) {
            val start = stoppedSinceMs ?: timestampMs.also { stoppedSinceMs = it }
            if (timestampMs - start >= stopDurationMs) {
                stoppedSinceMs = null
                resumeStepTimestamps.clear()
                return AutoPauseTransition.AUTO_PAUSE
            }
        } else {
            stoppedSinceMs = null
        }
        return AutoPauseTransition.NONE
    }
}
