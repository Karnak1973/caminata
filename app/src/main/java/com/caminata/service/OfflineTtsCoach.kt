package com.caminata.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Offline Spanish Text-to-Speech coach with transient audio ducking so the user's
 * music or podcast keeps playing at reduced volume during voice prompts.
 */
@Singleton
class OfflineTtsCoach @Inject constructor(
    @ApplicationContext private val context: Context
) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    @Volatile
    private var ready: Boolean = false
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

    fun warmUp() {
        if (tts == null) {
            tts = TextToSpeech(context.applicationContext, this)
        }
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            ready = false
            return
        }
        val engine = tts ?: return
        val locale = Locale("es", "ES")
        val langResult = engine.setLanguage(locale)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.language = Locale.getDefault()
        } else {
            // Prefer an offline voice pack whenever available
            runCatching {
                val offlineVoice = engine.voices?.firstOrNull {
                    it.locale.language == locale.language && !it.isNetworkConnectionRequired
                }
                if (offlineVoice != null) {
                    engine.voice = offlineVoice
                }
            }
        }
        engine.setSpeechRate(1.0f)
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
        ready = true
    }

    fun speak(message: String) {
        val engine = tts
        if (engine == null) {
            warmUp()
            return
        }
        if (!ready) return
        requestDuckFocus()
        val utteranceId = "cue_${UUID.randomUUID()}"
        engine.speak(message, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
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
}
