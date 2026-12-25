package com.caminata.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "ml_model_states")
data class MlModelStateEntity(
    @PrimaryKey
    @ColumnInfo(name = "model_key")
    val modelKey: String,
    @ColumnInfo(name = "schema_version")
    val schemaVersion: Int,
    @ColumnInfo(name = "feature_dim")
    val featureDim: Int,
    @ColumnInfo(name = "forgetting_factor")
    val forgettingFactor: Double? = null,
    @ColumnInfo(name = "weights_bytes")
    val weightsBytes: ByteArray,
    @ColumnInfo(name = "cov_matrix_bytes")
    val covMatrixBytes: ByteArray,
    @ColumnInfo(name = "extra_stats_bytes")
    val extraStatsBytes: ByteArray? = null,
    @ColumnInfo(name = "update_count")
    val updateCount: Int = 0,
    @ColumnInfo(name = "last_updated_ms")
    val lastUpdatedMs: Long
)

@Entity(
    tableName = "audio_tracks",
    indices = [
        Index(name = "idx_audio_cat_bpm", value = ["category", "bpm"]),
        Index(name = "idx_audio_arm", value = ["arm_bucket", "user_excluded"])
    ]
)
data class AudioTrackEntity(
    @PrimaryKey
    @ColumnInfo(name = "track_id")
    val trackId: String,
    @ColumnInfo(name = "media_uri")
    val mediaUri: String,
    val title: String,
    val artist: String? = null,
    @ColumnInfo(name = "duration_sec")
    val durationSec: Int,
    val category: String,
    val bpm: Int? = null,
    @ColumnInfo(name = "bpm_source")
    val bpmSource: String,
    @ColumnInfo(name = "arm_bucket")
    val armBucket: String,
    @ColumnInfo(name = "user_excluded")
    val userExcluded: Int = 0,
    @ColumnInfo(name = "last_played_ms")
    val lastPlayedMs: Long? = null
)

@Entity(
    tableName = "session_audio_events",
    foreignKeys = [
        ForeignKey(
            entity = WalkSessionEntity::class,
            parentColumns = ["session_id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = AudioTrackEntity::class,
            parentColumns = ["track_id"],
            childColumns = ["track_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(name = "idx_audio_events_session", value = ["session_id"]),
        Index(value = ["track_id"])
    ]
)
data class SessionAudioEventEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "event_id")
    val eventId: Long = 0L,
    @ColumnInfo(name = "session_id")
    val sessionId: String,
    @ColumnInfo(name = "track_id")
    val trackId: String,
    @ColumnInfo(name = "arm_bucket")
    val armBucket: String,
    @ColumnInfo(name = "context_vec_bytes")
    val contextVecBytes: ByteArray,
    @ColumnInfo(name = "completion_ratio")
    val completionRatio: Float = 0f,
    @ColumnInfo(name = "cadence_adherence")
    val cadenceAdherence: Float = 0f,
    @ColumnInfo(name = "computed_reward")
    val computedReward: Float? = null,
    @ColumnInfo(name = "started_at_ms")
    val startedAtMs: Long
)
