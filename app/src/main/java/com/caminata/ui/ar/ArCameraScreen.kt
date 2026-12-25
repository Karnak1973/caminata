package com.caminata.ui.ar

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.caminata.domain.ar.ArOverlayProjector
import com.caminata.domain.ar.ArTargetCategory
import com.caminata.domain.ar.OffscreenHint
import com.caminata.domain.ar.ProjectedArMarker
import kotlin.math.roundToInt

@Composable
fun ArCameraScreen(
    onClose: () -> Unit,
    viewModel: ArViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var cameraUnavailable by remember { mutableStateOf(false) }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasCameraPermission = results[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        viewModel.startLocationPreviewIfIdle()
    }

    LaunchedEffect(Unit) {
        val permsToAsk = buildList {
            if (!hasCameraPermission) add(Manifest.permission.CAMERA)
            val hasLoc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            if (!hasLoc) add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (permsToAsk.isNotEmpty()) {
            permissionsLauncher.launch(permsToAsk.toTypedArray())
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.startLocationPreviewIfIdle()
                Lifecycle.Event.ON_PAUSE -> viewModel.stopLocationPreview()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        viewModel.startLocationPreviewIfIdle()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.stopLocationPreview()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E1410))
    ) {
        if (hasCameraPermission && !cameraUnavailable) {
            CameraPreviewBackground(
                modifier = Modifier.fillMaxSize(),
                onCameraError = { cameraUnavailable = true }
            )
        } else {
            // Clean dark ambient fallback if camera permission denied or hardware unavailable
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF102016), Color(0xFF0B110D), Color(0xFF141B16))
                        )
                    )
            )
        }

        // Subtle scrim for crisp HUD contrast
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.45f),
                        0.22f to Color.Transparent,
                        0.75f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.62f)
                    )
                )
        )

        // Subtle center horizon reticle
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(24.dp)
                .border(1.5.dp, Color.White.copy(alpha = 0.35f), CircleShape)
        )

        // Floating AR distance labels projected from GPS + compass
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val widthPx = constraints.maxWidth.toFloat()
            val heightPx = constraints.maxHeight.toFloat()

            state.projection.visibleMarkers.forEach { marker ->
                val xPx = (marker.screenX * widthPx).roundToInt()
                val yPx = (marker.screenY * heightPx).roundToInt()
                ArDistanceMarker(
                    marker = marker,
                    modifier = Modifier
                        .offset { IntOffset(xPx - 160, yPx - 64) }
                        .scale(marker.scale)
                )
            }
        }

        // Off-screen directional indicator toward nearest / next route point
        state.projection.offscreenHint?.let { hint ->
            OffscreenDirectionPill(
                hint = hint,
                modifier = Modifier
                    .align(if (hint.turnRight) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = 12.dp)
            )
        }

        // Camera permission / hardware status prompt if needed
        if (!hasCameraPermission) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xCC121A14),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Permiso de cámara necesario",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White
                    )
                    Text(
                        text = "Activa la cámara para ver las distancias sobre la calle. Las etiquetas siguen funcionando offline con GPS y brújula.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.85f)
                    )
                    Button(
                        onClick = {
                            permissionsLauncher.launch(
                                arrayOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION)
                            )
                        }
                    ) {
                        Text("Activar cámara")
                    }
                }
            }
        }

        // Top HUD bar: Back, Compass heading, Radius cycle chip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalIconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Cerrar Vista AR"
                )
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xB8141B16)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (state.orientation.lowMagneticAccuracy) {
                            Icons.Default.Warning
                        } else {
                            Icons.Default.Explore
                        },
                        contentDescription = null,
                        tint = if (state.orientation.lowMagneticAccuracy) Color(0xFFFFB74D) else Color(0xFF81C784),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (state.orientation.hasSensor) {
                            ArOverlayProjector.cardinalLabelEs(state.orientation.azimuthDeg)
                        } else {
                            "Brújula no disp."
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xB8141B16),
                modifier = Modifier.clickable { viewModel.cycleRadius() }
            ) {
                val radiusLabel = when (state.maxRadiusM) {
                    500.0 -> "500 m"
                    1500.0 -> "1,5 km"
                    else -> "3 km"
                }
                Text(
                    text = radiusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }

        // Bottom HUD strip: GPS status, target count, optional Route-only chip, Refresh button
        Surface(
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            color = Color(0xD8121914),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = if (state.projection.totalInRangeCount == 0) {
                                "Sin lugares en este radio · Gira o pulsa Buscar"
                            } else {
                                "${state.projection.visibleMarkers.size} visibles · ${state.projection.totalInRangeCount} en radio"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Medium
                        )
                        val subText = buildString {
                            append("GPS: ${state.locationLabel}")
                            if (state.orientation.lowMagneticAccuracy) {
                                append(" · Calibra brújula en 8")
                            } else if (cameraUnavailable) {
                                append(" · Modo brújula (sin cámara)")
                            }
                        }
                        Text(
                            text = subText,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.72f)
                        )
                    }

                    FilledTonalIconButton(
                        onClick = { viewModel.refreshNearbyPois() },
                        enabled = !state.isRefreshingPois
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Buscar lugares cercanos"
                        )
                    }
                }

                if (state.hasActiveRoute || state.statusMessage != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (state.hasActiveRoute) {
                            FilterChip(
                                selected = state.routeOnlyFilter,
                                onClick = { viewModel.toggleRouteOnly() },
                                label = { Text("Solo ruta") },
                                colors = FilterChipDefaults.filterChipColors(
                                    labelColor = Color.White,
                                    selectedLabelColor = Color.Black,
                                    selectedContainerColor = Color(0xFF81C784)
                                )
                            )
                        }
                        state.statusMessage?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFA5D6A7),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraPreviewBackground(
    modifier: Modifier = Modifier,
    onCameraError: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner, previewView) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val executor = ContextCompat.getMainExecutor(context)
        var providerRef: ProcessCameraProvider? = null

        cameraProviderFuture.addListener({
            runCatching {
                val provider = cameraProviderFuture.get()
                providerRef = provider
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                provider.unbindAll()
                val selector = if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                    CameraSelector.DEFAULT_BACK_CAMERA
                } else {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                }
                provider.bindToLifecycle(lifecycleOwner, selector, preview)
            }.onFailure {
                onCameraError()
            }
        }, executor)

        onDispose {
            runCatching { providerRef?.unbindAll() }
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier
    )
}

@Composable
private fun ArDistanceMarker(
    marker: ProjectedArMarker,
    modifier: Modifier = Modifier
) {
    val accent = categoryAccentColor(marker.target.category)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xCC111713),
        modifier = modifier
            .widthIn(min = 120.dp, max = 185.dp)
            .border(1.dp, accent.copy(alpha = 0.85f), RoundedCornerShape(14.dp))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(accent, CircleShape)
                )
                Text(
                    text = marker.target.category.label.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = marker.target.title,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    text = ArOverlayProjector.formatDistanceShort(marker.distanceM),
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${marker.etaMinutes} min",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.78f)
                )
            }
        }
    }
}

@Composable
private fun OffscreenDirectionPill(
    hint: OffscreenHint,
    modifier: Modifier = Modifier
) {
    val accent = categoryAccentColor(hint.category)
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color(0xCC111713),
        modifier = modifier.border(1.dp, accent.copy(alpha = 0.8f), RoundedCornerShape(20.dp))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (!hint.turnRight) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Gira a la izquierda",
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
            }
            Column(modifier = Modifier.widthIn(max = 135.dp)) {
                Text(
                    text = hint.title,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = ArOverlayProjector.formatDistanceShort(hint.distanceM),
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    fontWeight = FontWeight.Bold
                )
            }
            if (hint.turnRight) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = "Gira a la derecha",
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

private fun categoryAccentColor(category: ArTargetCategory): Color = when (category) {
    ArTargetCategory.ROUTE_WAYPOINT -> Color(0xFFFFB74D)
    ArTargetCategory.PARK -> Color(0xFF81C784)
    ArTargetCategory.VIEWPOINT -> Color(0xFF4FC3F7)
    ArTargetCategory.HIKING_ROUTE -> Color(0xFFA5D6A7)
    ArTargetCategory.GREENWAY -> Color(0xFFAED581)
    ArTargetCategory.WATER -> Color(0xFF64B5F6)
}
