package com.caminata.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.caminata.data.local.entity.UserProfileEntity
import com.caminata.data.local.entity.WalkKmSplitEntity
import com.caminata.data.local.entity.WalkSessionEntity
import com.caminata.data.local.entity.WalkTrackPointEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface UserProfileDao {
    @Query("SELECT * FROM user_profile WHERE id = 1 LIMIT 1")
    fun observeDefaultProfile(): Flow<UserProfileEntity?>

    @Query("SELECT * FROM user_profile WHERE id = 1 LIMIT 1")
    suspend fun getDefaultProfile(): UserProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: UserProfileEntity)
}

@Dao
interface WalkSessionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(session: WalkSessionEntity)

    @Update
    suspend fun update(session: WalkSessionEntity)

    @Query("SELECT * FROM walk_sessions ORDER BY start_time_ms DESC")
    fun observeAll(): Flow<List<WalkSessionEntity>>

    @Query("SELECT * FROM walk_sessions WHERE session_id = :sessionId LIMIT 1")
    fun observeById(sessionId: String): Flow<WalkSessionEntity?>

    @Query("SELECT * FROM walk_sessions WHERE start_time_ms >= :sinceMs AND end_time_ms IS NOT NULL")
    suspend fun getCompletedSince(sinceMs: Long): List<WalkSessionEntity>

    @Query(
        "UPDATE walk_sessions " +
            "SET perceived_effort = :effort, audio_rating = :audioRating, notes = :notes " +
            "WHERE session_id = :sessionId"
    )
    suspend fun updateFeedback(
        sessionId: String,
        effort: Int?,
        audioRating: Int?,
        notes: String?
    )

    @Query("DELETE FROM walk_sessions WHERE session_id = :sessionId")
    suspend fun deleteById(sessionId: String)
}

@Dao
interface WalkTrackPointDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(point: WalkTrackPointEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(points: List<WalkTrackPointEntity>)

    @Query(
        "SELECT * FROM walk_track_points " +
            "WHERE session_id = :sessionId AND rejected_outlier = 0 " +
            "ORDER BY timestamp_ms ASC"
    )
    fun observeAcceptedBySession(sessionId: String): Flow<List<WalkTrackPointEntity>>
}

@Dao
interface WalkKmSplitDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(split: WalkKmSplitEntity)

    @Query("SELECT * FROM walk_km_splits WHERE session_id = :sessionId ORDER BY km_index ASC")
    fun observeBySession(sessionId: String): Flow<List<WalkKmSplitEntity>>

    @Query("SELECT * FROM walk_km_splits ORDER BY split_id DESC LIMIT :limit")
    suspend fun getRecent(limit: Int): List<WalkKmSplitEntity>
}
