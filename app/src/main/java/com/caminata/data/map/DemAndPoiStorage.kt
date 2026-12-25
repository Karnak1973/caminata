package com.caminata.data.map

import android.content.Context
import android.net.Uri
import com.caminata.domain.model.CachedRoutePoi
import com.caminata.domain.model.PoiSource
import com.caminata.domain.model.PoiType
import com.caminata.domain.repository.GeoRepository
import com.caminata.domain.routing.SrtmHgtElevationProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages local SRTM `.hgt` DEM files and offline GeoJSON POI imports for Phase 3.
 */
@Singleton
class DemAndPoiStorage @Inject constructor(
    @ApplicationContext private val context: Context,
    private val geoRepository: GeoRepository
) {
    val demDir: File
        get() = File(context.noBackupFilesDir, "dem").apply { mkdirs() }

    val elevationProvider: SrtmHgtElevationProvider
        get() = SrtmHgtElevationProvider(demDir)

    fun installedDemCount(): Int =
        demDir.listFiles { f -> f.extension.equals("hgt", ignoreCase = true) }?.size ?: 0

    suspend fun importHgtFromUri(uri: Uri, targetFileName: String): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val safeName = targetFileName.ifBlank { "tile.hgt" }
                val dest = File(demDir, safeName)
                val input = context.contentResolver.openInputStream(uri)
                    ?: error("No se pudo abrir el archivo .hgt.")
                input.use { src ->
                    FileOutputStream(dest).use { dst -> src.copyTo(dst) }
                }
                dest
            }
        }

    suspend fun importPoisGeoJsonFromUri(uri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: error("No se pudo leer el archivo GeoJSON.")
            val root = JSONObject(text)
            val features = root.optJSONArray("features") ?: return@runCatching 0
            val now = System.currentTimeMillis()
            val list = mutableListOf<CachedRoutePoi>()

            for (i in 0 until features.length()) {
                val feat = features.optJSONObject(i) ?: continue
                val geom = feat.optJSONObject("geometry") ?: continue
                if (geom.optString("type") != "Point") continue
                val coords = geom.optJSONArray("coordinates") ?: continue
                if (coords.length() < 2) continue
                val lon = coords.optDouble(0)
                val lat = coords.optDouble(1)
                val props = feat.optJSONObject("properties")
                val name = props?.optString("name").orEmpty().ifBlank { "Punto de interés" }
                val typeRaw = props?.optString("type").orEmpty().uppercase()
                val poiType = PoiType.entries.firstOrNull { it.name == typeRaw } ?: PoiType.PARK

                list.add(
                    CachedRoutePoi(
                        poiId = "local_${lat}_${lon}_${i}",
                        poiType = poiType,
                        name = name,
                        lat = lat,
                        lon = lon,
                        source = PoiSource.LOCAL_INDEX,
                        cachedAtMs = now
                    )
                )
            }
            geoRepository.upsertCachedPois(list)
            list.size
        }
    }
}
