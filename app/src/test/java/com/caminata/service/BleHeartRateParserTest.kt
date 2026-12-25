package com.caminata.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BleHeartRateParserTest {

    @Test
    fun parsesUint8AndUint16HeartRateMeasurements() {
        // Flags = 0x00 (UINT8), HR = 118 bpm
        assertEquals(118, BleHeartRateParser.parseHeartRateMeasurement(byteArrayOf(0x00, 118)))

        // Flags = 0x01 (UINT16 little-endian), HR = 142 bpm (0x8E, 0x00)
        assertEquals(142, BleHeartRateParser.parseHeartRateMeasurement(byteArrayOf(0x01, 0x8E.toByte(), 0x00)))

        // Short / out-of-range payloads safely return null
        assertNull(BleHeartRateParser.parseHeartRateMeasurement(byteArrayOf(0x00)))
        assertNull(BleHeartRateParser.parseHeartRateMeasurement(byteArrayOf(0x00, 10)))
    }
}
