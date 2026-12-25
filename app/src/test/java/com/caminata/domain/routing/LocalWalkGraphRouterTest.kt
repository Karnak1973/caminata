package com.caminata.domain.routing

import com.caminata.domain.model.CachedRoutePoi
import com.caminata.domain.model.LatLon
import com.caminata.domain.model.PoiType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalWalkGraphRouterTest {

    @Test
    fun aStarPrefersParkPathOverShorterPrimaryRoad() {
        val router = LocalWalkGraphRouter()
        val nodes = mapOf(
            "A" to WalkGraphNode("A", 40.400, -3.700),
            "B" to WalkGraphNode("B", 40.401, -3.700),
            "P" to WalkGraphNode("P", 40.4005, -3.699)
        )
        val edges = listOf(
            WalkGraphEdge("A", "B", distanceM = 110.0, highwayClass = "primary"), // 110 * 4.0 = 440
            WalkGraphEdge("A", "P", distanceM = 130.0, highwayClass = "park"),    // 130 * 0.85 = 110.5
            WalkGraphEdge("P", "B", distanceM = 130.0, highwayClass = "park")     // 130 * 0.85 = 110.5
        )
        val path = router.findPathAStar(nodes, edges, "A", "B", avoidMainRoads = true)
        assertEquals(3, path.size)
        assertEquals(40.4005, path[1].lat, 1e-6)
    }

    @Test
    fun generatesClosedCircularLoopAnchoredOnNearbyPois() {
        val router = LocalWalkGraphRouter()
        val origin = LatLon(40.4168, -3.7038)
        val pois = listOf(
            CachedRoutePoi("p1", null, PoiType.PARK, "Parque del Retiro", 40.4153, -3.6845),
            CachedRoutePoi("p2", null, PoiType.VIEWPOINT, "Mirador Sur", 40.4100, -3.6950)
        )
        val route = router.generateCircularLoop(origin, targetDistanceKm = 5.0, nearbyPois = pois)
        assertTrue(route.coordinates.size >= 10)
        assertEquals(origin.lat, route.coordinates.first().lat, 1e-6)
        assertEquals(origin.lat, route.coordinates.last().lat, 1e-6)
        assertTrue(route.distanceM > 2000f)
        assertTrue(route.etaComparison != null)
    }
}
