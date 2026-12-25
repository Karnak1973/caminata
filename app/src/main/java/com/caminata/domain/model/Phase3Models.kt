package com.caminata.domain.model

import kotlin.math.floor

enum class PoiType(val displayName: String) {
    HIKING_ROUTE("Sendero"),
    PARK("Parque"),
    GREENWAY("Vía verde"),
    VIEWPOINT("Mirador"),
    WATER("Fuente");

    companion object {
        fun fromStored(value: String?): PoiType =
            entries.firstOrNull { it.name == value } ?: PARK
    }
}

enum class PoiSource {
    OVERPASS_CACHE,
    LOCAL_INDEX;

    companion object {
        fun fromStored(value: String?): PoiSource =
            entries.firstOrNull { it.name == value } ?: LOCAL_INDEX
    }
}

data class OfflineRegion(
    val regionId: String,
    val displayName: String,
    val minLat: Double,
    val minLon: Double,
    val maxLat: Double,
    val maxLon: Double,
    val pmtilesPath: String? = null,
    val graphhopperDir: String? = null,
    val demDir: String? = null,
    val sizeBytes: Long = 0L,
    val installedAtMs: Long = System.currentTimeMillis()
)

data class CachedRoutePoi(
    val poiId: String,
    val regionId: String? = null,
    val poiType: PoiType,
    val name: String,
    val lat: Double,
    val lon: Double,
    val latBucket: Int = toSpatialBucket(lat),
    val lonBucket: Int = toSpatialBucket(lon),
    val estDistanceM: Float? = null,
    val source: PoiSource = PoiSource.LOCAL_INDEX,
    val geometryGeoJson: String? = null,
    val cachedAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long? = null
) {
    companion object {
        /** ~1.1 km latitude grid bucket for fast SQLite spatial range queries without R*Tree. */
        fun toSpatialBucket(coordDeg: Double): Int = floor(coordDeg * 100.0).toInt()
    }
}

data class PdrPoint(
    val relXM: Float,
    val relYM: Float,
    val headingDeg: Float
)

data class ImuSample(
    val timestampMs: Long,
    val ax: Float,
    val ay: Float,
    val az: Float,
    val gx: Float,
    val gy: Float,
    val gz: Float,
    val mx: Float,
    val my: Float,
    val mz: Float
)

data class ModeEtaEstimate(
    val mode: WalkMode,
    val durationSec: Int,
    val avgSpeedMps: Float,
    val usedLearnedWeights: Boolean
) {
    val durationMinutes: Int
        get() = ((durationSec + 30) / 60).coerceAtLeast(1)
}

data class MultiModeEtaComparison(
    val distanceM: Float,
    val elevationGainM: Float,
    val elevationLossM: Float,
    val maxGradePercent: Float,
    val relaxSlopeWarning: Boolean,
    val workoutEta: ModeEtaEstimate,
    val weightLossEta: ModeEtaEstimate,
    val relaxEta: ModeEtaEstimate
)

data class PlannedRoute(
    val name: String,
    val coordinates: List<LatLon>,
    val distanceM: Float,
    val highlightedPois: List<CachedRoutePoi> = emptyList(),
    val etaComparison: MultiModeEtaComparison? = null,
    val avoidedMainRoads: Boolean = true,
    val isStreetRouted: Boolean = false
)
