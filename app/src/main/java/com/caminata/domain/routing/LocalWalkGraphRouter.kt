package com.caminata.domain.routing

import com.caminata.domain.ml.IncrementalRlsModel
import com.caminata.domain.model.CachedRoutePoi
import com.caminata.domain.model.LatLon
import com.caminata.domain.model.PlannedRoute
import com.caminata.domain.model.PoiType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

data class WalkGraphNode(val id: String, val lat: Double, val lon: Double)

data class WalkGraphEdge(
    val fromId: String,
    val toId: String,
    val distanceM: Double,
    val highwayClass: String, // "footway", "path", "park", "residential", "primary", "secondary"
    val grade: Double = 0.0
)

/**
 * Lightweight 100% offline pedestrian router in pure Kotlin:
 *  - Weighted A* pathfinder avoiding main roads and penalizing steep grades (> 5%) in Relax mode.
 *  - Offline scenic circular loop generator anchored on cached/pre-indexed parks, greenways, and viewpoints.
 */
class LocalWalkGraphRouter(
    private val etaEstimator: PersonalizedEtaEstimator = PersonalizedEtaEstimator()
) {
    fun findPathAStar(
        nodes: Map<String, WalkGraphNode>,
        edges: List<WalkGraphEdge>,
        startId: String,
        goalId: String,
        avoidMainRoads: Boolean = true,
        relaxMaxSlope: Boolean = false
    ): List<LatLon> {
        val goal = nodes[goalId] ?: return emptyList()
        if (!nodes.containsKey(startId)) return emptyList()

        val adjacency = edges.groupBy { it.fromId }
        val gScore = mutableMapOf(startId to 0.0)
        val cameFrom = mutableMapOf<String, String>()
        val openSet = mutableSetOf(startId)
        val closedSet = mutableSetOf<String>()

        while (openSet.isNotEmpty()) {
            val current = openSet.minByOrNull { id ->
                val node = nodes[id]!!
                gScore.getOrDefault(id, Double.POSITIVE_INFINITY) +
                    PersonalizedEtaEstimator.haversineMeters(node.lat, node.lon, goal.lat, goal.lon)
            } ?: break

            if (current == goalId) {
                val path = mutableListOf<LatLon>()
                var cursor: String? = goalId
                while (cursor != null) {
                    nodes[cursor]?.let { path.add(LatLon(it.lat, it.lon)) }
                    cursor = cameFrom[cursor]
                }
                return path.reversed()
            }

            openSet.remove(current)
            closedSet.add(current)

            for (edge in adjacency[current].orEmpty()) {
                if (edge.toId in closedSet) continue
                val penalty = edgeCostMultiplier(edge, avoidMainRoads, relaxMaxSlope)
                val tentative = gScore.getValue(current) + edge.distanceM * penalty
                if (tentative < gScore.getOrDefault(edge.toId, Double.POSITIVE_INFINITY)) {
                    cameFrom[edge.toId] = current
                    gScore[edge.toId] = tentative
                    openSet.add(edge.toId)
                }
            }
        }
        return emptyList()
    }

    /**
     * Computes a wide, non-self-crossing closed sequence of waypoints starting and ending at [origin]
     * suitable for feeding into a real street/footpath router (or offline loop fallback).
     * Enforces >= 50 deg angular separation between selected POIs to avoid collinear spikes.
     */
    fun buildLoopWaypoints(
        origin: LatLon,
        targetDistanceKm: Double,
        nearbyPois: List<CachedRoutePoi>,
        radiusScale: Double = 1.0,
        preferredPoi: CachedRoutePoi? = null
    ): Pair<List<LatLon>, List<CachedRoutePoi>> {
        val targetM = targetDistanceKm.coerceIn(1.0, 25.0) * 1000.0
        val idealRadiusM = ((targetM / (2.0 * PI * STREET_DETOUR_FACTOR)) * radiusScale).coerceIn(180.0, 6_000.0)
        val cosLat = cos(Math.toRadians(origin.lat)).coerceAtLeast(1e-6)

        val minPoiDistM = (0.12 * targetM).coerceAtMost(idealRadiusM * 1.1)
        val maxPoiDistM = (0.45 * targetM).coerceAtLeast(idealRadiusM * 2.1)

        val scenicCandidates = nearbyPois
            .filter {
                it.poiType in setOf(PoiType.PARK, PoiType.GREENWAY, PoiType.VIEWPOINT, PoiType.HIKING_ROUTE)
            }
            .map { poi ->
                val d = PersonalizedEtaEstimator.haversineMeters(origin.lat, origin.lon, poi.lat, poi.lon)
                val angle = bearingRadFromOrigin(origin, LatLon(poi.lat, poi.lon), cosLat)
                Triple(poi, d, angle)
            }
            .filter { (poi, d, _) ->
                (preferredPoi != null && poi.poiId == preferredPoi.poiId) || d in minPoiDistM..maxPoiDistM
            }
            .sortedBy { (_, d, _) -> abs(d - idealRadiusM) }

        val selected = mutableListOf<Triple<CachedRoutePoi, Double, Double>>()
        if (preferredPoi != null) {
            val d = PersonalizedEtaEstimator.haversineMeters(origin.lat, origin.lon, preferredPoi.lat, preferredPoi.lon)
            val ang = bearingRadFromOrigin(origin, LatLon(preferredPoi.lat, preferredPoi.lon), cosLat)
            selected.add(Triple(preferredPoi, d, ang))
        }

        for (candidate in scenicCandidates) {
            if (selected.size >= 3) break
            if (selected.any { it.first.poiId == candidate.first.poiId }) continue
            val wellSeparated = selected.all { existing ->
                angularDiffDeg(existing.third, candidate.third) >= MIN_POI_SEPARATION_DEG
            }
            if (wellSeparated) {
                selected.add(candidate)
            }
        }

        val interiorPoints: List<LatLon> = if (selected.size >= 2) {
            selected.map { LatLon(it.first.lat, it.first.lon) }
        } else {
            // Build 3 evenly distributed corners around a displaced circle so the loop is always wide
            val anchorAngle = selected.firstOrNull()?.third ?: (PI / 4.0)
            val centerOffsetM = idealRadiusM * 0.95
            val centerLat = origin.lat + (centerOffsetM * sin(anchorAngle)) / EARTH_RADIUS_M * (180.0 / PI)
            val centerLon = origin.lon + (centerOffsetM * cos(anchorAngle)) / (EARTH_RADIUS_M * cosLat) * (180.0 / PI)
            val anchorPt = selected.firstOrNull()?.let { LatLon(it.first.lat, it.first.lon) }

            val corners = listOf(
                anchorAngle - Math.toRadians(65.0),
                anchorAngle,
                anchorAngle + Math.toRadians(65.0)
            ).mapIndexed { idx, theta ->
                if (idx == 1 && anchorPt != null) {
                    anchorPt
                } else {
                    val lat = centerLat + (idealRadiusM * sin(theta)) / EARTH_RADIUS_M * (180.0 / PI)
                    val lon = centerLon + (idealRadiusM * cos(theta)) / (EARTH_RADIUS_M * cosLat) * (180.0 / PI)
                    LatLon(lat, lon)
                }
            }
            corners
        }

        // Order interior points by angle around loop centroid to prevent figure-8 crossings
        val allForCentroid = interiorPoints + origin
        val centroid = LatLon(
            lat = allForCentroid.map { it.lat }.average(),
            lon = allForCentroid.map { it.lon }.average()
        )
        val originAngle = bearingRadFromOrigin(centroid, origin, cosLat)
        val orderedInterior = interiorPoints.sortedBy { pt ->
            val raw = bearingRadFromOrigin(centroid, pt, cosLat) - originAngle
            ((raw % (2.0 * PI)) + (2.0 * PI)) % (2.0 * PI)
        }

        val waypoints = buildList {
            add(origin)
            addAll(orderedInterior)
            add(origin)
        }
        return waypoints to selected.map { it.first }
    }

    fun buildPlannedRouteFromCoordinates(
        name: String,
        coordinates: List<LatLon>,
        highlightedPois: List<CachedRoutePoi>,
        isStreetRouted: Boolean,
        elevationProvider: ElevationProvider = NoOpElevationProvider,
        speedModel: IncrementalRlsModel? = null,
        fatigue7d: Double = 0.0
    ): PlannedRoute {
        val eta = etaEstimator.estimate(coordinates, elevationProvider, speedModel, fatigue7d)
        return PlannedRoute(
            name = name,
            coordinates = coordinates,
            distanceM = eta.distanceM,
            highlightedPois = highlightedPois,
            etaComparison = eta,
            avoidedMainRoads = true,
            isStreetRouted = isStreetRouted
        )
    }

    /**
     * Generates a closed scenic walking loop of approximately [targetDistanceKm] km starting
     * and ending at [origin] as an offline fallback when no street router is reachable.
     */
    fun generateCircularLoop(
        origin: LatLon,
        targetDistanceKm: Double,
        nearbyPois: List<CachedRoutePoi>,
        elevationProvider: ElevationProvider = NoOpElevationProvider,
        speedModel: IncrementalRlsModel? = null,
        fatigue7d: Double = 0.0,
        preferredPoi: CachedRoutePoi? = null
    ): PlannedRoute {
        val (waypoints, scenicPois) = buildLoopWaypoints(
            origin = origin,
            targetDistanceKm = targetDistanceKm,
            nearbyPois = nearbyPois,
            radiusScale = 1.0,
            preferredPoi = preferredPoi
        )

        val smoothed = mutableListOf(waypoints.first())
        for (i in 1 until waypoints.size) {
            val a = waypoints[i - 1]
            val b = waypoints[i]
            val subdivisions = 4
            for (s in 1..subdivisions) {
                val t = s.toDouble() / subdivisions
                smoothed.add(LatLon(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t))
            }
        }

        val label = if (scenicPois.isNotEmpty()) {
            "Circular por ${scenicPois.first().name}"
        } else {
            "Ruta circular offline (${String.format("%.1f", targetDistanceKm)} km)"
        }
        return buildPlannedRouteFromCoordinates(
            name = label,
            coordinates = smoothed,
            highlightedPois = scenicPois,
            isStreetRouted = false,
            elevationProvider = elevationProvider,
            speedModel = speedModel,
            fatigue7d = fatigue7d
        )
    }

    private fun bearingRadFromOrigin(origin: LatLon, target: LatLon, cosLat: Double): Double =
        atan2(target.lat - origin.lat, (target.lon - origin.lon) * cosLat)

    private fun angularDiffDeg(aRad: Double, bRad: Double): Double {
        val diff = abs(aRad - bRad) % (2.0 * PI)
        val shortest = min(diff, 2.0 * PI - diff)
        return Math.toDegrees(shortest)
    }

    private fun edgeCostMultiplier(
        edge: WalkGraphEdge,
        avoidMainRoads: Boolean,
        relaxMaxSlope: Boolean
    ): Double {
        var mult = when (edge.highwayClass.lowercase()) {
            "park", "greenway", "footway", "path", "track" -> 0.85
            "residential", "living_street", "pedestrian" -> 1.0
            "secondary" -> if (avoidMainRoads) 2.2 else 1.15
            "primary", "trunk" -> if (avoidMainRoads) 4.0 else 1.35
            else -> 1.1
        }
        if (relaxMaxSlope && abs(edge.grade) > 0.05) {
            mult *= 3.0
        }
        return mult
    }

    companion object {
        private const val EARTH_RADIUS_M = 6_371_000.0
        private const val STREET_DETOUR_FACTOR = 1.35
        private const val MIN_POI_SEPARATION_DEG = 50.0

        fun bucketRadiusForKm(radiusKm: Double): Int =
            min(10, ((radiusKm / 1.1) + 1.0).toInt().coerceAtLeast(1))
    }
}
