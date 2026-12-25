package com.caminata.domain.gpx

import com.caminata.domain.model.LatLon
import com.caminata.domain.model.WalkSessionDetail
import com.caminata.domain.routing.ElevationProvider
import com.caminata.domain.routing.NoOpElevationProvider
import com.caminata.domain.routing.PersonalizedEtaEstimator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class GpxPoint(
    val lat: Double,
    val lon: Double,
    val elevationM: Double? = null
)

data class GpxImportResult(
    val name: String,
    val points: List<GpxPoint>
) {
    val coordinates: List<LatLon>
        get() = points.map { LatLon(it.lat, it.lon) }
}

/**
 * Pure Kotlin GPX 1.1 codec for 100% offline export and import (Wikiloc, Garmin, Strava, etc.).
 */
object GpxCodec {

    private val NAME_REGEX = Regex("<name>(.*?)</name>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val TRKPT_REGEX = Regex("<trkpt\\b([^>]*)>(.*?)</trkpt>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val TRKPT_SELF_REGEX = Regex("<trkpt\\b([^>]*)/>", setOf(RegexOption.IGNORE_CASE))
    private val RTEPT_REGEX = Regex("<rtept\\b([^>]*)>(.*?)</rtept>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val RTEPT_SELF_REGEX = Regex("<rtept\\b([^>]*)/>", setOf(RegexOption.IGNORE_CASE))
    private val WPT_REGEX = Regex("<wpt\\b([^>]*)>(.*?)</wpt>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val LAT_REGEX = Regex("\\blat\\s*=\\s*[\"'](-?\\d+(?:\\.\\d+)?)[\"']", RegexOption.IGNORE_CASE)
    private val LON_REGEX = Regex("\\blon\\s*=\\s*[\"'](-?\\d+(?:\\.\\d+)?)[\"']", RegexOption.IGNORE_CASE)
    private val ELE_REGEX = Regex("<ele>\\s*(-?\\d+(?:\\.\\d+)?)\\s*</ele>", RegexOption.IGNORE_CASE)

    fun exportToGpx(detail: WalkSessionDetail): String {
        val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val title = escapeXml("Caminata · ${detail.session.mode.displayName}")
        val startIso = isoFormat.format(Date(detail.session.startTimeMs))
        val validPoints = detail.trackPoints.filter {
            !it.rejectedOutlier && it.lat != null && it.lon != null
        }

        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<gpx version="1.1" creator="Caminata Android" xmlns="http://www.topografix.com/GPX/1/1">""")
        sb.appendLine("  <metadata>")
        sb.appendLine("    <name>$title</name>")
        sb.appendLine("    <time>$startIso</time>")
        sb.appendLine("  </metadata>")
        sb.appendLine("  <trk>")
        sb.appendLine("    <name>$title</name>")
        sb.appendLine("    <trkseg>")
        for (pt in validPoints) {
            val latStr = String.format(Locale.US, "%.7f", pt.lat)
            val lonStr = String.format(Locale.US, "%.7f", pt.lon)
            sb.appendLine("""      <trkpt lat="$latStr" lon="$lonStr">""")
            pt.altitudeM?.let { alt ->
                sb.appendLine("        <ele>${String.format(Locale.US, "%.1f", alt)}</ele>")
            }
            sb.appendLine("        <time>${isoFormat.format(Date(pt.timestampMs))}</time>")
            sb.appendLine("      </trkpt>")
        }
        sb.appendLine("    </trkseg>")
        sb.appendLine("  </trk>")
        sb.appendLine("</gpx>")
        return sb.toString()
    }

    fun parseGpx(xmlText: String): GpxImportResult {
        val rawName = NAME_REGEX.find(xmlText)?.groupValues?.get(1)?.trim()
        val name = rawName?.let { unescapeXml(it) }?.ifBlank { null } ?: "Ruta GPX importada"

        val points = extractPoints(xmlText, TRKPT_REGEX, TRKPT_SELF_REGEX)
            .ifEmpty { extractPoints(xmlText, RTEPT_REGEX, RTEPT_SELF_REGEX) }
            .ifEmpty { extractPoints(xmlText, WPT_REGEX, null) }

        require(points.size >= 2) { "El archivo GPX no contiene suficientes coordenadas válidas." }
        return GpxImportResult(name = name, points = points)
    }

    fun buildElevationProvider(
        points: List<GpxPoint>,
        fallback: ElevationProvider = NoOpElevationProvider
    ): ElevationProvider {
        val withEle = points.filter { it.elevationM != null }
        if (withEle.isEmpty()) return fallback
        return object : ElevationProvider {
            override fun elevationAt(lat: Double, lon: Double): Double? {
                var bestDist = Double.POSITIVE_INFINITY
                var bestEle: Double? = null
                for (pt in withEle) {
                    val d = PersonalizedEtaEstimator.haversineMeters(lat, lon, pt.lat, pt.lon)
                    if (d < bestDist) {
                        bestDist = d
                        bestEle = pt.elevationM
                    }
                }
                return if (bestDist <= 80.0) bestEle else fallback.elevationAt(lat, lon)
            }
        }
    }

    private fun extractPoints(
        xml: String,
        bodyRegex: Regex,
        selfClosingRegex: Regex?
    ): List<GpxPoint> {
        val list = bodyRegex.findAll(xml).mapNotNull { match ->
            val attrs = match.groupValues[1]
            val body = match.groupValues[2]
            val lat = LAT_REGEX.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = LON_REGEX.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: return@mapNotNull null
            val ele = ELE_REGEX.find(body)?.groupValues?.get(1)?.toDoubleOrNull()
            GpxPoint(lat, lon, ele)
        }.toList()
        if (list.isNotEmpty() || selfClosingRegex == null) return list

        return selfClosingRegex.findAll(xml).mapNotNull { match ->
            val attrs = match.groupValues[1]
            val lat = LAT_REGEX.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = LON_REGEX.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: return@mapNotNull null
            GpxPoint(lat, lon, null)
        }.toList()
    }

    private fun escapeXml(input: String): String = input
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun unescapeXml(input: String): String = input
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")
}
