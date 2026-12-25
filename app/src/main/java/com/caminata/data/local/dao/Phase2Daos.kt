package com.caminata.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.caminata.data.local.entity.AudioTrackEntity
import com.caminata.data.local.entity.MlModelStateEntity
import com.caminata.data.local.entity.SessionAudioEventEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MlModelStateDao {
    @Query("SELECT * FROM ml_model_states WHERE model_key = :modelKey LIMIT 1")
    suspend fun getByKey(modelKey: String): MlModelStateEntity?

    @Query("SELECT * FROM ml_model_states")
    fun observeAll(): Flow<List<MlModelStateEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: MlModelStateEntity)

    @Query("DELETE FROM ml_model_states")
    suspend fun deleteAll()
}

@Dao
interface AudioTrackDao {
    @Query("SELECT * FROM audio_tracks ORDER BY category ASC, title ASC")
    fun observeAll(): Flow<List<AudioTrackEntity>>

    @Query("SELECT * FROM audio_tracks WHERE user_excluded = 0")
    suspend fun getActive(): List<AudioTrackEntity>

    @Query("SELECT * FROM audio_tracks WHERE category = 'MUSIC' AND bpm IS NULL AND user_excluded = 0")
    suspend fun getMusicMissingBpm(): List<AudioTrackEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(tracks: List<AudioTrackEntity>)

    @Query(
        "UPDATE audio_tracks SET category = :category, bpm = :bpm, bpm_source = :bpmSource, arm_bucket = :armBucket " +
            "WHERE track_id = :trackId"
    )
    suspend fun updateMetadata(
        trackId: String,
        category: String,
        bpm: Int?,
        bpmSource: String,
        armBucket: String
    )

    @Query(
        "UPDATE audio_tracks SET bpm = :bpm, bpm_source = :source, arm_bucket = :armBucket " +
            "WHERE track_id = :trackId"
    )
    suspend fun updateBpm(trackId: String, bpm: Int, source: String, armBucket: String)

    @Query("SELECT * FROM audio_tracks WHERE track_id = :trackId LIMIT 1")
    suspend fun getById(trackId: String): AudioTrackEntity?

    @Query("UPDATE audio_tracks SET user_excluded = :excluded WHERE track_id = :trackId")
    suspend fun setExcluded(trackId: String, excluded: Int)

    @Query("UPDATE audio_tracks SET last_played_ms = :playedAtMs WHERE track_id = :trackId")
    suspend fun markPlayed(trackId: String, playedAtMs: Long)
}

@Dao
interface SessionAudioEventDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(event: SessionAudioEventEntity): Long

    @Query(
        "UPDATE session_audio_events SET completion_ratio = :completionRatio, cadence_adherence = :cadenceAdherence " +
            "WHERE event_id = :eventId"
    )
    suspend fun updateMetrics(eventId: Long, completionRatio: Float, cadenceAdherence: Float)

    @Query("SELECT * FROM session_audio_events WHERE session_id = :sessionId ORDER BY started_at_ms ASC")
    suspend fun getBySession(sessionId: String): List<SessionAudioEventEntity>

    @Query("UPDATE session_audio_events SET computed_reward = :reward WHERE event_id = :eventId")
    suspend fun updateReward(eventId: Long, reward: Float)
}
