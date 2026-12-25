package com.caminata.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class TtsVoiceCandidate(
    val name: String,
    val language: String,
    val country: String,
    val quality: Int,
    val isNetworkRequired: Boolean,
    val isInstalled: Boolean
)

data class TtsVoiceOption(
    val name: String,
    val label: String,
    val isOffline: Boolean,
    val quality: Int
)

/**
 * Offline Spanish (Spain, es-ES) Text-to-Speech coach with transient audio ducking,
 * strict es-ES high-quality offline voice selection, and user-selectable voice preview.
 */
@Singleton
class OfflineTtsCoach @Inject constructor(
    @ApplicationContext private val context: Context
) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    @Volatile
    private var ready: Boolean = false
    @Volatile
    private var preferredVoiceName: String? = null
    @Volatile
    private var pendingSampleAfterInit: Boolean = false

    private val _availableSpainVoices = MutableStateFlow<List<TtsVoiceOption>>(emptyList())
    val availableSpainVoices: StateFlow<List<TtsVoiceOption>> = _availableSpainVoices.asStateFlow()

    private val _selectedVoiceName = MutableStateFlow<String?>(null)
    val selectedVoiceName: StateFlow<String?> = _selectedVoiceName.asStateFlow()

    private val audioManager: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(
        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
    )
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        .setWillPauseWhenDucked(false)
        .build()

    fun warmUp(preferredVoice: String? = null) {
        if (preferredVoice != null) {
            preferredVoiceName = preferredVoice
        }
        if (tts == null) {
            tts = TextToSpeech(context.applicationContext, this)
        } else if (ready) {
            refreshAndApplyVoice()
        }
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            ready = false
            return
        }
        val engine = tts ?: return
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                abandonFocus()
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                abandonFocus()
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                abandonFocus()
            }
        })
        engine.setSpeechRate(0.98f)
        engine.setPitch(1.0f)
        ready = true
        refreshAndApplyVoice()
        if (pendingSampleAfterInit) {
            pendingSampleAfterInit = false
            speakSample()
        }
    }

    fun applyPreferredVoice(voiceName: String?) {
        preferredVoiceName = voiceName
        if (ready) {
            refreshAndApplyVoice()
        }
    }

    private fun refreshAndApplyVoice() {
        val engine = tts ?: return
        val localeEs = Locale("es", "ES")
        val langResult = engine.setLanguage(localeEs)

        val rawVoices: List<Voice> = runCatching { engine.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        val candidates = rawVoices.map { voice ->
            val notInstalled = voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true
            TtsVoiceCandidate(
                name = voice.name,
                language = voice.locale.language,
                country = voice.locale.country,
                quality = voice.quality,
                isNetworkRequired = voice.isNetworkConnectionRequired,
                isInstalled = !notInstalled
            )
        }

        val spainInstalled = candidates
            .filter {
                it.language.equals("es", ignoreCase = true) &&
                    it.country.equals("ES", ignoreCase = true) &&
                    it.isInstalled
            }
            .sortedWith(
                compareBy<TtsVoiceCandidate> { it.isNetworkRequired }
                    .thenByDescending { it.quality }
                    .thenBy { it.name }
            )

        _availableSpainVoices.value = spainInstalled.mapIndexed { idx, candidate ->
            val shortTag = when {
                candidate.name.contains("local", ignoreCase = true) || !candidate.isNetworkRequired -> "Offline"
                else -> "Online"
            }
            val qualityTag = when {
                candidate.quality >= Voice.QUALITY_VERY_HIGH -> "Alta+"
                candidate.quality >= Voice.QUALITY_HIGH -> "Alta"
                candidate.quality >= Voice.QUALITY_NORMAL -> "Normal"
                else -> "Básica"
            }
            TtsVoiceOption(
                name = candidate.name,
                label = "Voz ${idx + 1} · $shortTag ($qualityTag)",
                isOffline = !candidate.isNetworkRequired,
                quality = candidate.quality
            )
        }

        val chosenName = selectBestSpainVoice(candidates, preferredVoiceName)
        if (chosenName != null) {
            val matched = rawVoices.firstOrNull { it.name == chosenName }
            if (matched != null) {
                runCatching {
                    engine.voice = matched
                    _selectedVoiceName.value = matched.name
                }
            }
        } else if (langResult != TextToSpeech.LANG_MISSING_DATA && langResult != TextToSpeech.LANG_NOT_SUPPORTED) {
            _selectedVoiceName.value = engine.voice?.name
        } else {
            _selectedVoiceName.value = null
        }
    }

    fun speak(message: String, flush: Boolean = false) {
        val engine = tts
        if (engine == null) {
            warmUp()
            return
        }
        if (!ready) return
        requestDuckFocus()
        val queueMode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val utteranceId = "cue_${UUID.randomUUID()}"
        engine.speak(message, queueMode, null, utteranceId)
    }

    fun speakSample() {
        val sampleText = "Hola, esta es la voz en español de España de Caminata. Vas en tiempo a cinco coma cuatro kilómetros por hora."
        if (!ready) {
            pendingSampleAfterInit = true
            warmUp()
            return
        }
        speak(sampleText, flush = true)
    }

    fun shutdown() {
        abandonFocus()
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
    }

    private fun requestDuckFocus() {
        runCatching { audioManager?.requestAudioFocus(focusRequest) }
    }

    private fun abandonFocus() {
        runCatching { audioManager?.abandonAudioFocusRequest(focusRequest) }
    }

    companion object {
        /**
         * Pure voice selector:
         * 1) Honors an explicit installed preferred voice name.
         * 2) Otherwise selects strictly from installed `es-ES` voices, preferring offline
         *    voices first, then highest quality, then deterministic alphabetical order.
         * 3) Returns null when no installed `es-ES` voice exists (never falls back to es-US/es-MX).
         */
        fun selectBestSpainVoice(
            candidates: List<TtsVoiceCandidate>,
            preferredVoiceName: String? = null
        ): String? {
            if (!preferredVoiceName.isNullOrBlank()) {
                val explicit = candidates.firstOrNull {
                    it.isInstalled && it.name == preferredVoiceName
                }
                if (explicit != null) return explicit.name
            }

            return candidates
                .filter {
                    it.isInstalled &&
                        it.language.equals("es", ignoreCase = true) &&
                        it.country.equals("ES", ignoreCase = true)
                }
                .sortedWith(
                    compareBy<TtsVoiceCandidate> { it.isNetworkRequired }
                        .thenByDescending { it.quality }
                        .thenBy { it.name }
                )
                .firstOrNull()
                ?.name
        }
    }
}
