package com.caminata.data.remote

import com.caminata.domain.model.CachedRoutePoi
import com.caminata.domain.model.PoiSource
import com.caminata.domain.model.PoiType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Opportunistic Overpass API (OpenStreetMap) client for the "Rutas cercanas interesantes" check.
 * Uses a strict 8-second timeout and caches results locally in Room for 30 days.
 */
@Singleton
class OverpassApiClient @Inject constructor() {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    suspend fun fetchNearbyPois(
        lat: Double,
        lon: Double,
        radiusMeters: Int = 3_500
    ): Result<List<CachedRoutePoi>> = withContext(Dispatchers.IO) {
        runCatching {
            val r = radiusMeters.coerceIn(500, 10_000)
            val query = """
                [out:json][timeout:8];
                (
                  node["tourism"="viewpoint"](around:$r,$lat,$lon);
                  node["amenity"="drinking_water"](around:$r,$lat,$lon);
                  way["leisure"="park"]["name"](around:$r,$lat,$lon);
                  relation["route"~"foot|hiking"](around:$r,$lat,$lon);
                );
                out center 60;
            """.trimIndent()

            val body = FormBody.Builder().add("data", query).build()
            val request = Request.Builder()
                .url(OVERPASS_URL)
                .header("User-Agent", "CaminataAndroid/0.3 (local-first walking app)")
                .post(body)
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Overpass HTTP ${response.code}")
                }
                val payload = response.body?.string() ?: error("Respuesta vacía de Overpass")
                parseResponse(payload)
            }
        }
    }

    private fun parseResponse(jsonText: String): List<CachedRoutePoi> {
        val root = JSONObject(jsonText)
        val elements = root.optJSONArray("elements") ?: return emptyList()
        val now = System.currentTimeMillis()
        val expires = now + THIRTY_DAYS_MS
        val results = mutableListOf<CachedRoutePoi>()

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            val type = el.optString("type")
            val id = el.optLong("id")
            val tags = el.optJSONObject("tags") ?: continue

            val center = el.optJSONObject("center")
            val lat = when {
                el.has("lat") -> el.optDouble("lat")
                center != null -> center.optDouble("lat")
                else -> continue
            }
            val lon = when {
                el.has("lon") -> el.optDouble("lon")
                center != null -> center.optDouble("lon")
                else -> continue
            }
            if (lat.isNaN() || lon.isNaN()) continue

            val poiType = when {
                tags.optString("route") in setOf("foot", "hiking") -> PoiType.HIKING_ROUTE
                tags.optString("leisure") == "park" -> PoiType.PARK
                tags.optString("tourism") == "viewpoint" -> PoiType.VIEWPOINT
                tags.optString("amenity") == "drinking_water" -> PoiType.WATER
                else -> PoiType.GREENWAY
            }
            val name = tags.optString("name").ifBlank { poiType.displayName }

            results.add(
                CachedRoutePoi(
                    poiId = "osm_${type}_$id",
                    poiType = poiType,
                    name = name,
                    lat = lat,
                    lon = lon,
                    source = PoiSource.OVERPASS_CACHE,
                    cachedAtMs = now,
                    expiresAtMs = expires
                )
            )
        }
        return results
    }

    companion object {
        private const val OVERPASS_URL = "https://overpass-api.de/api/interpreter"
        private const val THIRTY_DAYS_MS = 30L * 24L * 60L * 60L * 1000L
    }
}
