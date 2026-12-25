package com.caminata.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "user_profile")
data class UserProfileEntity(
    @PrimaryKey
    val id: Int = 1,
    @ColumnInfo(name = "height_cm")
    val heightCm: Float = 170f,
    @ColumnInfo(name = "weight_kg")
    val weightKg: Float? = null,
    @ColumnInfo(name = "age_years")
    val ageYears: Int? = null,
    @ColumnInfo(name = "max_hr_bpm")
    val maxHrBpm: Int? = null,
    @ColumnInfo(name = "preferred_mode")
    val preferredMode: String = "WEIGHT_LOSS",
    @ColumnInfo(name = "preferred_tts_interval_sec")
    val preferredTtsIntervalSec: Int = 180,
    @ColumnInfo(name = "updated_at_ms")
    val updatedAtMs: Long
)

@Entity(
    tableName = "walk_sessions",
    foreignKeys = [
        ForeignKey(
            entity = UserProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profile_id"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(value = ["profile_id"]),
        Index(name = "idx_sessions_start_time", value = ["start_time_ms"]),
        Index(name = "idx_sessions_mode_time", value = ["mode", "start_time_ms"])
    ]
)
data class WalkSessionEntity(
    @PrimaryKey
    @ColumnInfo(name = "session_id")
    val sessionId: String,
    @ColumnInfo(name = "profile_id")
    val profileId: Int = 1,
    val mode: String,
    @ColumnInfo(name = "tracking_source")
    val trackingSource: String,
    @ColumnInfo(name = "start_time_ms")
    val startTimeMs: Long,
    @ColumnInfo(name = "end_time_ms")
    val endTimeMs: Long? = null,
    @ColumnInfo(name = "total_distance_m")
    val totalDistanceM: Float = 0f,
    @ColumnInfo(name = "moving_duration_sec")
    val movingDurationSec: Int = 0,
    @ColumnInfo(name = "avg_cadence_spm")
    val avgCadenceSpm: Float = 0f,
    @ColumnInfo(name = "elevation_gain_m")
    val elevationGainM: Float = 0f,
    @ColumnInfo(name = "elevation_loss_m")
    val elevationLossM: Float = 0f,
    @ColumnInfo(name = "perceived_effort")
    val perceivedEffort: Int? = null,
    @ColumnInfo(name = "audio_rating")
    val audioRating: Int? = null,
    @ColumnInfo(name = "fatigue_7d_snapshot")
    val fatigue7dSnapshot: Float = 0f,
    val notes: String? = null
)

@Entity(
    tableName = "walk_track_points",
    foreignKeys = [
        ForeignKey(
            entity = WalkSessionEntity::class,
            parentColumns = ["session_id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(name = "idx_points_session_time", value = ["session_id", "timestamp_ms"])
    ]
)
data class WalkTrackPointEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "point_id")
    val pointId: Long = 0L,
    @ColumnInfo(name = "session_id")
    val sessionId: String,
    @ColumnInfo(name = "timestamp_ms")
    val timestampMs: Long,
    val source: String,
    val lat: Double? = null,
    val lon: Double? = null,
    @ColumnInfo(name = "accuracy_m")
    val accuracyM: Float? = null,
    @ColumnInfo(name = "rel_x_m")
    val relXM: Float,
    @ColumnInfo(name = "rel_y_m")
    val relYM: Float,
    @ColumnInfo(name = "speed_mps")
    val speedMps: Float,
    @ColumnInfo(name = "altitude_m")
    val altitudeM: Float? = null,
    @ColumnInfo(name = "heading_deg")
    val headingDeg: Float? = null,
    @ColumnInfo(name = "cadence_spm")
    val cadenceSpm: Int? = null,
    @ColumnInfo(name = "heart_rate_bpm")
    val heartRateBpm: Int? = null,
    @ColumnInfo(name = "rejected_outlier")
    val rejectedOutlier: Int = 0
)

@Entity(
    tableName = "walk_km_splits",
    foreignKeys = [
        ForeignKey(
            entity = WalkSessionEntity::class,
            parentColumns = ["session_id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(name = "idx_splits_session_km", value = ["session_id", "km_index"], unique = true)
    ]
)
data class WalkKmSplitEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "split_id")
    val splitId: Long = 0L,
    @ColumnInfo(name = "session_id")
    val sessionId: String,
    @ColumnInfo(name = "km_index")
    val kmIndex: Int,
    @ColumnInfo(name = "duration_sec")
    val durationSec: Int,
    @ColumnInfo(name = "avg_speed_mps")
    val avgSpeedMps: Float,
    @ColumnInfo(name = "avg_cadence_spm")
    val avgCadenceSpm: Float,
    @ColumnInfo(name = "elev_gain_m")
    val elevGainM: Float,
    @ColumnInfo(name = "elev_loss_m")
    val elevLossM: Float,
    @ColumnInfo(name = "avg_grade")
    val avgGrade: Float,
    @ColumnInfo(name = "avg_hr_bpm")
    val avgHrBpm: Int? = null
)
