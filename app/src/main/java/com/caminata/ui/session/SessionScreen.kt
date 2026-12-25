package com.caminata.ui.session

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.caminata.domain.model.ChallengeProgress
import com.caminata.domain.model.ChallengeStatus
import com.caminata.domain.model.SessionStatus
import com.caminata.domain.model.ThemeMode
import com.caminata.domain.model.TrackingSource
import com.caminata.domain.model.WalkChallenge
import com.caminata.domain.model.WalkMode
import com.caminata.domain.telemetry.TelemetryFormatter
import com.caminata.ui.common.RelativePdrCanvas

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionScreen(
    viewModel: SessionViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val telemetry = state.telemetry
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val isDark = when (state.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val (mapStyle, mapFallback) = viewModel.styleForTheme(isDark)

    var followUser by remember { mutableStateOf(true) }
    var permissionMessage by remember { mutableStateOf<String?>(null) }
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
        val fineGranted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (fineGranted) {
            permissionMessage = null
            viewModel.startTracking()
        } else {
            permissionMessage = "Se necesita permiso de ubicación para registrar tu ruta con GPS."
        }
    }

    fun requestStart() {
        if (telemetry.trackingSource == TrackingSource.PDR) {
            permissionMessage = null
            viewModel.startTracking()
            return
        }
        val hasLocation = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (hasLocation) {
            permissionMessage = null
            viewModel.startTracking()
        } else {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // MapLibre area (GPS) or Relative 2D metric canvas (PDR without GPS)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (telemetry.trackingSource == TrackingSource.PDR) {
                RelativePdrCanvas(
                    points = telemetry.relativePath,
                    headingDeg = telemetry.currentHeadingDeg ?: 0f,
                    magneticInterference = telemetry.magneticInterference,
                    calibratedStrideM = telemetry.calibratedStrideM,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                MapLibreTrackView(
                    styleJson = mapStyle,
                    fallbackStyleJson = mapFallback,
                    pathCoordinates = telemetry.pathCoordinates,
                    currentLatLon = telemetry.currentLatLon,
                    followUser = followUser,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Status badges overlay (only show GPS badge & recenter/pmtiles hint in GPS mode)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    tonalElevation = 2.dp
                ) {
                    val statusText = if (telemetry.trackingSource == TrackingSource.PDR) {
                        "PDR · IMU 50 Hz"
                    } else {
                        val accText = telemetry.lastAccuracyM?.let { "±${it.toInt()} m" } ?: "Buscando fix"
                        "${telemetry.locationProviderName} · $accText"
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                    if (telemetry.trackingSource == TrackingSource.GPS) {
                        FilledTonalIconButton(
                            onClick = { followUser = !followUser },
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

            if (telemetry.trackingSource == TrackingSource.GPS && !state.hasPmTilesMap) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(12.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                ) {
                    Text(
                        text = "Modo base offline · Importa un .pmtiles en Perfil para ver calles",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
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
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp)
                        )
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
                val req = TelemetryFormatter.formatPace(progress.requiredPaceSecPerKm)
                Text("Proyección: $proj", style = MaterialTheme.typography.labelMedium)
                Text("Necesitas: $req /km", style = MaterialTheme.typography.labelMedium)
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
