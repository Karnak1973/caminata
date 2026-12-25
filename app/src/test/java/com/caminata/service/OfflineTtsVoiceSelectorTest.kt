package com.caminata.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineTtsVoiceSelectorTest {

    @Test
    fun prefersSpainOfflineHighestQualityOverOtherSpanishRegions() {
        val candidates = listOf(
            TtsVoiceCandidate("es-us-x-sfb-local", "es", "US", 500, isNetworkRequired = false, isInstalled = true),
            TtsVoiceCandidate("es-mx-x-mxa-local", "es", "MX", 500, isNetworkRequired = false, isInstalled = true),
            TtsVoiceCandidate("es-es-x-ana-network", "es", "ES", 500, isNetworkRequired = true, isInstalled = true),
            TtsVoiceCandidate("es-es-x-eee-local", "es", "ES", 300, isNetworkRequired = false, isInstalled = true),
            TtsVoiceCandidate("es-es-x-eec-local", "es", "ES", 400, isNetworkRequired = false, isInstalled = true)
        )
        assertEquals("es-es-x-eec-local", OfflineTtsCoach.selectBestSpainVoice(candidates))
    }

    @Test
    fun returnsNullWhenOnlyNonSpainOrUninstalledVoicesExist() {
        val candidates = listOf(
            TtsVoiceCandidate("es-us-x-sfb-local", "es", "US", 400, isNetworkRequired = false, isInstalled = true),
            TtsVoiceCandidate("es-es-x-eea-local", "es", "ES", 500, isNetworkRequired = false, isInstalled = false)
        )
        assertNull(OfflineTtsCoach.selectBestSpainVoice(candidates))
    }

    @Test
    fun honorsExplicitInstalledPreferredVoice() {
        val candidates = listOf(
            TtsVoiceCandidate("es-es-x-eee-local", "es", "ES", 300, isNetworkRequired = false, isInstalled = true),
            TtsVoiceCandidate("es-es-x-eec-local", "es", "ES", 400, isNetworkRequired = false, isInstalled = true)
        )
        assertEquals(
            "es-es-x-eee-local",
            OfflineTtsCoach.selectBestSpainVoice(candidates, preferredVoiceName = "es-es-x-eee-local")
        )
    }
}
