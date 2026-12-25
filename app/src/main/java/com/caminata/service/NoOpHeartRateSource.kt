package com.caminata.service

import com.caminata.domain.model.HeartRateSample
import com.caminata.domain.repository.HeartRateSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Phase 1 placeholder for BLE Heart Rate Service (GATT 0x180D).
 * Replaced by the real BLE GATT reader in Phase 2 alongside the ML engine.
 */
@Singleton
class NoOpHeartRateSource @Inject constructor() : HeartRateSource {
    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()
    override val heartRateFlow: Flow<HeartRateSample> = emptyFlow()

    override fun start() = Unit
    override fun stop() = Unit
}
