package com.caminata.domain.repository

import com.caminata.domain.model.AudioCategory
import com.caminata.domain.model.AudioTrack
import com.caminata.domain.model.BpmSource
import com.caminata.domain.model.MlModelState
import com.caminata.domain.model.SessionAudioEvent
import kotlinx.coroutines.flow.Flow

interface MlStateRepository {
    suspend fun getModelState(modelKey: String): MlModelState?
    suspend fun saveModelState(state: MlModelState)
    fun observeAllStates(): Flow<List<MlModelState>>
    suspend fun resetAllLearning()
}

interface AudioRepository {
    fun observeTracks(): Flow<List<AudioTrack>>
    suspend fun getActiveTracks(): List<AudioTrack>
    suspend fun getTracksNeedingBpm(): List<AudioTrack>
    suspend fun upsertTracks(tracks: List<AudioTrack>)
    suspend fun updateTrackMetadata(
        trackId: String,
        category: AudioCategory,
        bpm: Int?,
        bpmSource: BpmSource
    )
    suspend fun updateTrackBpm(trackId: String, bpm: Int, source: BpmSource)
    suspend fun setTrackExcluded(trackId: String, excluded: Boolean)
    suspend fun markTrackPlayed(trackId: String, playedAtMs: Long)
    suspend fun insertAudioEvent(event: SessionAudioEvent): Long
    suspend fun updateAudioEventMetrics(
        eventId: Long,
        completionRatio: Float,
        cadenceAdherence: Float
    )
    suspend fun getAudioEventsForSession(sessionId: String): List<SessionAudioEvent>
    suspend fun updateAudioEventReward(eventId: Long, reward: Float)
}
