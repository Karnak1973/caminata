package com.caminata.ui.explore

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.caminata.data.local.preferences.CaminataPreferences
import com.caminata.data.map.DemAndPoiStorage
import com.caminata.data.map.OfflineMapConfigProvider
import com.caminata.data.remote.OverpassApiClient
import com.caminata.data.remote.PedestrianStreetRouter
import com.caminata.domain.gpx.GpxCodec
import com.caminata.domain.ml.IncrementalRlsModel
import com.caminata.domain.model.CachedRoutePoi
import com.caminata.domain.model.LatLon
import com.caminata.domain.model.PlannedRoute
import com.caminata.domain.model.ThemeMode
import com.caminata.domain.repository.GeoRepository
import com.caminata.domain.repository.MlStateRepository
import com.caminata.domain.repository.WalkRepository
import com.caminata.domain.routing.LocalWalkGraphRouter
import com.caminata.service.TrackingSessionController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ExploreUiState(
    val pmtilesFilePath: String? = null,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val mapStyleJson: String = "",
    val fallbackStyleJson: String = "",
    val origin: LatLon = LatLon(40.4168, -3.7038),
    val nearbyCheckEnabled: Boolean = false,
    val targetDistanceKm: Float = 5f,
    val nearbyPois: List<CachedRoutePoi> = emptyList(),
    val plannedRoute: PlannedRoute? = null,
    val installedDemTiles: Int = 0,
    val isRefreshingOverpass: Boolean = false,
    val isGeneratingRoute: Boolean = false,
    val statusMessage: String? = null
)

@HiltViewModel
class ExploreViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val geoRepository: GeoRepository,
    private val mlStateRepository: MlStateRepository,
    private val walkRepository: WalkRepository,
    private val preferences: CaminataPreferences,
    private val offlineMapConfigProvider: OfflineMapConfigProvider,
    private val overpassApiClient: OverpassApiClient,
    private val pedestrianStreetRouter: PedestrianStreetRouter,
    private val demAndPoiStorage: DemAndPoiStorage,
    private val sessionController: TrackingSessionController
) : ViewModel() {

    private val router = LocalWalkGraphRouter()
    private val fallbackJson = offlineMapConfigProvider.loadFallbackStyleJson()

    private val nearbyCheckEnabled = MutableStateFlow(false)
    private val targetDistanceKm = MutableStateFlow(5f)
    private val nearbyPois = MutableStateFlow<List<CachedRoutePoi>>(emptyList())
    private val plannedRoute = MutableStateFlow<PlannedRoute?>(null)
    private val isRefreshing = MutableStateFlow(false)
    private val isGenerating = MutableStateFlow(false)
    private val statusMessage = MutableStateFlow<String?>(null)
    private val demCount = MutableStateFlow(demAndPoiStorage.installedDemCount())

    val uiState: StateFlow<ExploreUiState> = combine(
        preferences.preferencesFlow,
        sessionController.telemetry,
        sessionController.previewFix,
        combine(nearbyCheckEnabled, targetDistanceKm, nearbyPois) { chk, dist, pois -> Triple(chk, dist, pois) },
        combine(plannedRoute, isRefreshing, isGenerating, statusMessage, demCount) { route, loading, generating, msg, dem ->
            listOf(route, loading, generating, msg, dem)
        }
    ) { prefs, telemetry, previewFix, (chk, dist, pois), extras ->
        val origin = telemetry.currentLatLon
            ?: previewFix?.let { LatLon(it.lat, it.lon) }
            ?: LatLon(40.4168, -3.7038)
        @Suppress("UNCHECKED_CAST")
        ExploreUiState(
            pmtilesFilePath = prefs.pmtilesFilePath,
            themeMode = prefs.themeMode,
            mapStyleJson = offlineMapConfigProvider.buildStyleJson(prefs.pmtilesFilePath, darkTheme = prefs.themeMode == ThemeMode.DARK),
            fallbackStyleJson = offlineMapConfigProvider.loadFallbackStyleJson(darkTheme = prefs.themeMode == ThemeMode.DARK),
            origin = origin,
            nearbyCheckEnabled = chk,
            targetDistanceKm = dist,
            nearbyPois = pois,
            plannedRoute = extras[0] as PlannedRoute?,
            isRefreshingOverpass = extras[1] as Boolean,
            isGeneratingRoute = extras[2] as Boolean,
            statusMessage = extras[3] as String?,
            installedDemTiles = extras[4] as Int
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ExploreUiState(mapStyleJson = fallbackJson, fallbackStyleJson = fallbackJson)
    )

    fun styleForTheme(isDark: Boolean): Pair<String, String> =
        offlineMapConfigProvider.buildStyleJson(uiState.value.pmtilesFilePath, isDark) to
            offlineMapConfigProvider.loadFallbackStyleJson(isDark)

    fun toggleNearbyCheck(enabled: Boolean) {
        nearbyCheckEnabled.value = enabled
        if (enabled) {
            loadLocalNearbyPois()
        } else {
            nearbyPois.value = emptyList()
        }
    }

    fun setTargetDistanceKm(km: Float) {
        targetDistanceKm.value = km.coerceIn(2f, 15f)
    }

    fun loadLocalNearbyPois() {
        viewModelScope.launch(Dispatchers.IO) {
            geoRepository.deleteExpiredOverpassCache()
            val origin = uiState.value.origin
            val local = geoRepository.queryNearbyPois(origin.lat, origin.lon, radiusKm = 4.5)
            nearbyPois.value = local
            if (local.isEmpty()) {
                statusMessage.value = "Sin POIs locales. Buscando rutas y parques cercanos en OpenStreetMap..."
                refreshFromOverpass()
            } else {
                statusMessage.value = "${local.size} rutas/lugares cercanos leídos del índice espacial local."
            }
        }
    }

    fun refreshFromOverpass() {
        if (isRefreshing.value) return
        viewModelScope.launch(Dispatchers.IO) {
            isRefreshing.value = true
            statusMessage.value = "Consultando Overpass API (OpenStreetMap)..."
            val origin = uiState.value.origin
            overpassApiClient.fetchNearbyPois(origin.lat, origin.lon, radiusMeters = 4_000)
                .onSuccess { fetched ->
                    geoRepository.upsertCachedPois(fetched)
                    nearbyCheckEnabled.value = true
                    nearbyPois.value = geoRepository.queryNearbyPois(origin.lat, origin.lon, radiusKm = 4.5)
                    statusMessage.value = "Guardados ${fetched.size} puntos en caché local (TTL 30 días)."
                }
                .onFailure { err ->
                    statusMessage.value = "Sin conexión o error Overpass (${err.localizedMessage}). Usando índice local."
                }
            isRefreshing.value = false
        }
    }

    fun generateCircularRoute(preferredPoi: CachedRoutePoi? = null) {
        if (isGenerating.value) return
        viewModelScope.launch(Dispatchers.IO) {
            isGenerating.value = true
            try {
                statusMessage.value = "Trazando ruta peatonal por calles y senderos..."
                val origin = uiState.value.origin
                val targetKm = targetDistanceKm.value.toDouble()
                val targetM = targetKm * 1000.0
                val speedModel = IncrementalRlsModel(
                    modelKey = IncrementalRlsModel.KEY_SPEED,
                    dim = IncrementalRlsModel.BIOMETRIC_DIM
                )
                mlStateRepository.getModelState(IncrementalRlsModel.KEY_SPEED)?.let { speedModel.loadFromState(it) }
                val fatigue7d = walkRepository.computeFatigue7dSnapshot(System.currentTimeMillis()).toDouble()

                val usePois = nearbyCheckEnabled.value || preferredPoi != null
                val pois = if (!usePois) {
                    emptyList()
                } else if (nearbyPois.value.isNotEmpty()) {
                    nearbyPois.value
                } else {
                    geoRepository.queryNearbyPois(origin.lat, origin.lon, radiusKm = targetKm)
                }

                val (initialWaypoints, initialPois) = router.buildLoopWaypoints(
                    origin = origin,
                    targetDistanceKm = targetKm,
                    nearbyPois = pois,
                    radiusScale = 1.0,
                    preferredPoi = preferredPoi
                )

                val firstAttempt = pedestrianStreetRouter.routePedestrianLoop(initialWaypoints)
                if (firstAttempt.isSuccess) {
                    var bestResult = firstAttempt.getOrThrow()
                    var bestPois = initialPois

                    // One-shot distance calibration if street detours made the loop >25% off target
                    if (preferredPoi == null && bestResult.distanceM > 100f) {
                        val ratio = kotlin.math.abs(bestResult.distanceM - targetM) / targetM
                        if (ratio > 0.25) {
                            val scale = (targetM / bestResult.distanceM.toDouble()).coerceIn(0.55, 1.65)
                            val (retryWaypoints, retryPois) = router.buildLoopWaypoints(
                                origin = origin,
                                targetDistanceKm = targetKm,
                                nearbyPois = pois,
                                radiusScale = scale,
                                preferredPoi = null
                            )
                            val secondAttempt = pedestrianStreetRouter.routePedestrianLoop(retryWaypoints)
                            if (secondAttempt.isSuccess) {
                                val candidate = secondAttempt.getOrThrow()
                                if (kotlin.math.abs(candidate.distanceM - targetM) < kotlin.math.abs(bestResult.distanceM - targetM)) {
                                    bestResult = candidate
                                    bestPois = retryPois
                                }
                            }
                        }
                    }

                    val label = when {
                        preferredPoi != null -> "Circular por ${preferredPoi.name}"
                        bestPois.isNotEmpty() -> "Circular por ${bestPois.first().name}"
                        else -> "Ruta circular (${String.format("%.1f", targetKm)} km)"
                    }
                    plannedRoute.value = router.buildPlannedRouteFromCoordinates(
                        name = label,
                        coordinates = bestResult.coordinates,
                        highlightedPois = bestPois,
                        isStreetRouted = true,
                        elevationProvider = demAndPoiStorage.elevationProvider,
                        speedModel = speedModel,
                        fatigue7d = fatigue7d
                    )
                    sessionController.updatePlannedRoute(plannedRoute.value)
                    statusMessage.value = if (bestResult.fromCache) {
                        "Ruta trazada por calles y senderos reales (caché local)."
                    } else {
                        "Ruta trazada por calles y senderos reales (OpenStreetMap)."
                    }
                } else {
                    val fallbackRoute = router.generateCircularLoop(
                        origin = origin,
                        targetDistanceKm = targetKm,
                        nearbyPois = pois,
                        elevationProvider = demAndPoiStorage.elevationProvider,
                        speedModel = speedModel,
                        fatigue7d = fatigue7d,
                        preferredPoi = preferredPoi
                    )
                    plannedRoute.value = fallbackRoute
                    sessionController.updatePlannedRoute(fallbackRoute)
                    statusMessage.value = "Sin conexión: aproximación offline directa (conéctate brevemente para ajustar a calles reales)."
                }
            } finally {
                isGenerating.value = false
            }
        }
    }

    fun importDemHgt(uri: Uri, fileName: String) {
        viewModelScope.launch {
            demAndPoiStorage.importHgtFromUri(uri, fileName)
                .onSuccess {
                    demCount.value = demAndPoiStorage.installedDemCount()
                    statusMessage.value = "Malla DEM ${it.name} importada."
                }
                .onFailure { statusMessage.value = "Error importando DEM: ${it.localizedMessage}" }
        }
    }

    fun importPoisGeoJson(uri: Uri) {
        viewModelScope.launch {
            demAndPoiStorage.importPoisGeoJsonFromUri(uri)
                .onSuccess { count ->
                    statusMessage.value = "Importados $count POIs al índice espacial local."
                    if (nearbyCheckEnabled.value) loadLocalNearbyPois()
                }
                .onFailure { statusMessage.value = "Error importando POIs: ${it.localizedMessage}" }
        }
    }

    fun importGpx(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val input = context.contentResolver.openInputStream(uri)
                    ?: error("No se pudo abrir el archivo GPX.")
                val xmlText = input.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val gpx = GpxCodec.parseGpx(xmlText)
                val speedModel = IncrementalRlsModel(
                    modelKey = IncrementalRlsModel.KEY_SPEED,
                    dim = IncrementalRlsModel.BIOMETRIC_DIM
                )
                mlStateRepository.getModelState(IncrementalRlsModel.KEY_SPEED)?.let { speedModel.loadFromState(it) }
                val fatigue7d = walkRepository.computeFatigue7dSnapshot(System.currentTimeMillis()).toDouble()
                val eleProvider = GpxCodec.buildElevationProvider(gpx.points, demAndPoiStorage.elevationProvider)
                val route = router.buildPlannedRouteFromCoordinates(
                    name = gpx.name,
                    coordinates = gpx.coordinates,
                    highlightedPois = emptyList(),
                    isStreetRouted = true,
                    elevationProvider = eleProvider,
                    speedModel = speedModel,
                    fatigue7d = fatigue7d
                )
                route
            }.onSuccess { route ->
                plannedRoute.value = route
                sessionController.updatePlannedRoute(route)
                statusMessage.value = "GPX importado (${route.coordinates.size} puntos). Visible en Caminar y Vista AR."
            }.onFailure { err ->
                statusMessage.value = "Error importando GPX: ${err.localizedMessage}"
            }
        }
    }
}
