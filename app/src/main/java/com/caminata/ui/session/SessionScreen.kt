package com.caminata.ui.session

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ShareLocation
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TrackChanges
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.TurnSharpLeft
import androidx.compose.material.icons.filled.TurnSharpRight
import androidx.compose.material.icons.filled.TurnSlightLeft
import androidx.compose.material.icons.filled.TurnSlightRight
import androidx.compose.material.icons.filled.UTurnLeft
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.caminata.domain.model.ChallengeProgress
import com.caminata.domain.model.ChallengeStatus
import com.caminata.domain.model.LatLon
import com.caminata.domain.model.SessionStatus
import com.caminata.domain.model.ThemeMode
import com.caminata.domain.model.TrackingSource
import com.caminata.domain.model.WalkChallenge
import com.caminata.domain.model.WalkMode
import com.caminata.domain.routing.NavigationProgress
import com.caminata.domain.routing.TurnDirection
import com.caminata.domain.safety.SafetyShareFormatter
import com.caminata.domain.telemetry.TelemetryFormatter
import com.caminata.ui.common.RelativePdrCanvas
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionScreen(
    onOpenAr: () -> Unit = {},
    viewModel: SessionViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val telemetry = state.telemetry
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val systemDark = isSystemInDarkTheme()
    val isDark = when (state.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val (mapStyle, mapFallback) = remember(state.pmtilesFilePath, isDark) {
        viewModel.styleForTheme(isDark)
    }

    var followUser by remember { mutableStateOf(true) }
    var showPdrRadar by remember { mutableStateOf(false) }
    var showSafetySheet by remember { mutableStateOf(false) }
    var recenterTrigger by remember { mutableIntStateOf(0) }
    var showGpsDetails by remember { mutableStateOf(false) }
    var pendingStartAfterPermission by remember { mutableStateOf(false) }
    var permissionMessage by remember { mutableStateOf<String?>(null) }
    var showLocationSettingsAction by remember { mutableStateOf(false) }
    var challengeDistText by remember {
        mutableStateOf(telemetry.activeChallenge?.targetDistanceKm?.toString() ?: "5")
    }
    var challengeMinText by remember {
        mutableStateOf(telemetry.activeChallenge?.targetDurationMin?.toString() ?: "45")
    }

    val requiredPermissions = remember {
        buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(Manifest.permission.ACTIVITY_RECOGNITION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        viewModel.refreshLocationStatus()
        if (granted) {
            permissionMessage = null
            showLocationSettingsAction = false
            if (pendingStartAfterPermission) {
                pendingStartAfterPermission = false
                viewModel.startTracking()
            }
        } else {
            pendingStartAfterPermission = false
            permissionMessage = "Se necesita permiso de ubicación para registrar tu ruta con GPS."
            showLocationSettingsAction = false
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    viewModel.refreshLocationStatus()
                    viewModel.setPreviewActive(true)
                }
                Lifecycle.Event.ON_PAUSE -> {
                    viewModel.setPreviewActive(false)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        viewModel.refreshLocationStatus()
        viewModel.setPreviewActive(true)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.setPreviewActive(false)
        }
    }

    fun openLocationSettings() {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
    }

    fun hasAnyLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun requestStart() {
        if (telemetry.trackingSource == TrackingSource.PDR) {
            permissionMessage = null
            showLocationSettingsAction = false
            viewModel.startTracking()
            return
        }
        viewModel.refreshLocationStatus()
        if (!hasAnyLocationPermission()) {
            pendingStartAfterPermission = true
            permissionLauncher.launch(requiredPermissions)
            return
        }
        if (!state.isSystemLocationEnabled) {
            permissionMessage = "La ubicación del dispositivo está desactivada. Actívala para obtener señal GPS."
            showLocationSettingsAction = true
            return
        }
        permissionMessage = null
        showLocationSettingsAction = false
        viewModel.startTracking()
    }

    val displayLatLon = telemetry.currentLatLon ?: state.previewFix?.let { LatLon(it.lat, it.lon) }
    val displayAccuracyM = if (telemetry.status == SessionStatus.TRACKING || telemetry.status == SessionStatus.PAUSED) {
        telemetry.lastAccuracyM ?: state.previewFix?.accuracyM
    } else {
        state.previewFix?.accuracyM ?: telemetry.lastAccuracyM
    }
    val displayProvider = if (telemetry.status == SessionStatus.TRACKING || telemetry.status == SessionStatus.PAUSED) {
        telemetry.locationProviderName
    } else {
        when (state.previewFix?.provider) {
            "fused" -> "GPS OK"
            "gnss_fallback" -> "GNSS"
            "network_fallback" -> "Red/GPS"
            else -> "GPS"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // MapLibre area (GPS and anchored/network PDR) or Relative 2D radar canvas when toggled
        val showMapInCurrentMode = telemetry.trackingSource == TrackingSource.GPS ||
            (!showPdrRadar && (displayLatLon != null || telemetry.status == SessionStatus.IDLE || telemetry.status == SessionStatus.FINISHED))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (!showMapInCurrentMode) {
                RelativePdrCanvas(
                    points = telemetry.relativePath,
                    headingDeg = telemetry.currentHeadingDeg ?: 0f,
                    magneticInterference = telemetry.magneticInterference,
                    calibratedStrideM = telemetry.calibratedStrideM,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                MapLibreTrackView(
                    styleJson = if (state.preferencesLoaded) mapStyle else "",
                    fallbackStyleJson = mapFallback,
                    pathCoordinates = telemetry.pathCoordinates,
                    guideCoordinates = state.activePlannedRoute?.coordinates.orEmpty(),
                    currentLatLon = displayLatLon,
                    followUser = followUser,
                    recenterTrigger = recenterTrigger,
                    onUserPan = { followUser = false },
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Status badges overlay
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val (dotColor, statusText) = if (telemetry.trackingSource == TrackingSource.PDR) {
                        val badgeLabel = when {
                            telemetry.status == SessionStatus.TRACKING || telemetry.status == SessionStatus.PAUSED ->
                                "Sin GPS · ${telemetry.locationProviderName}"
                            displayLatLon != null -> "Sin GPS · PDR + Red"
                            else -> "Sin GPS · PDR (IMU)"
                        }
                        val color = if (displayLatLon != null) Color(0xFF2E7D32) else Color(0xFFEF6C00)
                        color to badgeLabel
                    } else if (!state.hasLocationPermission) {
                        Color(0xFFD32F2F) to "Activar permiso GPS"
                    } else if (!state.isSystemLocationEnabled) {
                        Color(0xFFD32F2F) to "GPS apagado · Activar"
                    } else if (displayAccuracyM != null && displayLatLon != null) {
                        Color(0xFF2E7D32) to "$displayProvider · ±${displayAccuracyM.toInt()} m"
                    } else {
                        Color(0xFFEF6C00) to "Buscando señal GPS..."
                    }

                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        tonalElevation = 2.dp,
                        modifier = Modifier.clickable(enabled = telemetry.trackingSource == TrackingSource.GPS || displayLatLon != null) {
                            when {
                                telemetry.trackingSource == TrackingSource.GPS && !state.hasLocationPermission -> {
                                    pendingStartAfterPermission = false
                                    permissionLauncher.launch(requiredPermissions)
                                }
                                telemetry.trackingSource == TrackingSource.GPS && !state.isSystemLocationEnabled -> openLocationSettings()
                                else -> showGpsDetails = !showGpsDetails
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .background(dotColor, CircleShape)
                            )
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    if (showGpsDetails && displayLatLon != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                            tonalElevation = 2.dp
                        ) {
                            val coordsText = String.format(
                                Locale.US,
                                "%.5f, %.5f",
                                displayLatLon.lat,
                                displayLatLon.lon
                            )
                            val fixInfo = if (telemetry.trackingSource == TrackingSource.PDR) {
                                " · pasos ${telemetry.stepCount}"
                            } else if (telemetry.status == SessionStatus.IDLE || telemetry.status == SessionStatus.FINISHED) {
                                " · ${state.previewFixCount} fixes"
                            } else {
                                " · ${telemetry.pathCoordinates.size} pts"
                            }
                            Text(
                                text = "$coordsText$fixInfo",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilledTonalIconButton(
                        onClick = onOpenAr,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ViewInAr,
                            contentDescription = "Vista AR"
                        )
                    }
                    if (telemetry.trackingSource == TrackingSource.PDR) {
                        FilledTonalIconButton(
                            onClick = { showPdrRadar = !showPdrRadar },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = if (showPdrRadar) Icons.Default.Map else Icons.Default.TrackChanges,
                                contentDescription = if (showPdrRadar) "Ver mapa" else "Ver radar 2D"
                            )
                        }
                    }
                    FilledTonalIconButton(
                        onClick = { viewModel.toggleTts() },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = if (telemetry.ttsEnabled) {
                                Icons.AutoMirrored.Filled.VolumeUp
                            } else {
                                Icons.AutoMirrored.Filled.VolumeOff
                            },
                            contentDescription = "Avisos de voz TTS"
                        )
                    }
                    if (showMapInCurrentMode) {
                        FilledTonalIconButton(
                            onClick = {
                                if (!state.hasLocationPermission) {
                                    pendingStartAfterPermission = false
                                    permissionLauncher.launch(requiredPermissions)
                                } else {
                                    followUser = true
                                    recenterTrigger += 1
                                }
                            },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.MyLocation,
                                contentDescription = "Centrar mapa",
                                tint = if (followUser) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }

            if (telemetry.isAutoPaused) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 60.dp),
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFFEF6C00).copy(alpha = 0.94f)
                ) {
                    Text(
                        text = "Auto-pausa · Semáforo",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            }

            if (showMapInCurrentMode && !state.hasPmTilesMap) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(12.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)
                ) {
                    Text(
                        text = "Mapa online (caché) · .pmtiles opcional en Perfil",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            if (displayLatLon != null) {
                FilledTonalIconButton(
                    onClick = { showSafetySheet = true },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(12.dp)
                        .size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ShareLocation,
                        contentDescription = "Check-in o emergencia"
                    )
                }
            }
        }

        // Bottom metrics and controls sheet
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            tonalElevation = 4.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Mode & tracking source selector (locked while session is active)
                if (telemetry.status == SessionStatus.IDLE || telemetry.status == SessionStatus.FINISHED) {
                    state.activePlannedRoute?.let { route ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Navigation,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column {
                                        Text(
                                            text = "Ruta guiada: ${route.name}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                        Text(
                                            text = "${TelemetryFormatter.formatDistanceKm(route.distanceM)} km · Avisos giro a giro en español (es-ES)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { viewModel.clearActiveRoute() },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Quitar ruta guiada",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        WalkMode.entries.forEach { mode ->
                            FilterChip(
                                selected = telemetry.mode == mode,
                                onClick = { viewModel.selectMode(mode) },
                                label = { Text(mode.displayName) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = telemetry.trackingSource == TrackingSource.GPS,
                            onClick = { viewModel.selectTrackingSource(TrackingSource.GPS) },
                            label = { Text("GPS (Exterior)", maxLines = 1) },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = telemetry.trackingSource == TrackingSource.PDR,
                            onClick = { viewModel.selectTrackingSource(TrackingSource.PDR) },
                            label = { Text("Sin GPS (PDR)", maxLines = 1) },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = telemetry.activeChallenge != null,
                            onClick = {
                                if (telemetry.activeChallenge == null) {
                                    val km = challengeDistText.toFloatOrNull()?.coerceIn(0.2f, 100f) ?: 5f
                                    val min = challengeMinText.toIntOrNull()?.coerceIn(2, 600) ?: 45
                                    viewModel.setChallenge(WalkChallenge(km, min))
                                } else {
                                    viewModel.setChallenge(null)
                                }
                            },
                            label = {
                                Icon(Icons.Default.Flag, contentDescription = "Fijar reto", modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Reto", maxLines = 1)
                            }
                        )
                    }
                    if (telemetry.activeChallenge != null) {
                        ChallengeConfigPanel(
                            distanceText = challengeDistText,
                            durationText = challengeMinText,
                            challenge = telemetry.activeChallenge,
                            onDistanceChange = { raw ->
                                challengeDistText = raw
                                val km = raw.toFloatOrNull()
                                val min = challengeMinText.toIntOrNull()
                                if (km != null && km >= 0.2f && min != null && min >= 2) {
                                    viewModel.setChallenge(WalkChallenge(km, min))
                                }
                            },
                            onDurationChange = { raw ->
                                challengeMinText = raw
                                val km = challengeDistText.toFloatOrNull()
                                val min = raw.toIntOrNull()
                                if (km != null && km >= 0.2f && min != null && min >= 2) {
                                    viewModel.setChallenge(WalkChallenge(km, min))
                                }
                            },
                            onPreset = { km, min ->
                                challengeDistText = if (km % 1f == 0f) km.toInt().toString() else km.toString()
                                challengeMinText = min.toString()
                                viewModel.setChallenge(WalkChallenge(km, min))
                            }
                        )
                    }
                } else {
                    telemetry.navigationProgress?.let { nav ->
                        TurnByTurnBanner(progress = nav)
                    }
                    Text(
                        text = "${telemetry.mode.displayName} · Objetivo ${telemetry.mode.targetCadenceMinSpm}-${telemetry.mode.targetCadenceMaxSpm} spm",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    telemetry.challengeProgress?.let { progress ->
                        ActiveChallengeCard(progress = progress)
                    }
                }

                permissionMessage?.let { msg ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            if (showLocationSettingsAction) {
                                TextButton(onClick = { openLocationSettings() }) {
                                    Text("Abrir ajustes de ubicación")
                                }
                            }
                        }
                    }
                }

                // Primary metrics row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    MetricBlock(
                        label = "TIEMPO",
                        value = TelemetryFormatter.formatDuration(telemetry.movingDurationSec),
                        large = true,
                        modifier = Modifier.weight(1.2f)
                    )
                    MetricBlock(
                        label = "DISTANCIA (KM)",
                        value = TelemetryFormatter.formatDistanceKm(telemetry.totalDistanceM),
                        large = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                // Secondary metrics row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    MetricBlock(
                        label = "RITMO /KM",
                        value = TelemetryFormatter.formatPace(telemetry.currentPaceSecPerKm),
                        large = false,
                        modifier = Modifier.weight(1f)
                    )
                    MetricBlock(
                        label = "CADENCIA",
                        value = if (telemetry.currentCadenceSpm > 0) "${telemetry.currentCadenceSpm} spm" else "--",
                        large = false,
                        modifier = Modifier.weight(1f)
                    )
                    MetricBlock(
                        label = "DESNIVEL +",
                        value = "${telemetry.elevationGainM.toInt()} m",
                        large = false,
                        modifier = Modifier.weight(1f)
                    )
                    MetricBlock(
                        label = if (telemetry.currentHeartRateBpm != null) "PULSO" else "REBOTES",
                        value = telemetry.currentHeartRateBpm?.let { "$it bpm" } ?: "${telemetry.rejectedOutliersCount}",
                        large = false,
                        modifier = Modifier.weight(0.85f)
                    )
                }

                if (telemetry.status == SessionStatus.IDLE && telemetry.mode == WalkMode.PACE_PROGRESSION) {
                    state.pacePlan?.takeIf { it.fatigueDropKm != null }?.let { plan ->
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "ML: ${plan.strategyTitle}",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                state.lastCueMessage?.takeIf { telemetry.status == SessionStatus.TRACKING }?.let { cue ->
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = cue,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                // Controls row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when (telemetry.status) {
                        SessionStatus.IDLE, SessionStatus.FINISHED -> {
                            Button(
                                onClick = { requestStart() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Iniciar caminata", fontWeight = FontWeight.SemiBold)
                            }
                        }
                        SessionStatus.TRACKING -> {
                            OutlinedButton(
                                onClick = { viewModel.pauseTracking() },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Icon(Icons.Default.Pause, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Pausar")
                            }
                            Button(
                                onClick = { viewModel.stopTracking() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.tertiary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Finalizar")
                            }
                        }
                        SessionStatus.PAUSED -> {
                            Button(
                                onClick = { viewModel.resumeTracking() },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Reanudar")
                            }
                            OutlinedButton(
                                onClick = { viewModel.stopTracking() },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Finalizar")
                            }
                        }
                    }
                }
            }
        }
    }

    if (state.pendingFeedbackSessionId != null) {
        PostSessionFeedbackSheet(
            onSave = { effort, audioRating, notes ->
                viewModel.submitPostSessionFeedback(effort, audioRating, notes)
            },
            onDismiss = { viewModel.dismissFeedback() }
        )
    }

    if (showSafetySheet && displayLatLon != null) {
        SafetyCheckInSheet(
            latLon = displayLatLon,
            accuracyM = displayAccuracyM,
            altitudeM = telemetry.currentAltitudeM,
            activeDistanceM = telemetry.totalDistanceM.takeIf { telemetry.status == SessionStatus.TRACKING || telemetry.status == SessionStatus.PAUSED },
            activeDurationSec = telemetry.movingDurationSec.takeIf { telemetry.status == SessionStatus.TRACKING || telemetry.status == SessionStatus.PAUSED },
            onShareApps = { msg ->
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, msg)
                }
                runCatching {
                    context.startActivity(Intent.createChooser(intent, "Compartir ubicación"))
                }
            },
            onShareSms = { msg ->
                val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).apply {
                    putExtra("sms_body", msg)
                }
                runCatching { context.startActivity(intent) }
            },
            onDismiss = { showSafetySheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SafetyCheckInSheet(
    latLon: LatLon,
    accuracyM: Float?,
    altitudeM: Float?,
    activeDistanceM: Float?,
    activeDurationSec: Int?,
    onShareApps: (String) -> Unit,
    onShareSms: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var isEmergency by remember { mutableStateOf(false) }
    val message = remember(latLon, accuracyM, altitudeM, isEmergency, activeDistanceM, activeDurationSec) {
        SafetyShareFormatter.buildMessage(
            latLon = latLon,
            accuracyM = accuracyM,
            altitudeM = altitudeM,
            isEmergency = isEmergency,
            activeDistanceM = activeDistanceM,
            activeDurationSec = activeDurationSec
        )
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Seguridad y ubicación rápida",
                style = MaterialTheme.typography.headlineSmall
            )
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = String.format(Locale.US, "Coordenadas: %.5f, %.5f", latLon.lat, latLon.lon),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    val extra = buildString {
                        accuracyM?.let { append("Precisión: ±${it.toInt()} m") }
                        altitudeM?.let {
                            if (isNotEmpty()) append(" · ")
                            append("Altitud: ${it.toInt()} m")
                        }
                    }
                    if (extra.isNotEmpty()) {
                        Text(text = extra, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = if (isEmergency) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text("Marcar como emergencia (SOS)", style = MaterialTheme.typography.bodyMedium)
                }
                Switch(checked = isEmergency, onCheckedChange = { isEmergency = it })
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { onShareApps(message) },
                    colors = if (isEmergency) {
                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                    modifier = Modifier.weight(1.2f)
                ) {
                    Icon(Icons.Default.ShareLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("WhatsApp / Apps", maxLines = 1)
                }
                OutlinedButton(
                    onClick = { onShareSms(message) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Sms, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("SMS", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun ChallengeConfigPanel(
    distanceText: String,
    durationText: String,
    challenge: WalkChallenge,
    onDistanceChange: (String) -> Unit,
    onDurationChange: (String) -> Unit,
    onPreset: (Float, Int) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(3f to 30, 5f to 45, 8f to 75).forEach { (km, min) ->
                    FilterChip(
                        selected = challenge.targetDistanceKm == km && challenge.targetDurationMin == min,
                        onClick = { onPreset(km, min) },
                        label = { Text("${km.toInt()} km · ${min}m", maxLines = 1) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = distanceText,
                    onValueChange = onDistanceChange,
                    label = { Text("Km") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = durationText,
                    onValueChange = onDurationChange,
                    label = { Text("Min") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "Meta\n${TelemetryFormatter.formatPace(challenge.targetPaceSecPerKm)} /km",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = "Con reto activo, los avisos de voz priorizan el ritmo del reto.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
            )
        }
    }
}

@Composable
private fun TurnByTurnBanner(progress: NavigationProgress) {
    val bgColor = when {
        progress.isOffRoute -> MaterialTheme.colorScheme.errorContainer
        progress.arrived -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    }
    val fgColor = when {
        progress.isOffRoute -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val icon = when {
        progress.isOffRoute -> Icons.Default.Warning
        progress.arrived -> Icons.Default.Flag
        progress.nextTurn?.direction == TurnDirection.LEFT -> Icons.Default.TurnLeft
        progress.nextTurn?.direction == TurnDirection.SLIGHT_LEFT -> Icons.Default.TurnSlightLeft
        progress.nextTurn?.direction == TurnDirection.SHARP_LEFT -> Icons.Default.TurnSharpLeft
        progress.nextTurn?.direction == TurnDirection.RIGHT -> Icons.Default.TurnRight
        progress.nextTurn?.direction == TurnDirection.SLIGHT_RIGHT -> Icons.Default.TurnSlightRight
        progress.nextTurn?.direction == TurnDirection.SHARP_RIGHT -> Icons.Default.TurnSharpRight
        progress.nextTurn?.direction == TurnDirection.U_TURN -> Icons.Default.UTurnLeft
        else -> Icons.Default.Navigation
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (progress.isOffRoute) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = progress.instructionText,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = fgColor,
                    maxLines = 1
                )
                val remText = if (progress.arrived) {
                    progress.routeName
                } else {
                    "Faltan ${TelemetryFormatter.formatDistanceKm(progress.remainingRouteDistanceM)} km · ${progress.routeName}"
                }
                Text(
                    text = remText,
                    style = MaterialTheme.typography.labelSmall,
                    color = fgColor.copy(alpha = 0.78f),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ActiveChallengeCard(progress: ChallengeProgress) {
    val accent = when (progress.status) {
        ChallengeStatus.ON_TRACK, ChallengeStatus.COMPLETED -> MaterialTheme.colorScheme.primary
        ChallengeStatus.SLIGHTLY_BEHIND -> MaterialTheme.colorScheme.secondary
        ChallengeStatus.BEHIND, ChallengeStatus.UNREALISTIC, ChallengeStatus.TIME_EXPIRED -> MaterialTheme.colorScheme.tertiary
    }
    Surface(
        color = accent.copy(alpha = 0.14f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Reto ${progress.challenge.targetDistanceKm} km · ${progress.challenge.targetDurationMin} min",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = progress.status.label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
            }
            LinearProgressIndicator(
                progress = { progress.completionFraction },
                modifier = Modifier.fillMaxWidth(),
                color = accent
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val proj = progress.projectedFinishSec?.let { TelemetryFormatter.formatDuration(it) } ?: "--:--"
                val reqKmh = progress.requiredPaceSecPerKm
                    ?.takeIf { it > 0f }
                    ?.let { String.format(Locale("es", "ES"), "%.1f km/h", (3600f / it).coerceIn(0.5f, 25f)) }
                    ?: "--"
                Text("Proyección: $proj", style = MaterialTheme.typography.labelMedium)
                Text("Necesitas: $reqKmh", style = MaterialTheme.typography.labelMedium)
            }
            Text(
                text = progress.actionAdvice,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun MetricBlock(
    label: String,
    value: String,
    large: Boolean,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
        )
        Text(
            text = value,
            style = if (large) {
                MaterialTheme.typography.displaySmall
            } else {
                MaterialTheme.typography.titleMedium
            },
            maxLines = 1
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PostSessionFeedbackSheet(
    onSave: (Int, Int?, String) -> Unit,
    onDismiss: () -> Unit
) {
    var effort by remember { mutableIntStateOf(3) }
    var audioRating by remember { mutableIntStateOf(0) }
    var notes by remember { mutableStateOf("") }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Caminata guardada",
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                text = "¿Qué esfuerzo percibido sentiste? (1 muy suave · 5 máximo)",
                style = MaterialTheme.typography.bodyMedium
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                (1..5).forEach { value ->
                    val selected = effort == value
                    Surface(
                        shape = CircleShape,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        tonalElevation = 2.dp,
                        onClick = { effort = value },
                        modifier = Modifier.size(46.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "$value",
                                style = MaterialTheme.typography.titleMedium,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                    }
                }
            }
            Text(
                text = "Audio / música durante la sesión (opcional, mejora LinUCB)",
                style = MaterialTheme.typography.bodyMedium
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                (1..5).forEach { value ->
                    val selected = audioRating == value
                    Surface(
                        shape = CircleShape,
                        color = if (selected) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        tonalElevation = 2.dp,
                        onClick = { audioRating = if (selected) 0 else value },
                        modifier = Modifier.size(42.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "$value",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onSecondary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                    }
                }
            }
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Notas opcionales") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = false,
                maxLines = 2
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Omitir")
                }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { onSave(effort, audioRating.takeIf { it in 1..5 }, notes) }) {
                    Text("Guardar")
                }
            }
        }
    }
}
