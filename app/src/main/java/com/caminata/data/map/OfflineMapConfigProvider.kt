package com.caminata.data.map

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Provides MapLibre style specs (JSON or HTTPS style URI) using:
 * 1) A user-imported local .pmtiles file (`pmtiles://file://...`) for 100% offline vector maps.
 * 2) Zero-API-key OpenFreeMap vector styles (Liberty light / Dark dark) when no .pmtiles file
 *    is installed, automatically cached by MapLibre's local ambient SQLite cache.
 * 3) A strictly offline solid-color fallback style if the style fails to load offline.
 */
@Singleton
class OfflineMapConfigProvider @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val mapsDir: File
        get() = File(context.noBackupFilesDir, "maps").apply { mkdirs() }

    fun loadFallbackStyleJson(darkTheme: Boolean = false): String {
        val base = context.assets.open(FALLBACK_ASSET_NAME).bufferedReader().use { it.readText() }
        return if (darkTheme) base.replace("#EEF2EB", "#161D17") else base
    }

    fun buildStyleJson(pmtilesPath: String?, darkTheme: Boolean = false): String {
        val validArchive = pmtilesPath
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it) }
            ?.takeIf { it.exists() && it.canRead() && it.length() > 0L }
        return buildStyleJsonForUri(validArchive?.toURI()?.toString(), darkTheme)
    }

    suspend fun importPmTilesFromUri(uri: Uri): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val target = File(mapsDir, "region.pmtiles")
            val temp = File(mapsDir, "region.pmtiles.tmp")
            val input = context.contentResolver.openInputStream(uri)
                ?: error("No se pudo abrir el archivo .pmtiles seleccionado.")
            input.use { src ->
                FileOutputStream(temp).use { dst ->
                    src.copyTo(dst)
                }
            }
            if (temp.length() == 0L) {
                temp.delete()
                error("El archivo seleccionado está vacío.")
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            target
        }
    }

    suspend fun clearImportedPmTiles() = withContext(Dispatchers.IO) {
        val target = File(mapsDir, "region.pmtiles")
        if (target.exists()) target.delete()
    }

    companion object {
        const val FALLBACK_ASSET_NAME = "map_style_offline_fallback.json"
        const val OPENFREEMAP_LIGHT_STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
        const val OPENFREEMAP_DARK_STYLE_URL = "https://tiles.openfreemap.org/styles/dark"

        fun buildStyleJsonForUri(pmtilesFileUri: String?, darkTheme: Boolean = false): String {
            if (pmtilesFileUri.isNullOrBlank()) {
                return buildOnlineStreetStyleSpec(darkTheme)
            }
            return buildPmTilesStyleJson(pmtilesFileUri, darkTheme)
        }

        fun buildOnlineStreetStyleSpec(darkTheme: Boolean = false): String =
            if (darkTheme) OPENFREEMAP_DARK_STYLE_URL else OPENFREEMAP_LIGHT_STYLE_URL

        fun buildPmTilesStyleJson(fileUri: String, darkTheme: Boolean = false): String {
            val escapedUrl = "pmtiles://$fileUri"
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")

            val bg = if (darkTheme) "#161D17" else "#EEF2EB"
            val park = if (darkTheme) "#1F3B22" else "#CFE5C4"
            val green = if (darkTheme) "#1A2B1C" else "#DFECDA"
            val water = if (darkTheme) "#1B3A52" else "#A7CEE8"
            val building = if (darkTheme) "#242E26" else "#D7DDD4"
            val road = if (darkTheme) "#3D493F" else "#FFFFFF"

            // Clean vector style targeting OpenMapTiles / Protomaps common layers while remaining safe
            // if an archive contains only a subset of layers.
            return """
                {
                  "version": 8,
                  "name": "Caminata PMTiles Local",
                  "sources": {
                    "local_pmtiles": {
                      "type": "vector",
                      "url": "$escapedUrl"
                    }
                  },
                  "layers": [
                    {
                      "id": "background",
                      "type": "background",
                      "paint": { "background-color": "$bg" }
                    },
                    {
                      "id": "landuse-park",
                      "type": "fill",
                      "source": "local_pmtiles",
                      "source-layer": "park",
                      "paint": { "fill-color": "$park", "fill-opacity": 0.7 }
                    },
                    {
                      "id": "landuse-green",
                      "type": "fill",
                      "source": "local_pmtiles",
                      "source-layer": "landuse",
                      "paint": { "fill-color": "$green", "fill-opacity": 0.55 }
                    },
                    {
                      "id": "water",
                      "type": "fill",
                      "source": "local_pmtiles",
                      "source-layer": "water",
                      "paint": { "fill-color": "$water" }
                    },
                    {
                      "id": "buildings",
                      "type": "fill",
                      "source": "local_pmtiles",
                      "source-layer": "building",
                      "minzoom": 13,
                      "paint": { "fill-color": "$building", "fill-opacity": 0.8 }
                    },
                    {
                      "id": "roads",
                      "type": "line",
                      "source": "local_pmtiles",
                      "source-layer": "transportation",
                      "paint": {
                        "line-color": "$road",
                        "line-width": 2.2
                      }
                    },
                    {
                      "id": "roads-pm",
                      "type": "line",
                      "source": "local_pmtiles",
                      "source-layer": "roads",
                      "paint": {
                        "line-color": "$road",
                        "line-width": 2.0
                      }
                    }
                  ]
                }
            """.trimIndent()
        }
    }
}
