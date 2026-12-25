package com.caminata.domain.repository

import com.caminata.domain.model.CachedRoutePoi
import com.caminata.domain.model.OfflineRegion
import com.caminata.domain.model.PoiType
import kotlinx.coroutines.flow.Flow

interface GeoRepository {
    fun observeOfflineRegions(): Flow<List<OfflineRegion>>
    suspend fun saveOfflineRegion(region: OfflineRegion)
    fun observeAllCachedPois(): Flow<List<CachedRoutePoi>>
    suspend fun queryNearbyPois(
        lat: Double,
        lon: Double,
        radiusKm: Double = 4.0,
        types: Set<PoiType> = PoiType.entries.toSet()
    ): List<CachedRoutePoi>
    suspend fun upsertCachedPois(pois: List<CachedRoutePoi>)
    suspend fun deleteExpiredOverpassCache(nowMs: Long = System.currentTimeMillis())
}
