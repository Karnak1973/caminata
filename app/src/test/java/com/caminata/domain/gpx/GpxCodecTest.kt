package com.caminata.domain.gpx

import com.caminata.domain.model.TrackPoint
import com.caminata.domain.model.TrackingSource
import com.caminata.domain.model.WalkMode
import com.caminata.domain.model.WalkSession
import com.caminata.domain.model.WalkSessionDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GpxCodecTest {

    @Test
    fun exportAndParseRoundTripPreservesTrackPointsAndElevation() {
        val detail = WalkSessionDetail(
            session = WalkSession(
                sessionId = "s1",
                mode = WalkMode.WEIGHT_LOSS,
                trackingSource = TrackingSource.GPS,
                startTimeMs = 1_700_000_000_000L,
                totalDistanceM = 450f,
                movingDurationSec = 300
            ),
            splits = emptyList(),
            trackPoints = listOf(
                TrackPoint(1, "s1", 1_700_000_000_000L, TrackingSource.GPS, 40.4150, -3.6880, 5f, 0f, 0f, 1.4f, 650.5f, 0f, 118, null, false),
                TrackPoint(2, "s1", 1_700_000_005_000L, TrackingSource.GPS, 40.4160, -3.6870, 5f, 0f, 0f, 1.5f, 655.0f, 0f, 120, null, true), // rejected outlier
                TrackPoint(3, "s1", 1_700_000_010_000L, TrackingSource.GPS, 40.4170, -3.6860, 5f, 0f, 0f, 1.5f, 660.2f, 0f, 120, null, false)
            )
        )

        val xml = GpxCodec.exportToGpx(detail)
        assertTrue(xml.contains("<gpx version=\"1.1\""))
        val parsed = GpxCodec.parseGpx(xml)
        assertEquals(2, parsed.points.size)
        assertEquals(40.4150, parsed.points[0].lat, 1e-6)
        assertEquals(650.5, parsed.points[0].elevationM!!, 0.1)
        assertEquals(660.2, parsed.points[1].elevationM!!, 0.1)
        assertTrue(parsed.name.contains("Perder peso"))
    }

    @Test
    fun parsesRteptFallbackAndUnescapesXmlName() {
        val gpx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1">
              <rte>
                <name>Sendero &amp; Mirador</name>
                <rtept lat="40.4100" lon="-3.6900"><ele>620</ele></rtept>
                <rtept lat="40.4125" lon="-3.6880"><ele>640</ele></rtept>
              </rte>
            </gpx>
        """.trimIndent()
        val parsed = GpxCodec.parseGpx(gpx)
        assertEquals("Sendero & Mirador", parsed.name)
        assertEquals(2, parsed.points.size)
        assertEquals(640.0, parsed.points[1].elevationM!!, 0.1)
    }
}
