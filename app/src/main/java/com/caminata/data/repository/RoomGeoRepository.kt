package com.caminata.data.repository

import com.caminata.data.local.dao.CachedRoutePoiDao
import com.caminata.data.local.dao.OfflineRegionDao
import com.caminata.data.local.toDomain
import com.caminata.data.local.toEntity
import com.caminata.domain.model.CachedRoutePoi
import com.caminata.domain.model.OfflineRegion
import com.caminata.domain.model.PoiType
import com.caminata.domain.repository.GeoRepository
import com.caminata.domain.routing.LocalWalkGraphRouter
import com.caminata.domain.routing.PersonalizedEtaEstimator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomGeoRepository @Inject constructor(
    private val regionDao: OfflineRegionDao,
    private val poiDao: CachedRoutePoiDao
) : GeoRepository {

    override fun observeOfflineRegions(): Flow<List<OfflineRegion>> =
        regionDao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun saveOfflineRegion(region: OfflineRegion) {
        regionDao.upsert(region.toEntity())
    }

    override fun observeAllCachedPois(): Flow<List<CachedRoutePoi>> =
        poiDao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun queryNearbyPois(
        lat: Double,
        lon: Double,
        radiusKm: Double,
        types: Set<PoiType>
    ): List<CachedRoutePoi> {
        val centerLatB = CachedRoutePoi.toSpatialBucket(lat)
        val centerLonB = CachedRoutePoi.toSpatialBucket(lon)
        val bucketRange = LocalWalkGraphRouter.bucketRadiusForKm(radiusKm)
        val maxDistM = radiusKm * 1000.0

        val candidates = poiDao.queryByBuckets(
            minLatBucket = centerLatB - bucketRange,
            maxLatBucket = centerLatB + bucketRange,
            minLonBucket = centerLonB - bucketRange,
            maxLonBucket = centerLonB + bucketRange,
            types = types.map { it.name }
        )

        return candidates
            .map { entity ->
                val dist = PersonalizedEtaEstimator.haversineMeters(lat, lon, entity.lat, entity.lon)
                entity.toDomain().copy(estDistanceM = dist.toFloat()) to dist
            }
            .filter { (_, dist) -> dist <= maxDistM }
            .sortedBy { (_, dist) -> dist }
            .map { (poi, _) -> poi }
    }

    override suspend fun upsertCachedPois(pois: List<CachedRoutePoi>) {
        if (pois.isNotEmpty()) {
            poiDao.upsertAll(pois.map { it.toEntity() })
        }
    }

    override suspend fun deleteExpiredOverpassCache(nowMs: Long) {
        poiDao.deleteExpiredOverpass(nowMs)
    }
}
