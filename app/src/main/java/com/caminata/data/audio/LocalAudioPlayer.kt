package com.caminata.data.audio

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.caminata.domain.ml.BinaryVectorCodec
import com.caminata.domain.ml.LinUcbAudioBandit
import com.caminata.domain.model.AudioTrack
import com.caminata.domain.model.SessionAudioEvent
import com.caminata.domain.model.WalkMode
import com.caminata.domain.repository.AudioRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

data class PlaybackState(
    val currentTrack: AudioTrack? = null,
    val isPlaying: Boolean = false,
    val queue: List<AudioTrack> = emptyList()
)

/**
 * Offline local audio player powered by Media3 ExoPlayer.
 * All ExoPlayer interactions execute on Dispatchers.Main as required by Media3.
 * Logs playback events & completion ratio to Room whenever a walk session is active.
 */
@Singleton
class LocalAudioPlayer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val audioRepository: AudioRepository
) {
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var player: ExoPlayer? = null
    private var activeEventId: Long? = null
    private var activeSessionId: String? = null
    private var activeMode: WalkMode = WalkMode.WEIGHT_LOSS
    private var activeTrackDurationMs: Long = 1L

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        return ExoPlayer.Builder(context).build().also { exo ->
            exo.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _playbackState.value = _playbackState.value.copy(isPlaying = isPlaying)
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) {
                        finalizeActiveEvent(completionOverride = 1.0f)
                        playNext()
                    }
                }
            })
            player = exo
        }
    }

    fun playTrack(
        track: AudioTrack,
        queue: List<AudioTrack>,
        sessionId: String?,
        mode: WalkMode,
        fatigue7d: Double
    ) {
        mainScope.launch {
            finalizeActiveEvent()
            val exo = ensurePlayer()
            exo.setMediaItem(MediaItem.fromUri(Uri.parse(track.mediaUri)))
            exo.prepare()
            exo.play()

            activeSessionId = sessionId
            activeMode = mode
            activeTrackDurationMs = (track.durationSec.coerceAtLeast(1)) * 1000L

            _playbackState.value = PlaybackState(
                currentTrack = track,
                isPlaying = true,
                queue = queue
            )

            ioScope.launch {
                val now = System.currentTimeMillis()
                audioRepository.markTrackPlayed(track.trackId, now)
                if (sessionId != null) {
                    val ctx = LinUcbAudioBandit.buildContext(mode, fatigue7d)
                    val eventId = audioRepository.insertAudioEvent(
                        SessionAudioEvent(
                            sessionId = sessionId,
                            trackId = track.trackId,
                            armBucket = track.armBucket,
                            contextVecBytes = BinaryVectorCodec.encode(ctx),
                            startedAtMs = now
                        )
                    )
                    activeEventId = eventId
                }
            }
        }
    }

    fun togglePlayPause() {
        mainScope.launch {
            val exo = player ?: return@launch
            if (exo.isPlaying) {
                exo.pause()
            } else {
                exo.play()
            }
        }
    }

    fun playNext() {
        val current = _playbackState.value
        val queue = current.queue
        if (queue.isEmpty()) return
        val idx = queue.indexOfFirst { it.trackId == current.currentTrack?.trackId }
        val next = queue[(idx + 1) % queue.size]
        playTrack(next, queue, activeSessionId, activeMode, fatigue7d = 0.0)
    }

    fun stop() {
        mainScope.launch {
            finalizeActiveEvent()
            player?.stop()
            _playbackState.value = _playbackState.value.copy(isPlaying = false)
        }
    }

    private fun finalizeActiveEvent(completionOverride: Float? = null) {
        val eventId = activeEventId ?: return
        val currentTrack = _playbackState.value.currentTrack
        val ratio = completionOverride ?: player?.let { exo ->
            (exo.currentPosition.toFloat() / activeTrackDurationMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
        } ?: 0f

        val adherence = if (currentTrack?.bpm != null && activeMode != WalkMode.RELAX) {
            val target = (activeMode.targetCadenceMinSpm + activeMode.targetCadenceMaxSpm) / 2.0
            val diff = minOf(
                abs(currentTrack.bpm - target) / target,
                abs(currentTrack.bpm - target * 0.5) / (target * 0.5)
            )
            (1.0 - diff).toFloat().coerceIn(0f, 1f)
        } else {
            0.8f
        }
        activeEventId = null
        ioScope.launch {
            audioRepository.updateAudioEventMetrics(eventId, ratio, adherence)
        }
    }
}
