package com.caminata.domain.ar

import com.caminata.domain.model.LatLon
import com.caminata.domain.model.PlannedRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ArOverlayProjectorTest {

    private val origin = LatLon(40.4150, -3.6880)

    @Test
    fun targetDirectlyNorthProjectsToHorizontalCenter() {
        val north = ArTarget("n1", "Parque Norte", ArTargetCategory.PARK, LatLon(40.4180, -3.6880))
        val res = ArOverlayProjector.project(
            userLocation = origin,
            cameraAzimuthDeg = 0.0,
            cameraPitchDeg = 0.0,
            targets = listOf(north)
        )
        assertEquals(1, res.visibleMarkers.size)
        assertEquals(0.5f, res.visibleMarkers.first().screenX, 0.03f)
        assertTrue(res.visibleMarkers.first().distanceM in 300f..380f)
    }

    @Test
    fun azimuthWrapAroundWorksAcrossNorth() {
        val slightEast = ArTarget("e1", "Mirador", ArTargetCategory.VIEWPOINT, LatLon(40.4180, -3.6877))
        val res = ArOverlayProjector.project(
            userLocation = origin,
            cameraAzimuthDeg = 355.0,
            cameraPitchDeg = 0.0,
            targets = listOf(slightEast)
        )
        assertEquals(1, res.visibleMarkers.size)
        assertTrue("Expected slight right-of-center x > 0.5", res.visibleMarkers.first().screenX > 0.52f)
    }

    @Test
    fun offscreenTargetProducesRightOrLeftTurnHint() {
        val east = ArTarget("e1", "Estanque", ArTargetCategory.PARK, LatLon(40.4150, -3.6840))
        val res = ArOverlayProjector.project(
            userLocation = origin,
            cameraAzimuthDeg = 0.0,
            cameraPitchDeg = 0.0,
            targets = listOf(east)
        )
        assertTrue(res.visibleMarkers.isEmpty())
        assertNotNull(res.offscreenHint)
        assertTrue("East when facing north should point right", res.offscreenHint!!.turnRight)
    }

    @Test
    fun declutterSeparatesOverlappingMarkersVertically() {
        val t1 = ArTarget("p1", "Parque 1", ArTargetCategory.PARK, LatLon(40.4170, -3.6880))
        val t2 = ArTarget("p2", "Parque 2", ArTargetCategory.VIEWPOINT, LatLon(40.4171, -3.6880))
        val res = ArOverlayProjector.project(
            userLocation = origin,
            cameraAzimuthDeg = 0.0,
            cameraPitchDeg = 0.0,
            targets = listOf(t1, t2)
        )
        assertEquals(2, res.visibleMarkers.size)
        val dy = abs(res.visibleMarkers[0].screenY - res.visibleMarkers[1].screenY)
        assertTrue("Expected vertical separation >= 0.10, got $dy", dy >= 0.10f)
    }

    @Test
    fun extractRouteTargetsReturnsUpcomingWaypoints() {
        val route = PlannedRoute(
            name = "Ruta prueba",
            coordinates = listOf(
                origin,
                LatLon(40.4155, -3.6880),
                LatLon(40.4162, -3.6880),
                LatLon(40.4190, -3.6880),
                LatLon(40.4220, -3.6880)
            ),
            distanceM = 780f,
            isStreetRouted = true
        )
        val targets = ArOverlayProjector.extractRouteTargets(origin, route)
        assertTrue("Expected at least 2 route waypoints, got ${targets.size}", targets.size >= 2)
        assertEquals("Siguiente tramo", targets.first().title)
        assertEquals("Meta de ruta", targets.last().title)
    }
}
