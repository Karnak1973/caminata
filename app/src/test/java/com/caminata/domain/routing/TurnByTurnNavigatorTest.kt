package com.caminata.domain.routing

import com.caminata.domain.model.LatLon
import com.caminata.domain.model.PlannedRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnByTurnNavigatorTest {

    private val degPerMeterLat = 1.0 / 111_194.9
    private val degPerMeterLonMadrid = 1.0 / (111_194.9 * kotlin.math.cos(Math.toRadians(40.4150)))

    @Test
    fun lShapedRouteDetectsRightTurnAndEmitsTwoStageSpanishPrompts() {
        val start = LatLon(40.4150, -3.6880)
        // 150 m north -> sharp 90 deg right -> 150 m east
        val coords = listOf(
            start,
            LatLon(start.lat + 50.0 * degPerMeterLat, start.lon),
            LatLon(start.lat + 100.0 * degPerMeterLat, start.lon),
            LatLon(start.lat + 150.0 * degPerMeterLat, start.lon), // corner idx 3
            LatLon(start.lat + 150.0 * degPerMeterLat, start.lon + 50.0 * degPerMeterLonMadrid),
            LatLon(start.lat + 150.0 * degPerMeterLat, start.lon + 100.0 * degPerMeterLonMadrid),
            LatLon(start.lat + 150.0 * degPerMeterLat, start.lon + 150.0 * degPerMeterLonMadrid)
        )
        val turns = TurnByTurnNavigator.extractTurns(coords)
        assertEquals(2, turns.size) // RIGHT + ARRIVE
        assertEquals(TurnDirection.RIGHT, turns.first().direction)

        val nav = TurnByTurnNavigator()
        nav.startRoute(PlannedRoute("Ruta L", coords, 300f, isStreetRouted = true))

        // 40 m before the corner -> approach cue
        val evApproach = nav.evaluate(
            LatLon(start.lat + 110.0 * degPerMeterLat, start.lon),
            timestampMs = 10_000L,
            ttsEnabled = true
        )
        assertNotNull(evApproach?.cue)
        assertTrue(
            "Expected 'En 40 metros, gira a la derecha', got: ${evApproach?.cue?.message}",
            evApproach!!.cue!!.message.contains("gira a la derecha") && evApproach.cue!!.message.contains("40 metros")
        )

        // 12 m before the corner -> immediate cue
        val evNow = nav.evaluate(
            LatLon(start.lat + 138.0 * degPerMeterLat, start.lon),
            timestampMs = 20_000L,
            ttsEnabled = true
        )
        assertNotNull(evNow?.cue)
        assertTrue(
            "Expected 'Ahora, gira a la derecha', got: ${evNow?.cue?.message}",
            evNow!!.cue!!.message.startsWith("Ahora")
        )
    }

    @Test
    fun circularLoopDoesNotTriggerPrematureArrivalAtStart() {
        val origin = LatLon(40.4150, -3.6880)
        val coords = listOf(
            origin,
            LatLon(origin.lat + 120.0 * degPerMeterLat, origin.lon),
            LatLon(origin.lat + 120.0 * degPerMeterLat, origin.lon + 120.0 * degPerMeterLonMadrid),
            LatLon(origin.lat, origin.lon + 120.0 * degPerMeterLonMadrid),
            origin
        )
        val nav = TurnByTurnNavigator()
        nav.startRoute(PlannedRoute("Circular", coords, 480f, isStreetRouted = true))

        val ev = nav.evaluate(origin, timestampMs = 1_000L, ttsEnabled = true)
        assertFalse("Circular loop must not declare arrival at start", ev!!.progress.arrived)
    }

    @Test
    fun offRouteTriggersAlertAndRecoversWhenBackOnPath() {
        val start = LatLon(40.4150, -3.6880)
        val coords = listOf(
            start,
            LatLon(start.lat + 200.0 * degPerMeterLat, start.lon)
        )
        val nav = TurnByTurnNavigator()
        nav.startRoute(PlannedRoute("Recta", coords, 200f, isStreetRouted = true))

        // Walk 55 m east off-route (2 confirmation samples)
        val offPt = LatLon(start.lat + 60.0 * degPerMeterLat, start.lon + 55.0 * degPerMeterLonMadrid)
        nav.evaluate(offPt, 1_000L, true)
        val evOff = nav.evaluate(offPt, 3_000L, true)
        assertTrue(evOff!!.progress.isOffRoute)
        assertTrue(evOff.cue!!.message.contains("salido de la ruta"))

        // Return to path
        val backPt = LatLon(start.lat + 65.0 * degPerMeterLat, start.lon)
        val evBack = nav.evaluate(backPt, 8_000L, true)
        assertFalse(evBack!!.progress.isOffRoute)
        assertEquals("De vuelta en la ruta.", evBack.cue?.message)
    }
}
