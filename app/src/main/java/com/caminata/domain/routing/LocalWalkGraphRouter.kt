package com.caminata.domain.routing

import com.caminata.domain.ml.IncrementalRlsModel
import com.caminata.domain.model.CachedRoutePoi
import com.caminata.domain.model.LatLon
import com.caminata.domain.model.PlannedRoute
import com.caminata.domain.model.PoiType
import kotlin.math.PI
import kotlin.math.abs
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
     * Generates a closed scenic walking loop of approximately [targetDistanceKm] km starting
     * and ending at [origin], steering through nearby cached parks, greenways, and viewpoints.
     */
    fun generateCircularLoop(
        origin: LatLon,
        targetDistanceKm: Double,
        nearbyPois: List<CachedRoutePoi>,
        elevationProvider: ElevationProvider = NoOpElevationProvider,
        speedModel: IncrementalRlsModel? = null,
        fatigue7d: Double = 0.0
    ): PlannedRoute {
        val targetM = (targetDistanceKm.coerceIn(1.0, 25.0)) * 1000.0
        val idealRadiusM = targetM / (2.0 * PI)
        val cosLat = cos(Math.toRadians(origin.lat)).coerceAtLeast(1e-6)

        val scenicPois = nearbyPois
            .filter {
                it.poiType in setOf(PoiType.PARK, PoiType.GREENWAY, PoiType.VIEWPOINT, PoiType.HIKING_ROUTE)
            }
            .sortedBy {
                val d = PersonalizedEtaEstimator.haversineMeters(origin.lat, origin.lon, it.lat, it.lon)
                abs(d - idealRadiusM)
            }
            .take(4)

        val waypoints = if (scenicPois.size >= 2) {
            buildList {
                add(origin)
                addAll(scenicPois.take(3).map { LatLon(it.lat, it.lon) })
                add(origin)
            }
        } else {
            // Smooth synthetic loop centered around the single nearest POI (or north-east default)
            val anchorAngle = scenicPois.firstOrNull()?.let { poi ->
                val dx = (poi.lon - origin.lon) * cosLat
                val dy = poi.lat - origin.lat
                kotlin.math.atan2(dy, dx)
            } ?: (PI / 4.0)

            val centerLat = origin.lat + (idealRadiusM * sin(anchorAngle)) / EARTH_RADIUS_M * (180.0 / PI)
            val centerLon = origin.lon + (idealRadiusM * cos(anchorAngle)) / (EARTH_RADIUS_M * cosLat) * (180.0 / PI)
            val startTheta = anchorAngle + PI
            val steps = 16
            List(steps + 1) { i ->
                val theta = startTheta + (2.0 * PI * i) / steps
                val lat = centerLat + (idealRadiusM * sin(theta)) / EARTH_RADIUS_M * (180.0 / PI)
                val lon = centerLon + (idealRadiusM * cos(theta)) / (EARTH_RADIUS_M * cosLat) * (180.0 / PI)
                LatLon(lat, lon)
            }
        }

        // Interpolate gentle curved segments between waypoints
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

        val eta = etaEstimator.estimate(smoothed, elevationProvider, speedModel, fatigue7d)
        val label = if (scenicPois.isNotEmpty()) {
            "Circular por ${scenicPois.first().name}"
        } else {
            "Ruta circular offline (${String.format("%.1f", targetDistanceKm)} km)"
        }

        return PlannedRoute(
            name = label,
            coordinates = smoothed,
            distanceM = eta.distanceM,
            highlightedPois = scenicPois,
            etaComparison = eta,
            avoidedMainRoads = true
        )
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

        fun bucketRadiusForKm(radiusKm: Double): Int =
            min(10, ((radiusKm / 1.1) + 1.0).toInt().coerceAtLeast(1))
    }
}
