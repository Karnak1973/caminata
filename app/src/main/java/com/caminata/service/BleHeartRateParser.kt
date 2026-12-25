package com.caminata.service

/**
 * Pure parser for Bluetooth SIG Heart Rate Measurement characteristic (UUID 0x2A37).
 * Bit 0 of flags byte indicates UINT8 (0) vs little-endian UINT16 (1) heart rate value.
 */
object BleHeartRateParser {
    fun parseHeartRateMeasurement(bytes: ByteArray): Int? {
        if (bytes.size < 2) return null
        val flags = bytes[0].toInt() and 0xFF
        val isUint16 = (flags and 0x01) != 0
        val bpm = if (isUint16) {
            if (bytes.size < 3) return null
            val low = bytes[1].toInt() and 0xFF
            val high = bytes[2].toInt() and 0xFF
            low or (high shl 8)
        } else {
            bytes[1].toInt() and 0xFF
        }
        return bpm.takeIf { it in 25..245 }
    }
}
