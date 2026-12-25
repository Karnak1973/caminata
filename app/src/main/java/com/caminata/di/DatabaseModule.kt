package com.caminata.di

import android.content.Context
import androidx.room.Room
import com.caminata.data.local.CaminataDatabase
import com.caminata.data.local.dao.AudioTrackDao
import com.caminata.data.local.dao.CachedRoutePoiDao
import com.caminata.data.local.dao.MlModelStateDao
import com.caminata.data.local.dao.OfflineRegionDao
import com.caminata.data.local.dao.SessionAudioEventDao
import com.caminata.data.local.dao.UserProfileDao
import com.caminata.data.local.dao.WalkKmSplitDao
import com.caminata.data.local.dao.WalkSessionDao
import com.caminata.data.local.dao.WalkTrackPointDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): CaminataDatabase =
        Room.databaseBuilder(
            context,
            CaminataDatabase::class.java,
            "caminata.db"
        )
            .addMigrations(
                CaminataDatabase.MIGRATION_1_2,
                CaminataDatabase.MIGRATION_2_3
            )
            .build()

    @Provides
    fun provideUserProfileDao(db: CaminataDatabase): UserProfileDao = db.userProfileDao()

    @Provides
    fun provideWalkSessionDao(db: CaminataDatabase): WalkSessionDao = db.walkSessionDao()

    @Provides
    fun provideWalkTrackPointDao(db: CaminataDatabase): WalkTrackPointDao = db.walkTrackPointDao()

    @Provides
    fun provideWalkKmSplitDao(db: CaminataDatabase): WalkKmSplitDao = db.walkKmSplitDao()

    @Provides
    fun provideMlModelStateDao(db: CaminataDatabase): MlModelStateDao = db.mlModelStateDao()

    @Provides
    fun provideAudioTrackDao(db: CaminataDatabase): AudioTrackDao = db.audioTrackDao()

    @Provides
    fun provideSessionAudioEventDao(db: CaminataDatabase): SessionAudioEventDao = db.sessionAudioEventDao()

    @Provides
    fun provideOfflineRegionDao(db: CaminataDatabase): OfflineRegionDao = db.offlineRegionDao()

    @Provides
    fun provideCachedRoutePoiDao(db: CaminataDatabase): CachedRoutePoiDao = db.cachedRoutePoiDao()
}
