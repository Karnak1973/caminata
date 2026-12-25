package com.caminata.ui.ar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.caminata.data.remote.OverpassApiClient
import com.caminata.domain.ar.ArOverlayProjector
import com.caminata.domain.ar.ArProjectionResult
import com.caminata.domain.model.CachedRoutePoi
import com.caminata.domain.model.LatLon
import com.caminata.domain.model.SessionStatus
import com.caminata.domain.repository.GeoRepository
import com.caminata.service.ArOrientation
import com.caminata.service.ArOrientationSource
import com.caminata.service.GpsLocationSource
import com.caminata.service.TrackingSessionController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ArUiState(
    val userLocation: LatLon? = null,
    val accuracyM: Float? = null,
    val locationLabel: String = "Buscando señal...",
    val orientation: ArOrientation = ArOrientation(),
    val projection: ArProjectionResult = ArProjectionResult(emptyList(), null, 0),
    val maxRadiusM: Double = 1500.0,
    val hasActiveRoute: Boolean = false,
    val activeRouteName: String? = null,
    val routeOnlyFilter: Boolean = false,
    val isRefreshingPois: Boolean = false,
    val statusMessage: String? = null
)

@HiltViewModel
class ArViewModel @Inject constructor(
    private val sessionController: TrackingSessionController,
    private val gpsLocationSource: GpsLocationSource,
    private val arOrientationSource: ArOrientationSource,
    private val geoRepository: GeoRepository,
    private val overpassApiClient: OverpassApiClient
) : ViewModel() {

    private val localPois = MutableStateFlow<List<CachedRoutePoi>>(emptyList())
    private val maxRadiusM = MutableStateFlow(1500.0)
    private val routeOnlyFilter = MutableStateFlow(false)
    private val isRefreshing = MutableStateFlow(false)
    private val statusMessage = MutableStateFlow<String?>(null)

    private var previewJob: Job? = null
    private var lastLoadedCenter: LatLon? = null
    private var attemptedAutoOverpass = false

    val uiState: StateFlow<ArUiState> = combine(
        combine(
            sessionController.telemetry,
            sessionController.previewFix,
            sessionController.activePlannedRoute
        ) { t, p, r -> Triple(t, p, r) },
        arOrientationSource.orientationUpdates(),
        combine(localPois, maxRadiusM, routeOnlyFilter) { pois, rad, onlyRoute ->
            Triple(pois, rad, onlyRoute)
        },
        combine(isRefreshing, statusMessage) { loading, msg -> loading to msg }
    ) { (telemetry, previewFix, activeRoute), orientation, (pois, radiusM, onlyRoute), (loading, msg) ->
        val userLoc = telemetry.currentLatLon
            ?: previewFix?.let { LatLon(it.lat, it.lon) }
            ?: gpsLocationSource.getLastKnownAnchor()
        val accuracyM = if (telemetry.status == SessionStatus.TRACKING || telemetry.status == SessionStatus.PAUSED) {
            telemetry.lastAccuracyM
        } else {
            previewFix?.accuracyM
        }
        val locLabel = when {
            userLoc == null -> "Sin ubicación"
            accuracyM != null -> "±${accuracyM.toInt()} m"
            else -> "Última posición"
        }

        val speedMps = telemetry.currentSpeedMps
            .takeIf { it >= 0.6f }
            ?.toDouble()
            ?: 1.45

        val projection = if (userLoc != null) {
            val targets = buildList {
                if (activeRoute != null) {
                    addAll(
                        ArOverlayProjector.extractRouteTargets(
                            userLocation = userLoc,
                            route = activeRoute,
                            activeNavigation = telemetry.navigationProgress
                        )
                    )
                }
                if (!onlyRoute || activeRoute == null) {
                    addAll(pois.map { ArOverlayProjector.fromPoi(it) })
                }
            }
            ArOverlayProjector.project(
                userLocation = userLoc,
                cameraAzimuthDeg = orientation.azimuthDeg,
                cameraPitchDeg = orientation.pitchDeg,
                targets = targets,
                maxRadiusM = radiusM,
                walkingSpeedMps = speedMps
            )
        } else {
            ArProjectionResult(emptyList(), null, 0)
        }

        ArUiState(
            userLocation = userLoc,
            accuracyM = accuracyM,
            locationLabel = locLabel,
            orientation = orientation,
            projection = projection,
            maxRadiusM = radiusM,
            hasActiveRoute = activeRoute != null,
            activeRouteName = activeRoute?.name,
            routeOnlyFilter = onlyRoute,
            isRefreshingPois = loading,
            statusMessage = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ArUiState()
    )

    init {
        viewModelScope.launch {
            combine(
                sessionController.telemetry,
                sessionController.previewFix
            ) { t, p -> t.currentLatLon ?: p?.let { LatLon(it.lat, it.lon) } }
                .collect { loc ->
                    if (loc != null && shouldReloadPois(loc)) {
                        lastLoadedCenter = loc
                        loadLocalPoisAround(loc)
                    }
                }
        }
    }

    fun startLocationPreviewIfIdle() {
        val telemetry = sessionController.telemetry.value
        if (telemetry.status == SessionStatus.TRACKING || telemetry.status == SessionStatus.PAUSED) return
        if (!gpsLocationSource.hasLocationPermission()) return
        if (previewJob?.isActive == true) return
        previewJob = viewModelScope.launch {
            gpsLocationSource.previewLocationUpdates().collect { fix ->
                sessionController.updatePreviewFix(fix)
            }
        }
    }

    fun stopLocationPreview() {
        previewJob?.cancel()
        previewJob = null
    }

    fun cycleRadius() {
        maxRadiusM.value = when (maxRadiusM.value) {
            500.0 -> 1500.0
            1500.0 -> 3000.0
            else -> 500.0
        }
    }

    fun toggleRouteOnly() {
        routeOnlyFilter.value = !routeOnlyFilter.value
    }

    fun refreshNearbyPois() {
        if (isRefreshing.value) return
        val origin = uiState.value.userLocation ?: gpsLocationSource.getLastKnownAnchor() ?: return
        viewModelScope.launch(Dispatchers.IO) {
            isRefreshing.value = true
            statusMessage.value = "Actualizando lugares cercanos..."
            overpassApiClient.fetchNearbyPois(origin.lat, origin.lon, radiusMeters = 3_500)
                .onSuccess { fetched ->
                    geoRepository.upsertCachedPois(fetched)
                    localPois.value = geoRepository.queryNearbyPois(origin.lat, origin.lon, radiusKm = 4.5)
                    statusMessage.value = "${fetched.size} lugares guardados offline."
                }
                .onFailure {
                    statusMessage.value = "Sin red: mostrando lugares en caché local."
                }
            isRefreshing.value = false
        }
    }

    private fun shouldReloadPois(loc: LatLon): Boolean {
        val prev = lastLoadedCenter ?: return true
        val approxM = kotlin.math.hypot(
            (loc.lat - prev.lat) * 111_194.9,
            (loc.lon - prev.lon) * 85_000.0
        )
        return approxM >= 200.0
    }

    private fun loadLocalPoisAround(loc: LatLon) {
        viewModelScope.launch(Dispatchers.IO) {
            val cached = geoRepository.queryNearbyPois(loc.lat, loc.lon, radiusKm = 4.5)
            localPois.value = cached
            if (cached.isEmpty() && !attemptedAutoOverpass) {
                attemptedAutoOverpass = true
                refreshNearbyPois()
            }
        }
    }

    override fun onCleared() {
        stopLocationPreview()
        super.onCleared()
    }
}
