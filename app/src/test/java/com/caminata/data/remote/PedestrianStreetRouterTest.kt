package com.caminata.data.remote

import com.caminata.domain.model.CachedRoutePoi
import com.caminata.domain.model.LatLon
import com.caminata.domain.model.PoiType
import com.caminata.domain.routing.LocalWalkGraphRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PedestrianStreetRouterTest {

    @Test
    fun parsesValidOsrmFootGeoJsonResponse() {
        val json = """
            {
              "code": "Ok",
              "routes": [
                {
                  "distance": 1245.5,
                  "geometry": {
                    "type": "LineString",
                    "coordinates": [
                      [-3.6880, 40.4150],
                      [-3.6865, 40.4158],
                      [-3.6850, 40.4142],
                      [-3.6880, 40.4150]
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val result = PedestrianStreetRouter.parseOsrmGeoJson(json)
        assertEquals(1245.5f, result.distanceM, 0.1f)
        assertEquals(4, result.coordinates.size)
        assertEquals(40.4150, result.coordinates.first().lat, 1e-6)
        assertEquals(-3.6880, result.coordinates.first().lon, 1e-6)
    }

    @Test(expected = IllegalStateException::class)
    fun throwsOnOsrmNoRouteResponse() {
        PedestrianStreetRouter.parseOsrmGeoJson("""{"code":"NoRoute","routes":[]}""")
    }

    @Test
    fun loopWaypointsStayOpenEvenWhenPoisAreClusteredInOneDirection() {
        val router = LocalWalkGraphRouter()
        val origin = LatLon(40.4150, -3.6880)
        val clusteredPois = listOf(
            CachedRoutePoi("p1", null, PoiType.PARK, "Parque 1", 40.4050, -3.6880),
            CachedRoutePoi("p2", null, PoiType.VIEWPOINT, "Mirador 2", 40.4040, -3.6878),
            CachedRoutePoi("p3", null, PoiType.PARK, "Parque 3", 40.4030, -3.6882)
        )

        val (waypoints, selectedPois) = router.buildLoopWaypoints(
            origin = origin,
            targetDistanceKm = 5.0,
            nearbyPois = clusteredPois
        )

        assertTrue("Expected closed loop starting and ending at origin", waypoints.first() == origin && waypoints.last() == origin)
        assertTrue("Expected at least 4 waypoints for an open loop", waypoints.size >= 4)
        assertTrue("Expected at least 1 selected scenic POI", selectedPois.isNotEmpty())
        val eastWestSpan = (waypoints.maxOf { it.lon } - waypoints.minOf { it.lon })
        val northSouthSpan = (waypoints.maxOf { it.lat } - waypoints.minOf { it.lat })
        assertTrue(
            "Expected wide open 2D loop, not a skinny spike (ew=$eastWestSpan, ns=$northSouthSpan)",
            eastWestSpan > 0.002 && abs(northSouthSpan) > 0.002
        )
    }
}
