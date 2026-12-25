package com.caminata.ui.session

import android.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.caminata.domain.model.LatLon
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val GUIDE_SOURCE_ID = "caminata-guide-source"
private const val GUIDE_LAYER_ID = "caminata-guide-layer"
private const val ROUTE_SOURCE_ID = "caminata-route-source"
private const val ROUTE_LAYER_ID = "caminata-route-layer"
private const val POSITION_SOURCE_ID = "caminata-pos-source"
private const val POSITION_LAYER_ID = "caminata-pos-layer"
private val DEFAULT_FALLBACK_CENTER = LatLng(40.4168, -3.7038)
private const val DEFAULT_FALLBACK_ZOOM = 5.5

@Composable
fun MapLibreTrackView(
    styleJson: String,
    fallbackStyleJson: String,
    pathCoordinates: List<LatLon>,
    currentLatLon: LatLon?,
    followUser: Boolean,
    modifier: Modifier = Modifier,
    guideCoordinates: List<LatLon> = emptyList(),
    recenterTrigger: Int = 0,
    onUserPan: () -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val mapView = remember {
        val options = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true)
        MapView(context, options).apply {
            onCreate(null)
        }
    }

    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyleJson by remember { mutableStateOf<String?>(null) }
    var hasCenteredOnce by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onDestroy()
        }
    }

    LaunchedEffect(mapRef, styleJson) {
        val map = mapRef ?: return@LaunchedEffect
        if (styleJson.isBlank() || loadedStyleJson == styleJson) return@LaunchedEffect
        loadedStyleJson = styleJson
        applyStyleSafely(map, styleJson, fallbackStyleJson) { style ->
            updateTrackOnStyle(style, pathCoordinates, guideCoordinates, currentLatLon)
        }
    }

    LaunchedEffect(mapRef, recenterTrigger) {
        if (recenterTrigger <= 0) return@LaunchedEffect
        val map = mapRef ?: return@LaunchedEffect
        val target = currentLatLon ?: return@LaunchedEffect
        val targetZoom = map.cameraPosition.zoom.coerceAtLeast(16.0)
        map.animateCamera(
            CameraUpdateFactory.newLatLngZoom(LatLng(target.lat, target.lon), targetZoom),
            450
        )
        hasCenteredOnce = true
    }

    LaunchedEffect(mapRef, pathCoordinates, guideCoordinates, currentLatLon, followUser) {
        val map = mapRef ?: return@LaunchedEffect
        map.getStyle { style ->
            updateTrackOnStyle(style, pathCoordinates, guideCoordinates, currentLatLon)
        }
        if (followUser && pathCoordinates.size >= 4 && currentLatLon == pathCoordinates.firstOrNull()) {
            val builder = LatLngBounds.Builder()
            pathCoordinates.forEach { builder.include(LatLng(it.lat, it.lon)) }
            runCatching {
                map.animateCamera(CameraUpdateFactory.newLatLngBounds(builder.build(), 64), 500)
                hasCenteredOnce = true
            }
        } else if (currentLatLon != null && (followUser || !hasCenteredOnce)) {
            val targetZoom = if (!hasCenteredOnce) 16.0 else map.cameraPosition.zoom.coerceAtLeast(15.0)
            map.animateCamera(
                CameraUpdateFactory.newLatLngZoom(
                    LatLng(currentLatLon.lat, currentLatLon.lon),
                    targetZoom
                ),
                450
            )
            hasCenteredOnce = true
        }
    }

    AndroidView(
        factory = {
            mapView.apply {
                addOnDidFailLoadingMapListener {
                    val map = mapRef ?: return@addOnDidFailLoadingMapListener
                    val currentStyle = loadedStyleJson ?: return@addOnDidFailLoadingMapListener
                    if (currentStyle != fallbackStyleJson) {
                        loadedStyleJson = fallbackStyleJson
                        applyStyleSafely(map, fallbackStyleJson, fallbackStyleJson) { style ->
                            updateTrackOnStyle(style, pathCoordinates, guideCoordinates, currentLatLon)
                        }
                    }
                }
                getMapAsync { map ->
                    mapRef = map
                    map.uiSettings.isRotateGesturesEnabled = false
                    map.uiSettings.isCompassEnabled = true
                    map.uiSettings.isAttributionEnabled = false
                    map.uiSettings.isLogoEnabled = false
                    map.addOnCameraMoveStartedListener { reason ->
                        if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                            onUserPan()
                        }
                    }
                    if (!hasCenteredOnce) {
                        val initial = currentLatLon
                        if (initial != null) {
                            map.moveCamera(
                                CameraUpdateFactory.newLatLngZoom(LatLng(initial.lat, initial.lon), 16.0)
                            )
                            hasCenteredOnce = true
                        } else {
                            map.moveCamera(
                                CameraUpdateFactory.newLatLngZoom(DEFAULT_FALLBACK_CENTER, DEFAULT_FALLBACK_ZOOM)
                            )
                        }
                    }
                    if (loadedStyleJson == null && styleJson.isNotBlank()) {
                        loadedStyleJson = styleJson
                        applyStyleSafely(map, styleJson, fallbackStyleJson) { style ->
                            updateTrackOnStyle(style, pathCoordinates, guideCoordinates, currentLatLon)
                        }
                    }
                }
            }
        },
        modifier = modifier
    )
}

private fun applyStyleSafely(
    map: MapLibreMap,
    styleSpec: String,
    fallbackStyleJson: String,
    onReady: (Style) -> Unit
) {
    if (styleSpec.isBlank()) return
    val builder = if (styleSpec.trimStart().startsWith("http")) {
        Style.Builder().fromUri(styleSpec)
    } else {
        Style.Builder().fromJson(styleSpec)
    }
    runCatching {
        map.setStyle(builder) { style ->
            ensureOverlayLayers(style)
            onReady(style)
        }
    }.onFailure {
        map.setStyle(Style.Builder().fromJson(fallbackStyleJson)) { style ->
            ensureOverlayLayers(style)
            onReady(style)
        }
    }
}

private fun ensureOverlayLayers(style: Style) {
    if (style.getSource(GUIDE_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(GUIDE_SOURCE_ID))
    }
    if (style.getLayer(GUIDE_LAYER_ID) == null) {
        style.addLayer(
            LineLayer(GUIDE_LAYER_ID, GUIDE_SOURCE_ID).withProperties(
                lineColor(Color.parseColor("#6600ACC1")),
                lineWidth(6f),
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
    }
    if (style.getSource(ROUTE_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(ROUTE_SOURCE_ID))
    }
    if (style.getLayer(ROUTE_LAYER_ID) == null) {
        style.addLayer(
            LineLayer(ROUTE_LAYER_ID, ROUTE_SOURCE_ID).withProperties(
                lineColor(Color.parseColor("#1B5E20")),
                lineWidth(5f),
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
    }
    if (style.getSource(POSITION_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(POSITION_SOURCE_ID))
    }
    if (style.getLayer(POSITION_LAYER_ID) == null) {
        style.addLayer(
            CircleLayer(POSITION_LAYER_ID, POSITION_SOURCE_ID).withProperties(
                circleRadius(7f),
                circleColor(Color.parseColor("#E65100")),
                circleStrokeWidth(2.5f),
                circleStrokeColor(Color.WHITE)
            )
        )
    }
}

private fun updateTrackOnStyle(
    style: Style,
    pathCoordinates: List<LatLon>,
    guideCoordinates: List<LatLon>,
    currentLatLon: LatLon?
) {
    ensureOverlayLayers(style)
    val guideSource = style.getSourceAs<GeoJsonSource>(GUIDE_SOURCE_ID)
    if (guideCoordinates.size >= 2) {
        val gPoints = guideCoordinates.map { Point.fromLngLat(it.lon, it.lat) }
        guideSource?.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(gPoints)))
    } else {
        guideSource?.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(emptyList())))
    }

    val routeSource = style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE_ID)
    if (pathCoordinates.size >= 2) {
        val points = pathCoordinates.map { Point.fromLngLat(it.lon, it.lat) }
        routeSource?.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(points)))
    } else {
        routeSource?.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(emptyList())))
    }

    val posSource = style.getSourceAs<GeoJsonSource>(POSITION_SOURCE_ID)
    if (currentLatLon != null) {
        posSource?.setGeoJson(Feature.fromGeometry(Point.fromLngLat(currentLatLon.lon, currentLatLon.lat)))
    }
}
