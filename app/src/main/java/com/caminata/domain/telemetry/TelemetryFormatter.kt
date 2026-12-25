package com.caminata.domain.telemetry

import java.util.Locale
import kotlin.math.roundToInt

object TelemetryFormatter {
    fun formatDuration(totalSec: Int): String {
        val safe = totalSec.coerceAtLeast(0)
        val hours = safe / 3600
        val minutes = (safe % 3600) / 60
        val seconds = safe % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun formatDistanceKm(meters: Float): String =
        String.format(Locale.US, "%.2f", (meters / 1000f).coerceAtLeast(0f))

    fun formatPace(paceSecPerKm: Float?): String {
        if (paceSecPerKm == null || paceSecPerKm.isNaN() || paceSecPerKm.isInfinite()) return "--:--"
        val clamped = paceSecPerKm.roundToInt().coerceIn(60, 3599)
        return String.format(Locale.US, "%d:%02d", clamped / 60, clamped % 60)
    }
}
