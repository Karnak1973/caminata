package com.caminata.service

import com.caminata.domain.model.LiveTelemetry
import com.caminata.domain.model.LocationFix
import com.caminata.domain.model.PlannedRoute
import com.caminata.domain.model.SessionStatus
import com.caminata.domain.model.TrackingSource
import com.caminata.domain.model.WalkChallenge
import com.caminata.domain.model.WalkMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared in-process state bridge between WalkTrackingService and Compose UI ViewModels.
 */
@Singleton
class TrackingSessionController @Inject constructor() {
    private val _telemetry = MutableStateFlow(LiveTelemetry())
    val telemetry: StateFlow<LiveTelemetry> = _telemetry.asStateFlow()

    private val _previewFix = MutableStateFlow<LocationFix?>(null)
    val previewFix: StateFlow<LocationFix?> = _previewFix.asStateFlow()

    private val _activePlannedRoute = MutableStateFlow<PlannedRoute?>(null)
    val activePlannedRoute: StateFlow<PlannedRoute?> = _activePlannedRoute.asStateFlow()

    private val _pendingFeedbackSessionId = MutableStateFlow<String?>(null)
    val pendingFeedbackSessionId: StateFlow<String?> = _pendingFeedbackSessionId.asStateFlow()

    private val _lastCueMessage = MutableStateFlow<String?>(null)
    val lastCueMessage: StateFlow<String?> = _lastCueMessage.asStateFlow()

    fun updateTelemetry(value: LiveTelemetry) {
        _telemetry.value = value
    }

    fun updatePreviewFix(fix: LocationFix?) {
        _previewFix.value = fix
    }

    fun updatePlannedRoute(route: PlannedRoute?) {
        _activePlannedRoute.value = route
    }

    fun updateModeWhileIdle(mode: WalkMode) {
        _telemetry.update {
            if (it.status == SessionStatus.IDLE || it.status == SessionStatus.FINISHED) {
                it.copy(mode = mode)
            } else {
                it
            }
        }
    }

    fun updateTrackingSourceWhileIdle(source: TrackingSource) {
        _telemetry.update {
            if (it.status == SessionStatus.IDLE || it.status == SessionStatus.FINISHED) {
                it.copy(trackingSource = source)
            } else {
                it
            }
        }
    }

    fun setChallengeWhileIdle(challenge: WalkChallenge?) {
        _telemetry.update {
            if (it.status == SessionStatus.IDLE || it.status == SessionStatus.FINISHED) {
                it.copy(activeChallenge = challenge, challengeProgress = null)
            } else {
                it
            }
        }
    }

    fun updateTtsEnabled(enabled: Boolean) {
        _telemetry.update { it.copy(ttsEnabled = enabled) }
    }

    fun onSessionFinished(sessionId: String, mode: WalkMode, source: TrackingSource) {
        _pendingFeedbackSessionId.value = sessionId
        _telemetry.value = LiveTelemetry(
            mode = mode,
            trackingSource = source,
            activeChallenge = _telemetry.value.activeChallenge,
            ttsEnabled = _telemetry.value.ttsEnabled
        )
    }

    fun clearPendingFeedback() {
        _pendingFeedbackSessionId.value = null
    }

    fun postCueMessage(message: String?) {
        _lastCueMessage.value = message
    }
}
