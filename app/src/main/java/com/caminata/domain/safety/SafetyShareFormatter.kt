package com.caminata.domain.safety

import com.caminata.domain.model.LatLon
import com.caminata.domain.telemetry.TelemetryFormatter
import java.util.Locale

/**
 * Builds concise Spanish safety check-in or emergency messages containing exact coordinates,
 * accuracy, altitude, optional active walk progress, and direct Google Maps / OSM links.
 */
object SafetyShareFormatter {

    fun buildMessage(
        latLon: LatLon,
        accuracyM: Float? = null,
        altitudeM: Float? = null,
        isEmergency: Boolean = false,
        activeDistanceM: Float? = null,
        activeDurationSec: Int? = null
    ): String {
        val latStr = String.format(Locale.US, "%.5f", latLon.lat)
        val lonStr = String.format(Locale.US, "%.5f", latLon.lon)

        val header = if (isEmergency) {
            "SOS · Necesito ayuda. Esta es mi ubicación actual (Caminata):"
        } else {
            "Check-in desde Caminata. Esta es mi ubicación actual:"
        }

        return buildString {
            appendLine(header)
            append("Coordenadas: $latStr, $lonStr")
            accuracyM?.let { append(" (±${it.toInt()} m)") }
            appendLine()
            altitudeM?.let { appendLine("Altitud: ${it.toInt()} m") }
            if (activeDistanceM != null && activeDistanceM >= 50f && activeDurationSec != null && activeDurationSec > 0) {
                appendLine(
                    "Sesión actual: ${TelemetryFormatter.formatDistanceKm(activeDistanceM)} km en ${
                        TelemetryFormatter.formatDuration(activeDurationSec)
                    }"
                )
            }
            appendLine("Google Maps: https://maps.google.com/?q=$latStr,$lonStr")
            append("OpenStreetMap: https://www.openstreetmap.org/?mlat=$latStr&mlon=$lonStr#map=16/$latStr/$lonStr")
        }
    }
}
