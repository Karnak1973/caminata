package com.caminata.data.repository

import com.caminata.data.local.dao.UserProfileDao
import com.caminata.data.local.dao.WalkKmSplitDao
import com.caminata.data.local.dao.WalkSessionDao
import com.caminata.data.local.dao.WalkTrackPointDao
import com.caminata.data.local.entity.UserProfileEntity
import com.caminata.data.local.toDomain
import com.caminata.data.local.toEntity
import com.caminata.domain.model.KmSplit
import com.caminata.domain.model.TrackPoint
import com.caminata.domain.model.UserProfile
import com.caminata.domain.model.WalkSession
import com.caminata.domain.model.WalkSessionDetail
import com.caminata.domain.repository.UserProfileRepository
import com.caminata.domain.repository.WalkRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.exp

@Singleton
class RoomUserProfileRepository @Inject constructor(
    private val userProfileDao: UserProfileDao
) : UserProfileRepository {

    override fun observeProfile(): Flow<UserProfile> =
        userProfileDao.observeDefaultProfile().map { entity ->
            entity?.toDomain() ?: UserProfile()
        }

    override suspend fun getProfile(): UserProfile {
        val existing = userProfileDao.getDefaultProfile()
        if (existing != null) return existing.toDomain()
        val initial = UserProfileEntity(updatedAtMs = System.currentTimeMillis())
        userProfileDao.upsert(initial)
        return initial.toDomain()
    }

    override suspend fun saveProfile(profile: UserProfile) {
        userProfileDao.upsert(profile.copy(id = 1, updatedAtMs = System.currentTimeMillis()).toEntity())
    }
}

@Singleton
class RoomWalkRepository @Inject constructor(
    private val userProfileDao: UserProfileDao,
    private val sessionDao: WalkSessionDao,
    private val trackPointDao: WalkTrackPointDao,
    private val kmSplitDao: WalkKmSplitDao
) : WalkRepository {

    private suspend fun ensureDefaultProfileExists() {
        if (userProfileDao.getDefaultProfile() == null) {
            userProfileDao.upsert(UserProfileEntity(updatedAtMs = System.currentTimeMillis()))
        }
    }

    override suspend fun createSession(session: WalkSession) {
        ensureDefaultProfileExists()
        sessionDao.insert(session.toEntity())
    }

    override suspend fun updateSession(session: WalkSession) {
        sessionDao.update(session.toEntity())
    }

    override suspend fun insertTrackPoint(point: TrackPoint) {
        trackPointDao.insert(point.toEntity())
    }

    override suspend fun insertTrackPoints(points: List<TrackPoint>) {
        if (points.isNotEmpty()) {
            trackPointDao.insertAll(points.map { it.toEntity() })
        }
    }

    override suspend fun insertKmSplit(split: KmSplit) {
        kmSplitDao.insert(split.toEntity())
    }

    override suspend fun finalizeSessionFeedback(
        sessionId: String,
        perceivedEffort: Int?,
        audioRating: Int?,
        notes: String?
    ) {
        sessionDao.updateFeedback(
            sessionId = sessionId,
            effort = perceivedEffort?.coerceIn(1, 5),
            audioRating = audioRating?.coerceIn(1, 5),
            notes = notes?.takeIf { it.isNotBlank() }
        )
    }

    override suspend fun deleteSession(sessionId: String) {
        sessionDao.deleteById(sessionId)
    }

    override suspend fun computeFatigue7dSnapshot(referenceTimeMs: Long): Float {
        val sevenDaysMs = 7L * 24L * 60L * 60L * 1000L
        val recent = sessionDao.getCompletedSince(referenceTimeMs - sevenDaysMs)
        if (recent.isEmpty()) return 0f
        // Exponentially decayed training load (distance_km * normalized_effort)
        var load = 0.0
        for (s in recent) {
            val ageDays = ((referenceTimeMs - s.startTimeMs) / 86_400_000.0).coerceAtLeast(0.0)
            val decay = exp(-ageDays / 3.5)
            val distKm = s.totalDistanceM / 1000.0
            val effortWeight = (s.perceivedEffort ?: 3) / 3.0
            load += distKm * effortWeight * decay
        }
        return load.toFloat()
    }

    override suspend fun getRecentSplits(limit: Int): List<KmSplit> =
        kmSplitDao.getRecent(limit).map { it.toDomain() }

    override fun observeSessions(): Flow<List<WalkSession>> =
        sessionDao.observeAll().map { list -> list.map { it.toDomain() } }

    override fun observeSessionDetail(sessionId: String): Flow<WalkSessionDetail?> =
        combine(
            sessionDao.observeById(sessionId),
            kmSplitDao.observeBySession(sessionId),
            trackPointDao.observeAcceptedBySession(sessionId)
        ) { session, splits, points ->
            session?.let {
                WalkSessionDetail(
                    session = it.toDomain(),
                    splits = splits.map { split -> split.toDomain() },
                    trackPoints = points.map { point -> point.toDomain() }
                )
            }
        }
}
