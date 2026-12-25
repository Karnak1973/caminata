package com.caminata.data.repository

import com.caminata.data.local.dao.AudioTrackDao
import com.caminata.data.local.dao.MlModelStateDao
import com.caminata.data.local.dao.SessionAudioEventDao
import com.caminata.data.local.toDomain
import com.caminata.data.local.toEntity
import com.caminata.domain.model.AudioArmBucket
import com.caminata.domain.model.AudioCategory
import com.caminata.domain.model.AudioTrack
import com.caminata.domain.model.BpmSource
import com.caminata.domain.model.MlModelState
import com.caminata.domain.model.SessionAudioEvent
import com.caminata.domain.repository.AudioRepository
import com.caminata.domain.repository.MlStateRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomMlStateRepository @Inject constructor(
    private val dao: MlModelStateDao
) : MlStateRepository {

    override suspend fun getModelState(modelKey: String): MlModelState? =
        dao.getByKey(modelKey)?.toDomain()

    override suspend fun saveModelState(state: MlModelState) {
        dao.upsert(state.toEntity())
    }

    override fun observeAllStates(): Flow<List<MlModelState>> =
        dao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun resetAllLearning() {
        dao.deleteAll()
    }
}

@Singleton
class RoomAudioRepository @Inject constructor(
    private val trackDao: AudioTrackDao,
    private val eventDao: SessionAudioEventDao
) : AudioRepository {

    override fun observeTracks(): Flow<List<AudioTrack>> =
        trackDao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun getActiveTracks(): List<AudioTrack> =
        trackDao.getActive().map { it.toDomain() }

    override suspend fun getTracksNeedingBpm(): List<AudioTrack> =
        trackDao.getMusicMissingBpm().map { it.toDomain() }

    override suspend fun upsertTracks(tracks: List<AudioTrack>) {
        if (tracks.isNotEmpty()) {
            trackDao.insertAllIgnore(tracks.map { it.toEntity() })
        }
    }

    override suspend fun updateTrackMetadata(
        trackId: String,
        category: AudioCategory,
        bpm: Int?,
        bpmSource: BpmSource
    ) {
        val bucket = AudioArmBucket.classify(category, bpm)
        trackDao.updateMetadata(trackId, category.name, bpm, bpmSource.name, bucket.name)
    }

    override suspend fun updateTrackBpm(trackId: String, bpm: Int, source: BpmSource) {
        val existing = trackDao.getById(trackId) ?: return
        val category = AudioCategory.fromStored(existing.category)
        val bucket = AudioArmBucket.classify(category, bpm)
        trackDao.updateBpm(trackId, bpm, source.name, bucket.name)
    }

    override suspend fun setTrackExcluded(trackId: String, excluded: Boolean) {
        trackDao.setExcluded(trackId, if (excluded) 1 else 0)
    }

    override suspend fun markTrackPlayed(trackId: String, playedAtMs: Long) {
        trackDao.markPlayed(trackId, playedAtMs)
    }

    override suspend fun insertAudioEvent(event: SessionAudioEvent): Long =
        eventDao.insert(event.toEntity())

    override suspend fun updateAudioEventMetrics(
        eventId: Long,
        completionRatio: Float,
        cadenceAdherence: Float
    ) {
        eventDao.updateMetrics(eventId, completionRatio.coerceIn(0f, 1f), cadenceAdherence.coerceIn(0f, 1f))
    }

    override suspend fun getAudioEventsForSession(sessionId: String): List<SessionAudioEvent> =
        eventDao.getBySession(sessionId).map { it.toDomain() }

    override suspend fun updateAudioEventReward(eventId: Long, reward: Float) {
        eventDao.updateReward(eventId, reward.coerceIn(0f, 1f))
    }
}
