package com.caminata.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.caminata.data.local.dao.AudioTrackDao
import com.caminata.data.local.dao.CachedRoutePoiDao
import com.caminata.data.local.dao.MlModelStateDao
import com.caminata.data.local.dao.OfflineRegionDao
import com.caminata.data.local.dao.SessionAudioEventDao
import com.caminata.data.local.dao.UserProfileDao
import com.caminata.data.local.dao.WalkKmSplitDao
import com.caminata.data.local.dao.WalkSessionDao
import com.caminata.data.local.dao.WalkTrackPointDao
import com.caminata.data.local.entity.AudioTrackEntity
import com.caminata.data.local.entity.CachedRoutePoiEntity
import com.caminata.data.local.entity.MlModelStateEntity
import com.caminata.data.local.entity.OfflineRegionEntity
import com.caminata.data.local.entity.SessionAudioEventEntity
import com.caminata.data.local.entity.UserProfileEntity
import com.caminata.data.local.entity.WalkKmSplitEntity
import com.caminata.data.local.entity.WalkSessionEntity
import com.caminata.data.local.entity.WalkTrackPointEntity

@Database(
    entities = [
        UserProfileEntity::class,
        WalkSessionEntity::class,
        WalkTrackPointEntity::class,
        WalkKmSplitEntity::class,
        MlModelStateEntity::class,
        AudioTrackEntity::class,
        SessionAudioEventEntity::class,
        OfflineRegionEntity::class,
        CachedRoutePoiEntity::class
    ],
    version = 3,
    exportSchema = true
)
abstract class CaminataDatabase : RoomDatabase() {
    abstract fun userProfileDao(): UserProfileDao
    abstract fun walkSessionDao(): WalkSessionDao
    abstract fun walkTrackPointDao(): WalkTrackPointDao
    abstract fun walkKmSplitDao(): WalkKmSplitDao
    abstract fun mlModelStateDao(): MlModelStateDao
    abstract fun audioTrackDao(): AudioTrackDao
    abstract fun sessionAudioEventDao(): SessionAudioEventDao
    abstract fun offlineRegionDao(): OfflineRegionDao
    abstract fun cachedRoutePoiDao(): CachedRoutePoiDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `ml_model_states` (
                        `model_key` TEXT NOT NULL,
                        `schema_version` INTEGER NOT NULL,
                        `feature_dim` INTEGER NOT NULL,
                        `forgetting_factor` REAL,
                        `weights_bytes` BLOB NOT NULL,
                        `cov_matrix_bytes` BLOB NOT NULL,
                        `extra_stats_bytes` BLOB,
                        `update_count` INTEGER NOT NULL,
                        `last_updated_ms` INTEGER NOT NULL,
                        PRIMARY KEY(`model_key`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `audio_tracks` (
                        `track_id` TEXT NOT NULL,
                        `media_uri` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `artist` TEXT,
                        `duration_sec` INTEGER NOT NULL,
                        `category` TEXT NOT NULL,
                        `bpm` INTEGER,
                        `bpm_source` TEXT NOT NULL,
                        `arm_bucket` TEXT NOT NULL,
                        `user_excluded` INTEGER NOT NULL,
                        `last_played_ms` INTEGER,
                        PRIMARY KEY(`track_id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_audio_cat_bpm` ON `audio_tracks` (`category`, `bpm`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_audio_arm` ON `audio_tracks` (`arm_bucket`, `user_excluded`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `session_audio_events` (
                        `event_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `session_id` TEXT NOT NULL,
                        `track_id` TEXT NOT NULL,
                        `arm_bucket` TEXT NOT NULL,
                        `context_vec_bytes` BLOB NOT NULL,
                        `completion_ratio` REAL NOT NULL,
                        `cadence_adherence` REAL NOT NULL,
                        `computed_reward` REAL,
                        `started_at_ms` INTEGER NOT NULL,
                        FOREIGN KEY(`session_id`) REFERENCES `walk_sessions`(`session_id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`track_id`) REFERENCES `audio_tracks`(`track_id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_audio_events_session` ON `session_audio_events` (`session_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_session_audio_events_track_id` ON `session_audio_events` (`track_id`)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `offline_regions` (
                        `region_id` TEXT NOT NULL,
                        `display_name` TEXT NOT NULL,
                        `min_lat` REAL NOT NULL,
                        `min_lon` REAL NOT NULL,
                        `max_lat` REAL NOT NULL,
                        `max_lon` REAL NOT NULL,
                        `pmtiles_path` TEXT,
                        `graphhopper_dir` TEXT,
                        `dem_dir` TEXT,
                        `size_bytes` INTEGER NOT NULL,
                        `installed_at_ms` INTEGER NOT NULL,
                        PRIMARY KEY(`region_id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cached_routes_pois` (
                        `poi_id` TEXT NOT NULL,
                        `region_id` TEXT,
                        `poi_type` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `lat` REAL NOT NULL,
                        `lon` REAL NOT NULL,
                        `lat_bucket` INTEGER NOT NULL,
                        `lon_bucket` INTEGER NOT NULL,
                        `est_distance_m` REAL,
                        `source` TEXT NOT NULL,
                        `geometry_geojson` TEXT,
                        `cached_at_ms` INTEGER NOT NULL,
                        `expires_at_ms` INTEGER,
                        PRIMARY KEY(`poi_id`),
                        FOREIGN KEY(`region_id`) REFERENCES `offline_regions`(`region_id`) ON UPDATE NO ACTION ON DELETE SET NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_poi_spatial` ON `cached_routes_pois` (`lat_bucket`, `lon_bucket`, `poi_type`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_routes_pois_region_id` ON `cached_routes_pois` (`region_id`)")
            }
        }
    }
}
