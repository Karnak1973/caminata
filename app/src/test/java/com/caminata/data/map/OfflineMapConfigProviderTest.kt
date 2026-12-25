package com.caminata.data.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineMapConfigProviderTest {

    @Test
    fun lightModeWithoutPmTilesUsesOpenFreeMapLiberty() {
        val spec = OfflineMapConfigProvider.buildStyleJsonForUri(null, darkTheme = false)
        assertEquals(OfflineMapConfigProvider.OPENFREEMAP_LIGHT_STYLE_URL, spec)
    }

    @Test
    fun darkModeWithoutPmTilesUsesOpenFreeMapDark() {
        val spec = OfflineMapConfigProvider.buildStyleJsonForUri("", darkTheme = true)
        assertEquals(OfflineMapConfigProvider.OPENFREEMAP_DARK_STYLE_URL, spec)
    }

    @Test
    fun validPmTilesArchiveTakesPriorityOverOnlineTiles() {
        val json = OfflineMapConfigProvider.buildStyleJsonForUri(
            "file:///data/user/0/com.caminata/no_backup/maps/region.pmtiles",
            darkTheme = false
        )
        assertTrue(json.contains("pmtiles://file:///data/user/0/com.caminata/no_backup/maps/region.pmtiles"))
        assertFalse(json.contains("openfreemap.org"))
    }
}
