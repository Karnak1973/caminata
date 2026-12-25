package com.caminata.ui.session

import android.content.Context
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.caminata.data.local.preferences.CaminataPreferences
import com.caminata.data.map.OfflineMapConfigProvider
import com.caminata.domain.ml.FatigueCurveAnalyzer
import com.caminata.domain.ml.PostSessionMlCoordinator
import com.caminata.domain.model.LiveTelemetry
import com.caminata.domain.model.LocationFix
import com.caminata.domain.model.PaceProgressionPlan
import com.caminata.domain.model.PlannedRoute
import com.caminata.domain.model.SessionStatus
import com.caminata.domain.model.ThemeMode
import com.caminata.domain.model.TrackingSource
import com.caminata.domain.model.WalkChallenge
import com.caminata.domain.model.WalkMode
import com.caminata.domain.repository.WalkRepository
import com.caminata.service.GpsLocationSource
import com.caminata.service.TrackingSessionController
import com.caminata.service.WalkTrackingService
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SessionUiState(
    val telemetry: LiveTelemetry = LiveTelemetry(),
    val pmtilesFilePath: String? = null,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val preferencesLoaded: Boolean = false,
    val mapStyleJson: String = "",
    val fallbackStyleJson: String = "",
    val hasPmTilesMap: Boolean = false,
    val hasLocationPermission: Boolean = false,
    val isSystemLocationEnabled: Boolean = true,
    val previewFix: LocationFix? = null,
    val previewFixCount: Int = 0,
    val lastCueMessage: String? = null,
    val pendingFeedbackSessionId: String? = null,
    val pacePlan: PaceProgressionPlan? = null,
    val activePlannedRoute: PlannedRoute? = null
)

private data class LocationPreviewSnapshot(
    val hasPermission: Boolean = false,
    val isLocationEnabled: Boolean = true,
    val previewFix: LocationFix? = null,
    val fixCount: Int = 0
)

@HiltViewModel
class SessionViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val controller: TrackingSessionController,
    private val preferences: CaminataPreferences,
    private val offlineMapConfigProvider: OfflineMapConfigProvider,
    private val walkRepository: WalkRepository,
    private val postSessionMlCoordinator: PostSessionMlCoordinator,
    private val gpsLocationSource: GpsLocationSource
) : ViewModel() {

    private val fallbackJson: String = offlineMapConfigProvider.loadFallbackStyleJson()
    private val pacePlanState = MutableStateFlow<PaceProgressionPlan?>(null)
    private val fatigueAnalyzer = FatigueCurveAnalyzer()
    private val hasLocationPermission = MutableStateFlow(gpsLocationSource.hasLocationPermission())
    private val isSystemLocationEnabled = MutableStateFlow(gpsLocationSource.isSystemLocationEnabled())
    private val previewFixCount = MutableStateFlow(0)
    private var previewJob: Job? = null
    private var previewScreenActive = false

    private val locationSnapshotFlow = combine(
        hasLocationPermission,
        isSystemLocationEnabled,
        controller.previewFix,
        previewFixCount
    ) { hasPerm, locEnabled, fix, count ->
        LocationPreviewSnapshot(hasPerm, locEnabled, fix, count)
    }

    val uiState: StateFlow<SessionUiState> = combine(
        combine(controller.telemetry, preferences.preferencesFlow) { t, p -> t to p },
        combine(controller.lastCueMessage, controller.pendingFeedbackSessionId, pacePlanState) { c, fb, plan ->
            Triple(c, fb, plan)
        },
        locationSnapshotFlow,
        controller.activePlannedRoute
    ) { (telemetry, prefs), (cue, pendingFeedbackId, pacePlan), loc, plannedRoute ->
        SessionUiState(
            telemetry = telemetry.copy(ttsEnabled = prefs.ttsEnabled, autoPauseEnabled = prefs.autoPauseEnabled),
            pmtilesFilePath = prefs.pmtilesFilePath,
            themeMode = prefs.themeMode,
            preferencesLoaded = true,
            mapStyleJson = offlineMapConfigProvider.buildStyleJson(prefs.pmtilesFilePath, prefs.themeMode == ThemeMode.DARK),
            fallbackStyleJson = offlineMapConfigProvider.loadFallbackStyleJson(prefs.themeMode == ThemeMode.DARK),
            hasPmTilesMap = !prefs.pmtilesFilePath.isNullOrBlank(),
            hasLocationPermission = loc.hasPermission,
            isSystemLocationEnabled = loc.isLocationEnabled,
            previewFix = loc.previewFix,
            previewFixCount = loc.fixCount,
            lastCueMessage = cue,
            pendingFeedbackSessionId = pendingFeedbackId,
            pacePlan = pacePlan,
            activePlannedRoute = plannedRoute
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SessionUiState(
            mapStyleJson = fallbackJson,
            fallbackStyleJson = fallbackJson,
            hasLocationPermission = gpsLocationSource.hasLocationPermission(),
            isSystemLocationEnabled = gpsLocationSource.isSystemLocationEnabled()
        )
    )

    init {
        viewModelScope.launch {
            preferences.preferencesFlow.collect { prefs ->
                controller.updateModeWhileIdle(prefs.lastWalkMode)
                controller.updateTtsEnabled(prefs.ttsEnabled)
            }
        }
        viewModelScope.launch {
            controller.telemetry.collect {
                syncPreviewCollector()
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            pacePlanState.value = fatigueAnalyzer.analyze(walkRepository.getRecentSplits(limit = 80))
        }
    }

    fun refreshLocationStatus() {
        hasLocationPermission.value = gpsLocationSource.hasLocationPermission()
        isSystemLocationEnabled.value = gpsLocationSource.isSystemLocationEnabled()
        syncPreviewCollector()
    }

    fun setPreviewActive(active: Boolean) {
        previewScreenActive = active
        syncPreviewCollector()
    }

    private fun syncPreviewCollector() {
        val telemetry = controller.telemetry.value
        val isIdle = telemetry.status == SessionStatus.IDLE || telemetry.status == SessionStatus.FINISHED
        val shouldCollect = previewScreenActive &&
            isIdle &&
            telemetry.trackingSource == TrackingSource.GPS &&
            hasLocationPermission.value &&
            isSystemLocationEnabled.value

        if (shouldCollect) {
            if (previewJob?.isActive == true) return
            previewJob = viewModelScope.launch {
                gpsLocationSource.previewLocationUpdates().collect { fix ->
                    controller.updatePreviewFix(fix)
                    previewFixCount.value += 1
                }
            }
        } else {
            previewJob?.cancel()
            previewJob = null
        }
    }

    fun selectMode(mode: WalkMode) {
        controller.updateModeWhileIdle(mode)
        viewModelScope.launch {
            preferences.setLastWalkMode(mode)
        }
    }

    fun styleForTheme(isDark: Boolean): Pair<String, String> =
        offlineMapConfigProvider.buildStyleJson(uiState.value.pmtilesFilePath, isDark) to
            offlineMapConfigProvider.loadFallbackStyleJson(isDark)

    fun selectTrackingSource(source: TrackingSource) {
        controller.updateTrackingSourceWhileIdle(source)
        syncPreviewCollector()
    }

    fun setChallenge(challenge: WalkChallenge?) {
        controller.setChallengeWhileIdle(challenge)
    }

    fun clearActiveRoute() {
        controller.updatePlannedRoute(null)
    }

    fun toggleTts() {
        val next = !uiState.value.telemetry.ttsEnabled
        controller.updateTtsEnabled(next)
        viewModelScope.launch { preferences.setTtsEnabled(next) }
        if (uiState.value.telemetry.sessionId != null) {
            context.startService(WalkTrackingService.ttsIntent(context, next))
        }
    }

    fun startTracking() {
        previewJob?.cancel()
        previewJob = null
        val telemetry = uiState.value.telemetry
        val intent = WalkTrackingService.startIntent(
            context = context,
            mode = telemetry.mode,
            source = telemetry.trackingSource,
            challenge = telemetry.activeChallenge
        )
        ContextCompat.startForegroundService(context, intent)
    }

    override fun onCleared() {
        previewJob?.cancel()
        super.onCleared()
    }

    fun pauseTracking() {
        context.startService(
            WalkTrackingService.simpleActionIntent(context, WalkTrackingService.ACTION_PAUSE)
        )
    }

    fun resumeTracking() {
        context.startService(
            WalkTrackingService.simpleActionIntent(context, WalkTrackingService.ACTION_RESUME)
        )
    }

    fun stopTracking() {
        context.startService(
            WalkTrackingService.simpleActionIntent(context, WalkTrackingService.ACTION_STOP)
        )
    }

    fun submitPostSessionFeedback(perceivedEffort: Int, audioRating: Int?, notes: String) {
        val sessionId = uiState.value.pendingFeedbackSessionId ?: return
        viewModelScope.launch(Dispatchers.IO) {
            walkRepository.finalizeSessionFeedback(
                sessionId = sessionId,
                perceivedEffort = perceivedEffort,
                audioRating = audioRating,
                notes = notes
            )
            postSessionMlCoordinator.onSessionCompleted(
                sessionId = sessionId,
                perceivedEffort = perceivedEffort,
                audioRating = audioRating
            )
            pacePlanState.value = fatigueAnalyzer.analyze(walkRepository.getRecentSplits(limit = 80))
            controller.clearPendingFeedback()
        }
    }

    fun dismissFeedback() {
        controller.clearPendingFeedback()
    }
}
