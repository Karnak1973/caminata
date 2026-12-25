package com.caminata.domain.routing

import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

interface ElevationProvider {
    fun elevationAt(lat: Double, lon: Double): Double?
}

object NoOpElevationProvider : ElevationProvider {
    override fun elevationAt(lat: Double, lon: Double): Double? = null
}

/**
 * Binary reader for SRTM / Copernicus DEM `.hgt` tiles (1-arcsec 3601x3601 or 3-arcsec 1201x1201)
 * with bilinear interpolation and zero external dependencies.
 */
class SrtmHgtElevationProvider(
    private val demDir: File
) : ElevationProvider {

    override fun elevationAt(lat: Double, lon: Double): Double? {
        val baseLat = floor(lat).toInt()
        val baseLon = floor(lon).toInt()
        val file = File(demDir, tileFileName(baseLat, baseLon))
        if (!file.exists() || !file.canRead()) return null

        val gridSize = when (file.length()) {
            (3601L * 3601L * 2L) -> 3601
            (1201L * 1201L * 2L) -> 1201
            else -> return null
        }

        val fracLat = (lat - baseLat).coerceIn(0.0, 1.0)
        val fracLon = (lon - baseLon).coerceIn(0.0, 1.0)
        val rowF = (1.0 - fracLat) * (gridSize - 1)
        val colF = fracLon * (gridSize - 1)

        val row0 = rowF.toInt().coerceIn(0, gridSize - 2)
        val col0 = colF.toInt().coerceIn(0, gridSize - 2)
        val dr = rowF - row0
        val dc = colF - col0

        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val e00 = readSample(raf, gridSize, row0, col0) ?: return null
                val e01 = readSample(raf, gridSize, row0, col0 + 1) ?: return null
                val e10 = readSample(raf, gridSize, row0 + 1, col0) ?: return null
                val e11 = readSample(raf, gridSize, row0 + 1, col0 + 1) ?: return null

                val top = e00 * (1.0 - dc) + e01 * dc
                val bottom = e10 * (1.0 - dc) + e11 * dc
                top * (1.0 - dr) + bottom * dr
            }
        }.getOrNull()
    }

    private fun readSample(raf: RandomAccessFile, gridSize: Int, row: Int, col: Int): Double? {
        val offset = ((row.toLong() * gridSize) + col.toLong()) * 2L
        raf.seek(offset)
        val value = raf.readShort().toInt()
        return if (value == VOID_VALUE) null else value.toDouble()
    }

    companion object {
        const val VOID_VALUE = -32768

        fun tileFileName(baseLat: Int, baseLon: Int): String {
            val ns = if (baseLat >= 0) "N" else "S"
            val ew = if (baseLon >= 0) "E" else "W"
            return String.format(Locale.US, "%s%02d%s%03d.hgt", ns, abs(baseLat), ew, abs(baseLon))
        }

        /** Pure JVM bilinear sampler over an in-memory `.hgt` buffer (used in unit tests). */
        fun sampleHgtBytes(
            bytes: ByteArray,
            gridSize: Int,
            fracLat: Double,
            fracLon: Double
        ): Double? {
            if (bytes.size < gridSize * gridSize * 2 || gridSize < 2) return null
            val rowF = (1.0 - fracLat.coerceIn(0.0, 1.0)) * (gridSize - 1)
            val colF = fracLon.coerceIn(0.0, 1.0) * (gridSize - 1)
            val r0 = rowF.toInt().coerceIn(0, gridSize - 2)
            val c0 = colF.toInt().coerceIn(0, gridSize - 2)
            val dr = rowF - r0
            val dc = colF - c0

            fun readAt(r: Int, c: Int): Double? {
                val idx = (r * gridSize + c) * 2
                val hi = bytes[idx].toInt()
                val lo = bytes[idx + 1].toInt() and 0xFF
                val v = ((hi shl 8) or lo).toShort().toInt()
                return if (v == VOID_VALUE) null else v.toDouble()
            }

            val e00 = readAt(r0, c0) ?: return null
            val e01 = readAt(r0, c0 + 1) ?: return null
            val e10 = readAt(r0 + 1, c0) ?: return null
            val e11 = readAt(r0 + 1, c0 + 1) ?: return null

            val top = e00 * (1.0 - dc) + e01 * dc
            val bottom = e10 * (1.0 - dc) + e11 * dc
            return top * (1.0 - dr) + bottom * dr
        }
    }
}
