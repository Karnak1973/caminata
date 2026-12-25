package com.caminata.domain.repository

import com.caminata.domain.model.HeartRateSample
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Abstraction for BLE Heart Rate Service (GATT 0x180D).
 * Phase 1 binds a NoOp implementation; Phase 2 plugs in the real BLE GATT reader.
 */
interface HeartRateSource {
    val heartRateFlow: Flow<HeartRateSample>
    val isConnected: StateFlow<Boolean>
    fun start()
    fun stop()
}
