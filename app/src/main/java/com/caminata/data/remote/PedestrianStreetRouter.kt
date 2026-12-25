package com.caminata.data.remote

import android.content.Context
import com.caminata.domain.model.LatLon
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class StreetRouteResult(
    val coordinates: List<LatLon>,
    val distanceM: Float,
    val fromCache: Boolean = false
)

/**
 * Free, zero-API-key OpenStreetMap pedestrian street/footpath router backed by FOSSGIS OSRM
 * (`routing.openstreetmap.de/routed-foot`). Caches successful routes on disk (up to 20 entries)
 * so repeated loops keep working offline.
 */
@Singleton
class PedestrianStreetRouter @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private val cacheDir: File
        get() = File(context.noBackupFilesDir, "routes_cache").apply { mkdirs() }

    suspend fun routePedestrianLoop(waypoints: List<LatLon>): Result<StreetRouteResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(waypoints.size >= 2) { "Se necesitan al menos 2 puntos para trazar la ruta." }
                val coordsSegment = waypoints.joinToString(";") { pt ->
                    String.format(Locale.US, "%.6f,%.6f", pt.lon, pt.lat)
                }
                val cacheFile = File(cacheDir, "${hashKey(coordsSegment)}.json")
                if (cacheFile.exists() && cacheFile.length() > 0L) {
                    val cachedPayload = cacheFile.readText()
                    val parsed = parseOsrmGeoJson(cachedPayload)
                    cacheFile.setLastModified(System.currentTimeMillis())
                    return@runCatching parsed.copy(fromCache = true)
                }

                val url = "$OSRM_FOOT_BASE_URL/$coordsSegment?overview=full&geometries=geojson&continue_straight=true"
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .get()
                    .build()

                val payload = client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        error("Router OSM HTTP ${response.code}")
                    }
                    response.body?.string() ?: error("Respuesta vacía del router OSM")
                }

                val parsed = parseOsrmGeoJson(payload)
                runCatching {
                    cacheFile.writeText(payload)
                    pruneCache(maxEntries = MAX_CACHE_ENTRIES)
                }
                parsed
            }
        }

    private fun pruneCache(maxEntries: Int) {
        val files = cacheDir.listFiles()?.filter { it.isFile && it.extension == "json" }.orEmpty()
        if (files.size <= maxEntries) return
        files.sortedBy { it.lastModified() }
            .take(files.size - maxEntries)
            .forEach { runCatching { it.delete() } }
    }

    private fun hashKey(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val OSRM_FOOT_BASE_URL = "https://routing.openstreetmap.de/routed-foot/route/v1/foot"
        private const val USER_AGENT = "CaminataAndroid/0.3 (local-first walking app)"
        private const val MAX_CACHE_ENTRIES = 20

        private val CODE_REGEX = Regex("\"code\"\\s*:\\s*\"([^\"]+)\"")
        private val DISTANCE_REGEX = Regex("\"distance\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?)")
        private val COORDS_BLOCK_REGEX = Regex("\"coordinates\"\\s*:\\s*\\[(.*?\\]\\s*)\\]", setOf(RegexOption.DOT_MATCHES_ALL))
        private val COORD_PAIR_REGEX = Regex("\\[\\s*(-?\\d+(?:\\.\\d+)?)\\s*,\\s*(-?\\d+(?:\\.\\d+)?)\\s*\\]")

        fun parseOsrmGeoJson(jsonText: String): StreetRouteResult {
            val code = CODE_REGEX.find(jsonText)?.groupValues?.get(1)
            if (code != "Ok") {
                error("No se pudo trazar la ruta peatonal (${code ?: "desconocido"})")
            }
            val routesStart = jsonText.indexOf("\"routes\"")
            if (routesStart < 0) error("Sin rutas en la respuesta")
            val routesSlice = jsonText.substring(routesStart)

            val geomStart = routesSlice.indexOf("\"geometry\"")
            if (geomStart < 0) error("Geometría ausente")
            val geomSlice = routesSlice.substring(geomStart)

            val coordsBlockMatch = COORDS_BLOCK_REGEX.find(geomSlice) ?: error("Coordenadas ausentes")
            val coordsText = coordsBlockMatch.groupValues[1]
            val coordinates = COORD_PAIR_REGEX.findAll(coordsText).mapNotNull { match ->
                val lon = match.groupValues[1].toDoubleOrNull()
                val lat = match.groupValues[2].toDoubleOrNull()
                if (lat != null && lon != null && !lat.isNaN() && !lon.isNaN()) {
                    LatLon(lat, lon)
                } else {
                    null
                }
            }.toList()

            if (coordinates.size < 2) {
                error("Ruta peatonal insuficiente")
            }

            // Prefer route-level distance after geometry when present, else sum leg distances before geometry.
            val afterGeometrySlice = routesSlice.substring((geomStart + coordsBlockMatch.range.last + 1).coerceAtMost(routesSlice.length))
            val distanceM = DISTANCE_REGEX.findAll(routesSlice.substring(0, geomStart.coerceAtLeast(0)))
                .mapNotNull { it.groupValues[1].toFloatOrNull() }
                .sum()
                .takeIf { it > 0f }
                ?: DISTANCE_REGEX.find(afterGeometrySlice)?.groupValues?.get(1)?.toFloatOrNull()
                ?: 0f

            return StreetRouteResult(
                coordinates = coordinates,
                distanceM = distanceM,
                fromCache = false
            )
        }
    }
}
