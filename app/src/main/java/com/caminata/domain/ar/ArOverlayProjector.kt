package com.caminata.domain.ar

import com.caminata.domain.model.CachedRoutePoi
import com.caminata.domain.model.LatLon
import com.caminata.domain.model.PlannedRoute
import com.caminata.domain.model.PoiType
import com.caminata.domain.routing.PersonalizedEtaEstimator
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class ArTargetCategory(val label: String) {
    ROUTE_WAYPOINT("Ruta"),
    PARK("Parque"),
    VIEWPOINT("Mirador"),
    HIKING_ROUTE("Sendero"),
    GREENWAY("Vía verde"),
    WATER("Fuente")
}

data class ArTarget(
    val id: String,
    val title: String,
    val category: ArTargetCategory,
    val latLon: LatLon
)

data class ProjectedArMarker(
    val target: ArTarget,
    val distanceM: Float,
    val bearingDeg: Double,
    val deltaAzimuthDeg: Double,
    val etaMinutes: Int,
    val screenX: Float,
    val screenY: Float,
    val scale: Float
)

data class OffscreenHint(
    val title: String,
    val distanceM: Float,
    val turnRight: Boolean,
    val category: ArTargetCategory
)

data class ArProjectionResult(
    val visibleMarkers: List<ProjectedArMarker>,
    val offscreenHint: OffscreenHint?,
    val totalInRangeCount: Int
)

/**
 * Pure Kotlin sensor-AR projector mapping geographic targets (POIs and upcoming street-route
 * waypoints) onto normalized camera preview coordinates based on compass azimuth and pitch.
 */
object ArOverlayProjector {

    fun fromPoi(poi: CachedRoutePoi): ArTarget {
        val cat = when (poi.poiType) {
            PoiType.PARK -> ArTargetCategory.PARK
            PoiType.VIEWPOINT -> ArTargetCategory.VIEWPOINT
            PoiType.HIKING_ROUTE -> ArTargetCategory.HIKING_ROUTE
            PoiType.GREENWAY -> ArTargetCategory.GREENWAY
            PoiType.WATER -> ArTargetCategory.WATER
        }
        return ArTarget(
            id = "poi_${poi.poiId}",
            title = poi.name,
            category = cat,
            latLon = LatLon(poi.lat, poi.lon)
        )
    }

    fun bearingDegrees(from: LatLon, to: LatLon): Double {
        val lat1 = Math.toRadians(from.lat)
        val lat2 = Math.toRadians(to.lat)
        val dLon = Math.toRadians(to.lon - from.lon)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return ((Math.toDegrees(atan2(y, x)) + 360.0) % 360.0)
    }

    fun normalizeAngle180(angleDeg: Double): Double {
        var wrapped = (angleDeg + 180.0) % 360.0
        if (wrapped < 0.0) wrapped += 360.0
        return wrapped - 180.0
    }

    fun formatDistanceShort(distanceM: Float): String {
        val safe = distanceM.coerceAtLeast(0f)
        return if (safe < 1000f) {
            val rounded = ((safe / 5f).roundToInt() * 5).coerceAtLeast(5)
            "$rounded m"
        } else {
            String.format(Locale("es", "ES"), "%.1f km", safe / 1000f)
        }
    }

    fun cardinalLabelEs(azimuthDeg: Double): String {
        val dirs = listOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")
        val normalized = ((azimuthDeg % 360.0) + 360.0) % 360.0
        val idx = ((normalized + 22.5) / 45.0).toInt() % 8
        return "${normalized.roundToInt()}° ${dirs[idx]}"
    }

    fun extractRouteTargets(userLocation: LatLon, route: PlannedRoute): List<ArTarget> {
        val coords = route.coordinates
        if (coords.size < 2) return emptyList()

        // Find closest vertex on route to user
        var closestIdx = 0
        var closestDist = Double.POSITIVE_INFINITY
        for (i in coords.indices) {
            val d = PersonalizedEtaEstimator.haversineMeters(
                userLocation.lat, userLocation.lon,
                coords[i].lat, coords[i].lon
            )
            if (d < closestDist) {
                closestDist = d
                closestIdx = i
            }
        }

        // Accumulate forward distances along route from closestIdx
        val targets = mutableListOf<ArTarget>()
        var accumM = 0.0
        var pickedNext = false
        var pickedMid = false

        for (i in closestIdx + 1 until coords.size) {
            val prev = coords[i - 1]
            val cur = coords[i]
            accumM += PersonalizedEtaEstimator.haversineMeters(prev.lat, prev.lon, cur.lat, cur.lon)

            if (!pickedNext && accumM >= 65.0) {
                targets.add(
                    ArTarget(
                        id = "route_next",
                        title = "Siguiente tramo",
                        category = ArTargetCategory.ROUTE_WAYPOINT,
                        latLon = cur
                    )
                )
                pickedNext = true
            } else if (!pickedMid && accumM >= 400.0 && i < coords.lastIndex) {
                targets.add(
                    ArTarget(
                        id = "route_mid",
                        title = "Paso intermedio",
                        category = ArTargetCategory.ROUTE_WAYPOINT,
                        latLon = cur
                    )
                )
                pickedMid = true
            }
        }

        val endPt = coords.last()
        val endDist = PersonalizedEtaEstimator.haversineMeters(
            userLocation.lat, userLocation.lon,
            endPt.lat, endPt.lon
        )
        if (endDist >= 25.0) {
            targets.add(
                ArTarget(
                    id = "route_goal",
                    title = "Meta de ruta",
                    category = ArTargetCategory.ROUTE_WAYPOINT,
                    latLon = endPt
                )
            )
        } else if (coords.size >= 4) {
            val midPt = coords[coords.size / 2]
            if (targets.none { it.id == "route_mid" }) {
                targets.add(
                    ArTarget(
                        id = "route_mid",
                        title = "Punto medio",
                        category = ArTargetCategory.ROUTE_WAYPOINT,
                        latLon = midPt
                    )
                )
            }
        }

        return targets.take(3)
    }

    fun project(
        userLocation: LatLon,
        cameraAzimuthDeg: Double,
        cameraPitchDeg: Double,
        targets: List<ArTarget>,
        maxRadiusM: Double = 1500.0,
        walkingSpeedMps: Double = 1.45,
        horizontalFovDeg: Double = 62.0,
        verticalFovDeg: Double = 78.0,
        maxVisible: Int = 8
    ): ArProjectionResult {
        val speedMps = walkingSpeedMps.coerceIn(0.6, 3.0)
        val halfFovH = horizontalFovDeg / 2.0
        val pitchOffset = (cameraPitchDeg / (verticalFovDeg / 2.0)).coerceIn(-0.28, 0.28)

        data class Candidate(
            val target: ArTarget,
            val distanceM: Double,
            val bearingDeg: Double,
            val deltaAzDeg: Double,
            val priorityScore: Int
        )

        val inRange = targets.mapNotNull { target ->
            val dist = PersonalizedEtaEstimator.haversineMeters(
                userLocation.lat, userLocation.lon,
                target.latLon.lat, target.latLon.lon
            )
            val cap = when {
                target.category == ArTargetCategory.ROUTE_WAYPOINT -> max(maxRadiusM, 5_000.0)
                target.category == ArTargetCategory.WATER -> min(maxRadiusM, 500.0)
                else -> maxRadiusM
            }
            if (dist > cap || dist < 5.0) return@mapNotNull null
            val bearing = bearingDegrees(userLocation, target.latLon)
            val deltaAz = normalizeAngle180(bearing - cameraAzimuthDeg)
            val priority = when {
                target.category == ArTargetCategory.ROUTE_WAYPOINT -> 0
                target.category == ArTargetCategory.VIEWPOINT -> 1
                target.category == ArTargetCategory.PARK -> 1
                target.category == ArTargetCategory.HIKING_ROUTE -> 1
                target.category == ArTargetCategory.GREENWAY -> 2
                target.title.equals("Fuente", ignoreCase = true) -> 4
                else -> 3
            }
            Candidate(target, dist, bearing, deltaAz, priority)
        }

        val sortedInRange = inRange.sortedWith(
            compareBy<Candidate> { it.priorityScore }.thenBy { it.distanceM }
        )

        val visibleRaw = sortedInRange
            .filter { abs(it.deltaAzDeg) <= halfFovH + 4.0 }
            .take(maxVisible)
            .map { c ->
                val x = (0.5 + (c.deltaAzDeg / horizontalFovDeg)).toFloat().coerceIn(0.08f, 0.92f)
                val distNorm = (c.distanceM / maxRadiusM.coerceAtLeast(100.0)).coerceIn(0.0, 1.0)
                // Closer markers sit lower on the street horizon; farther markers sit higher
                val baseY = (0.60 - 0.24 * distNorm + pitchOffset).toFloat().coerceIn(0.20f, 0.72f)
                val scale = (1.04 - 0.20 * distNorm).toFloat().coerceIn(0.84f, 1.05f)
                val etaMin = max(1, (c.distanceM / (speedMps * 60.0)).roundToInt())
                ProjectedArMarker(
                    target = c.target,
                    distanceM = c.distanceM.toFloat(),
                    bearingDeg = c.bearingDeg,
                    deltaAzimuthDeg = c.deltaAzDeg,
                    etaMinutes = etaMin,
                    screenX = x,
                    screenY = baseY,
                    scale = scale
                )
            }

        // Deterministic anti-overlap vertical declutter pass
        val decluttered = mutableListOf<ProjectedArMarker>()
        for (marker in visibleRaw) {
            var y = marker.screenY
            var attempts = 0
            while (attempts < 6 && decluttered.any {
                    abs(it.screenX - marker.screenX) < 0.28f && abs(it.screenY - y) < 0.115f
                }
            ) {
                y = if (y > 0.30f) y - 0.12f else y + 0.12f
                y = y.coerceIn(0.18f, 0.74f)
                attempts++
            }
            decluttered.add(marker.copy(screenY = y))
        }

        val offscreenHint = if (decluttered.isEmpty()) {
            sortedInRange.firstOrNull()?.let { best ->
                OffscreenHint(
                    title = best.target.title,
                    distanceM = best.distanceM.toFloat(),
                    turnRight = best.deltaAzDeg >= 0.0,
                    category = best.target.category
                )
            }
        } else {
            // Still point toward a ROUTE_WAYPOINT if it's outside the FOV
            sortedInRange.firstOrNull {
                it.target.category == ArTargetCategory.ROUTE_WAYPOINT && abs(it.deltaAzDeg) > halfFovH + 4.0
            }?.let { wp ->
                OffscreenHint(
                    title = wp.target.title,
                    distanceM = wp.distanceM.toFloat(),
                    turnRight = wp.deltaAzDeg >= 0.0,
                    category = wp.target.category
                )
            }
        }

        return ArProjectionResult(
            visibleMarkers = decluttered,
            offscreenHint = offscreenHint,
            totalInRangeCount = inRange.size
        )
    }
}
