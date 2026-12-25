package com.caminata.ui.explore

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.caminata.domain.model.PoiType
import com.caminata.domain.model.ThemeMode
import com.caminata.domain.telemetry.TelemetryFormatter
import com.caminata.ui.session.MapLibreTrackView

@Composable
fun ExploreScreen(
    onOpenAr: () -> Unit = {},
    onFollowRoute: () -> Unit = {},
    viewModel: ExploreViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val systemDark = isSystemInDarkTheme()
    val isDark = when (state.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val (mapStyle, mapFallback) = viewModel.styleForTheme(isDark)

    val poiPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.importPoisGeoJson(it) }
    }

    val demPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.importDemHgt(it, it.lastPathSegment?.substringAfterLast('/') ?: "tile.hgt") }
    }

    val gpxPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.importGpx(it) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Offline map preview with planned route overlay
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp)
        ) {
            MapLibreTrackView(
                styleJson = mapStyle,
                fallbackStyleJson = mapFallback,
                pathCoordinates = state.plannedRoute?.coordinates.orEmpty(),
                currentLatLon = state.plannedRoute?.coordinates?.firstOrNull() ?: state.origin,
                followUser = true,
                modifier = Modifier.fillMaxSize()
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
            ) {
                Text(
                    text = "DEM .hgt: ${state.installedDemTiles} · POIs: ${state.nearbyPois.size}",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f),
                onClick = onOpenAr,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ViewInAr,
                        contentDescription = "Abrir Vista AR",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Vista AR",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Explorar rutas offline", style = MaterialTheme.typography.headlineMedium)

            // Nearby interesting routes check
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = state.nearbyCheckEnabled,
                            onCheckedChange = { viewModel.toggleNearbyCheck(it) }
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Rutas cercanas interesantes (parques, senderos, miradores)", style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.refreshFromOverpass() },
                            enabled = !state.isRefreshingOverpass,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (state.isRefreshingOverpass) "Buscando..." else "Overpass API", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { poiPicker.launch(arrayOf("*/*")) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Importar POIs")
                        }
                    }
                    if (state.nearbyCheckEnabled && state.nearbyPois.isNotEmpty()) {
                        Text(
                            text = "Toca un lugar para trazar una circular por calles:",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val prioritizedPois = state.nearbyPois.sortedWith(
                                compareBy(
                                    {
                                        when (it.poiType) {
                                            PoiType.HIKING_ROUTE, PoiType.VIEWPOINT -> 0
                                            PoiType.PARK, PoiType.GREENWAY -> 1
                                            PoiType.WATER -> if (it.name.equals("Fuente", ignoreCase = true)) 3 else 2
                                        }
                                    },
                                    { it.name.equals("Fuente", ignoreCase = true) }
                                )
                            )
                            prioritizedPois.take(8).forEach { poi ->
                                AssistChip(
                                    onClick = { viewModel.generateCircularRoute(preferredPoi = poi) },
                                    label = { Text(poi.name, maxLines = 1) }
                                )
                            }
                        }
                    }
                }
            }

            // Offline circular loop generator
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Ruta circular offline: ${String.format("%.1f", state.targetDistanceKm)} km",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Slider(
                        value = state.targetDistanceKm,
                        onValueChange = { viewModel.setTargetDistanceKm(it) },
                        valueRange = 2f..15f
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.generateCircularRoute() },
                            enabled = !state.isGeneratingRoute,
                            modifier = Modifier.weight(1.3f)
                        ) {
                            Text(if (state.isGeneratingRoute) "Trazando calles..." else "Generar circular")
                        }
                        OutlinedButton(
                            onClick = { gpxPicker.launch(arrayOf("*/*")) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Importar GPX", maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = { demPicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Cargar elevación DEM (.hgt)")
                    }
                }
            }

            // Personalized multi-mode ETA card (Tobler + RLS)
            state.plannedRoute?.etaComparison?.let { eta ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(state.plannedRoute?.name.orEmpty(), style = MaterialTheme.typography.titleMedium)
                        val isStreet = state.plannedRoute?.isStreetRouted == true
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isStreet) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            } else {
                                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f)
                            }
                        ) {
                            Text(
                                text = if (isStreet) "Por calles y senderos OSM" else "Aproximación offline (sin red)",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isStreet) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Text(
                            text = "${TelemetryFormatter.formatDistanceKm(eta.distanceM)} km · Desnivel +${eta.elevationGainM.toInt()} m · Pendiente máx ${eta.maxGradePercent.toInt()}%",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            EtaPill("Entreno", "${eta.workoutEta.durationMinutes} min")
                            EtaPill("Zona 2", "${eta.weightLossEta.durationMinutes} min")
                            EtaPill("Relax", "${eta.relaxEta.durationMinutes} min")
                        }
                        if (eta.relaxSlopeWarning) {
                            Text(
                                text = "Aviso: la ruta supera el 5% de pendiente (menos recomendada para Relax).",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                        Button(
                            onClick = onFollowRoute,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Default.Navigation,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Seguir esta ruta", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            state.statusMessage?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun EtaPill(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}
