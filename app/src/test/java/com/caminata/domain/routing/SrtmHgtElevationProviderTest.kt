package com.caminata.domain.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SrtmHgtElevationProviderTest {

    @Test
    fun formatsTileNamesAndBilinearlyInterpolatesBigEndianHgt() {
        assertEquals("N40W004.hgt", SrtmHgtElevationProvider.tileFileName(40, -4))
        assertEquals("S34E018.hgt", SrtmHgtElevationProvider.tileFileName(-34, 18))

        // Synthetic 2x2 big-endian .hgt tile: NW=100, NE=200, SW=300, SE=400
        val buf = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
        buf.putShort(100) // row 0 (north), col 0 (west)
        buf.putShort(200) // row 0 (north), col 1 (east)
        buf.putShort(300) // row 1 (south), col 0 (west)
        buf.putShort(400) // row 1 (south), col 1 (east)

        val center = SrtmHgtElevationProvider.sampleHgtBytes(buf.array(), gridSize = 2, fracLat = 0.5, fracLon = 0.5)
        assertNotNull(center)
        assertEquals(250.0, center!!, 0.01)
    }
}
