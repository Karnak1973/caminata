package com.caminata.ui.audio

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.caminata.data.audio.BpmAnalysisWorker
import com.caminata.data.audio.LocalAudioPlayer
import com.caminata.data.audio.LocalAudioScanner
import com.caminata.data.audio.PlaybackState
import com.caminata.domain.ml.FatigueCurveAnalyzer
import com.caminata.domain.ml.IncrementalRlsModel
import com.caminata.domain.ml.LinUcbAudioBandit
import com.caminata.domain.ml.StrideCalibrator
import com.caminata.domain.model.AudioArmBucket
import com.caminata.domain.model.AudioCategory
import com.caminata.domain.model.AudioTrack
import com.caminata.domain.model.BpmSource
import com.caminata.domain.model.MlDashboardSummary
import com.caminata.domain.model.WalkMode
import com.caminata.domain.repository.AudioRepository
import com.caminata.domain.repository.MlStateRepository
import com.caminata.domain.repository.WalkRepository
import com.caminata.service.TrackingSessionController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AudioCoachUiState(
    val activeMode: WalkMode = WalkMode.WEIGHT_LOSS,
    val recommendedArm: AudioArmBucket = AudioArmBucket.MUSIC_116_128,
    val rankedTracks: List<AudioTrack> = emptyList(),
    val playbackState: PlaybackState = PlaybackState(),
    val mlSummary: MlDashboardSummary = MlDashboardSummary(),
    val statusMessage: String? = null
)

@HiltViewModel
class AudioCoachViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val audioRepository: AudioRepository,
    private val mlStateRepository: MlStateRepository,
    private val walkRepository: WalkRepository,
    private val audioScanner: LocalAudioScanner,
    private val audioPlayer: LocalAudioPlayer,
    private val sessionController: TrackingSessionController
) : ViewModel() {

    private val fatigueAnalyzer = FatigueCurveAnalyzer()
    private val statusMessage = MutableStateFlow<String?>(null)
    private val fatiguePlanState = MutableStateFlow(MlDashboardSummary().fatiguePlan)

    val uiState: StateFlow<AudioCoachUiState> = combine(
        sessionController.telemetry,
        audioRepository.observeTracks(),
        mlStateRepository.observeAllStates(),
        audioPlayer.playbackState,
        combine(fatiguePlanState, statusMessage) { plan, msg -> plan to msg }
    ) { telemetry, tracks, mlStates, playback, (plan, msg) ->
        val mode = telemetry.mode
        val bandit = LinUcbAudioBandit().apply { loadStates(mlStates) }
        val availableArms = tracks.filter { !it.userExcluded }.map { it.armBucket }.toSet()
        val ctx = LinUcbAudioBandit.buildContext(mode, fatigue7d = 0.0)
        val recommended = bandit.recommendArm(mode, ctx, availableArms)
        val ranked = bandit.rankTracks(tracks, recommended, mode)

        val effortUpdates = mlStates.firstOrNull { it.modelKey == IncrementalRlsModel.KEY_EFFORT }?.updateCount ?: 0
        val speedUpdates = mlStates.firstOrNull { it.modelKey == IncrementalRlsModel.KEY_SPEED }?.updateCount ?: 0
        val strideUpdates = mlStates.firstOrNull { it.modelKey == StrideCalibrator.MODEL_KEY }?.updateCount ?: 0

        AudioCoachUiState(
            activeMode = mode,
            recommendedArm = recommended,
            rankedTracks = ranked,
            playbackState = playback,
            mlSummary = MlDashboardSummary(
                effortModelUpdates = effortUpdates,
                speedModelUpdates = speedUpdates,
                strideModelUpdates = strideUpdates,
                banditTotalUpdates = bandit.totalUpdates,
                fatiguePlan = plan
            ),
            statusMessage = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AudioCoachUiState()
    )

    init {
        refreshFatiguePlan()
    }

    fun refreshFatiguePlan() {
        viewModelScope.launch {
            val recent = walkRepository.getRecentSplits(limit = 80)
            fatiguePlanState.value = fatigueAnalyzer.analyze(recent)
        }
    }

    fun scanLocalAudio() {
        viewModelScope.launch {
            statusMessage.value = "Escaneando biblioteca de audio local..."
            val count = audioScanner.scanAndIndex()
            statusMessage.value = if (count > 0) {
                "Indexadas $count pistas locales en Room."
            } else {
                "No se encontraron pistas locales de >= 15 s."
            }
        }
    }

    fun enqueueBpmAnalysis() {
        BpmAnalysisWorker.enqueue(context)
        statusMessage.value = "Análisis de BPM offline encolado en segundo plano (WorkManager)."
    }

    fun playTrack(track: AudioTrack) {
        val telemetry = sessionController.telemetry.value
        audioPlayer.playTrack(
            track = track,
            queue = uiState.value.rankedTracks,
            sessionId = telemetry.sessionId,
            mode = telemetry.mode,
            fatigue7d = 0.0
        )
    }

    fun togglePlayPause() = audioPlayer.togglePlayPause()
    fun playNext() = audioPlayer.playNext()

    fun updateTrackMetadata(trackId: String, category: AudioCategory, bpm: Int?) {
        viewModelScope.launch {
            audioRepository.updateTrackMetadata(
                trackId = trackId,
                category = category,
                bpm = bpm?.takeIf { it in 40..220 },
                bpmSource = if (bpm != null) BpmSource.USER_MANUAL else BpmSource.UNKNOWN
            )
            statusMessage.value = "Etiquetas actualizadas."
        }
    }

    fun resetAllLearning() {
        viewModelScope.launch {
            mlStateRepository.resetAllLearning()
            statusMessage.value = "Aprendizaje ML y Bandit reseteados. Tu historial está intacto."
        }
    }
}
