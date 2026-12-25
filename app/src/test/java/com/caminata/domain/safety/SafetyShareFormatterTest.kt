package com.caminata.domain.safety

import com.caminata.domain.model.LatLon
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyShareFormatterTest {

    @Test
    fun buildsEmergencyMessageWithCoordinatesAltitudeAndMapLinks() {
        val msg = SafetyShareFormatter.buildMessage(
            latLon = LatLon(40.41502, -3.68801),
            accuracyM = 6.2f,
            altitudeM = 652f,
            isEmergency = true,
            activeDistanceM = 3420f,
            activeDurationSec = 2400
        )
        assertTrue(msg.contains("SOS"))
        assertTrue(msg.contains("40.41502, -3.68801"))
        assertTrue(msg.contains("±6 m"))
        assertTrue(msg.contains("652 m"))
        assertTrue(msg.contains("maps.google.com/?q=40.41502,-3.68801"))
        assertTrue(msg.contains("openstreetmap.org"))
    }

    @Test
    fun buildsRoutineCheckInMessage() {
        val msg = SafetyShareFormatter.buildMessage(
            latLon = LatLon(40.4150, -3.6880),
            isEmergency = false
        )
        assertTrue(msg.contains("Check-in desde Caminata"))
        assertTrue(msg.contains("40.41500, -3.68800"))
    }
}
