package com.caminata.di

import com.caminata.data.repository.RoomAudioRepository
import com.caminata.data.repository.RoomGeoRepository
import com.caminata.data.repository.RoomMlStateRepository
import com.caminata.data.repository.RoomUserProfileRepository
import com.caminata.data.repository.RoomWalkRepository
import com.caminata.domain.repository.AudioRepository
import com.caminata.domain.repository.GeoRepository
import com.caminata.domain.repository.HeartRateSource
import com.caminata.domain.repository.MlStateRepository
import com.caminata.domain.repository.UserProfileRepository
import com.caminata.domain.repository.WalkRepository
import com.caminata.service.BleHeartRateSource
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {

    @Binds
    @Singleton
    abstract fun bindWalkRepository(impl: RoomWalkRepository): WalkRepository

    @Binds
    @Singleton
    abstract fun bindUserProfileRepository(impl: RoomUserProfileRepository): UserProfileRepository

    @Binds
    @Singleton
    abstract fun bindHeartRateSource(impl: BleHeartRateSource): HeartRateSource

    @Binds
    @Singleton
    abstract fun bindMlStateRepository(impl: RoomMlStateRepository): MlStateRepository

    @Binds
    @Singleton
    abstract fun bindAudioRepository(impl: RoomAudioRepository): AudioRepository

    @Binds
    @Singleton
    abstract fun bindGeoRepository(impl: RoomGeoRepository): GeoRepository
}
