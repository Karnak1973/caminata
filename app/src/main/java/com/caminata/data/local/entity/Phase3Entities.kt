package com.caminata.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "offline_regions")
data class OfflineRegionEntity(
    @PrimaryKey
    @ColumnInfo(name = "region_id")
    val regionId: String,
    @ColumnInfo(name = "display_name")
    val displayName: String,
    @ColumnInfo(name = "min_lat")
    val minLat: Double,
    @ColumnInfo(name = "min_lon")
    val minLon: Double,
    @ColumnInfo(name = "max_lat")
    val maxLat: Double,
    @ColumnInfo(name = "max_lon")
    val maxLon: Double,
    @ColumnInfo(name = "pmtiles_path")
    val pmtilesPath: String? = null,
    @ColumnInfo(name = "graphhopper_dir")
    val graphhopperDir: String? = null,
    @ColumnInfo(name = "dem_dir")
    val demDir: String? = null,
    @ColumnInfo(name = "size_bytes")
    val sizeBytes: Long = 0L,
    @ColumnInfo(name = "installed_at_ms")
    val installedAtMs: Long
)

@Entity(
    tableName = "cached_routes_pois",
    foreignKeys = [
        ForeignKey(
            entity = OfflineRegionEntity::class,
            parentColumns = ["region_id"],
            childColumns = ["region_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(name = "idx_poi_spatial", value = ["lat_bucket", "lon_bucket", "poi_type"]),
        Index(value = ["region_id"])
    ]
)
data class CachedRoutePoiEntity(
    @PrimaryKey
    @ColumnInfo(name = "poi_id")
    val poiId: String,
    @ColumnInfo(name = "region_id")
    val regionId: String? = null,
    @ColumnInfo(name = "poi_type")
    val poiType: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    @ColumnInfo(name = "lat_bucket")
    val latBucket: Int,
    @ColumnInfo(name = "lon_bucket")
    val lonBucket: Int,
    @ColumnInfo(name = "est_distance_m")
    val estDistanceM: Float? = null,
    val source: String,
    @ColumnInfo(name = "geometry_geojson")
    val geometryGeoJson: String? = null,
    @ColumnInfo(name = "cached_at_ms")
    val cachedAtMs: Long,
    @ColumnInfo(name = "expires_at_ms")
    val expiresAtMs: Long? = null
)
