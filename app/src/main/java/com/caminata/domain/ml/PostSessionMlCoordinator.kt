package com.caminata.domain.ml

import com.caminata.domain.repository.AudioRepository
import com.caminata.domain.repository.MlStateRepository
import com.caminata.domain.repository.UserProfileRepository
import com.caminata.domain.repository.WalkRepository
import kotlinx.coroutines.flow.firstOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runs incremental on-device ML updates (< 5 ms total) right after a walk session
 * finishes and feedback is saved.
 */
@Singleton
class PostSessionMlCoordinator @Inject constructor(
    private val walkRepository: WalkRepository,
    private val userProfileRepository: UserProfileRepository,
    private val mlStateRepository: MlStateRepository,
    private val audioRepository: AudioRepository
) {
    suspend fun onSessionCompleted(
        sessionId: String,
        perceivedEffort: Int?,
        audioRating: Int?
    ) {
        val detail = walkRepository.observeSessionDetail(sessionId).firstOrNull() ?: return
        val session = detail.session
        val profile = userProfileRepository.getProfile()
        val nowMs = System.currentTimeMillis()

        // 1. Update RLS effort & speed models
        val effortModel = IncrementalRlsModel(
            modelKey = IncrementalRlsModel.KEY_EFFORT,
            dim = IncrementalRlsModel.BIOMETRIC_DIM
        )
        val speedModel = IncrementalRlsModel(
            modelKey = IncrementalRlsModel.KEY_SPEED,
            dim = IncrementalRlsModel.BIOMETRIC_DIM
        )
        mlStateRepository.getModelState(IncrementalRlsModel.KEY_EFFORT)?.let { effortModel.loadFromState(it) }
        mlStateRepository.getModelState(IncrementalRlsModel.KEY_SPEED)?.let { speedModel.loadFromState(it) }

        if (detail.splits.isNotEmpty()) {
            for (split in detail.splits) {
                val x = BiometricFeatureExtractor.build(
                    cadenceSpm = split.avgCadenceSpm.toDouble(),
                    grade = split.avgGrade.toDouble(),
                    fatigue7d = session.fatigue7dSnapshot.toDouble(),
                    kmAccumulated = split.kmIndex.toDouble(),
                    hrBpm = split.avgHrBpm,
                    maxHrBpm = profile.maxHrBpm
                )
                if (split.avgSpeedMps in 0.4f..3.5f) {
                    speedModel.update(x, split.avgSpeedMps.toDouble())
                }
                if (perceivedEffort != null) {
                    effortModel.update(x, perceivedEffort.toDouble())
                }
            }
        } else if (session.movingDurationSec >= 60 && session.totalDistanceM >= 100f) {
            val grade = (session.elevationGainM - session.elevationLossM).toDouble() / session.totalDistanceM
            val x = BiometricFeatureExtractor.build(
                cadenceSpm = session.avgCadenceSpm.toDouble(),
                grade = grade,
                fatigue7d = session.fatigue7dSnapshot.toDouble(),
                kmAccumulated = (session.totalDistanceM / 1000.0)
            )
            speedModel.update(x, session.avgSpeedMps.toDouble().coerceIn(0.4, 3.5))
            if (perceivedEffort != null) {
                effortModel.update(x, perceivedEffort.toDouble())
            }
        }

        mlStateRepository.saveModelState(effortModel.toState(nowMs = nowMs))
        mlStateRepository.saveModelState(speedModel.toState(nowMs = nowMs))

        // 2. Update LinUCB Contextual Bandit from audio events recorded during this session
        val audioEvents = audioRepository.getAudioEventsForSession(sessionId)
        if (audioEvents.isNotEmpty()) {
            val bandit = LinUcbAudioBandit()
            val storedStates = mlStateRepository.observeAllStates().firstOrNull().orEmpty()
            bandit.loadStates(storedStates)

            for (event in audioEvents) {
                val ctx = BinaryVectorCodec.decode(event.contextVecBytes)
                if (ctx.size != LinUcbAudioBandit.CONTEXT_DIM) continue
                val reward = LinUcbAudioBandit.computeCompositeReward(
                    rating1to5 = audioRating,
                    completionRatio = event.completionRatio.toDouble(),
                    cadenceAdherence = event.cadenceAdherence.toDouble()
                )
                bandit.update(event.armBucket, ctx, reward)
                audioRepository.updateAudioEventReward(event.eventId, reward.toFloat())
            }
            for (state in bandit.toStates(nowMs)) {
                mlStateRepository.saveModelState(state)
            }
        }
    }
}
