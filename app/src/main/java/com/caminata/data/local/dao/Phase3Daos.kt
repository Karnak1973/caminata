package com.caminata.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.caminata.data.local.entity.CachedRoutePoiEntity
import com.caminata.data.local.entity.OfflineRegionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface OfflineRegionDao {
    @Query("SELECT * FROM offline_regions ORDER BY display_name ASC")
    fun observeAll(): Flow<List<OfflineRegionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(region: OfflineRegionEntity)
}

@Dao
interface CachedRoutePoiDao {
    @Query("SELECT * FROM cached_routes_pois ORDER BY name ASC")
    fun observeAll(): Flow<List<CachedRoutePoiEntity>>

    @Query(
        "SELECT * FROM cached_routes_pois " +
            "WHERE lat_bucket BETWEEN :minLatBucket AND :maxLatBucket " +
            "AND lon_bucket BETWEEN :minLonBucket AND :maxLonBucket " +
            "AND poi_type IN (:types)"
    )
    suspend fun queryByBuckets(
        minLatBucket: Int,
        maxLatBucket: Int,
        minLonBucket: Int,
        maxLonBucket: Int,
        types: List<String>
    ): List<CachedRoutePoiEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(pois: List<CachedRoutePoiEntity>)

    @Query(
        "DELETE FROM cached_routes_pois " +
            "WHERE source = 'OVERPASS_CACHE' AND expires_at_ms IS NOT NULL AND expires_at_ms < :nowMs"
    )
    suspend fun deleteExpiredOverpass(nowMs: Long)
}
