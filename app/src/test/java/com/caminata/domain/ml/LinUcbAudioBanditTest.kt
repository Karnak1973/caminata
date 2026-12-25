package com.caminata.domain.ml

import com.caminata.domain.model.AudioArmBucket
import com.caminata.domain.model.WalkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinUcbAudioBanditTest {

    @Test
    fun convergesTowardPreferredAudioArmPerMode() {
        val bandit = LinUcbAudioBandit(alphaUcb = 0.15)
        val workoutCtx = LinUcbAudioBandit.buildContext(WalkMode.PACE_PROGRESSION, fatigue7d = 5.0)
        val relaxCtx = LinUcbAudioBandit.buildContext(WalkMode.RELAX, fatigue7d = 5.0)

        repeat(12) {
            bandit.update(AudioArmBucket.MUSIC_129_142, workoutCtx, reward = 0.95)
            bandit.update(AudioArmBucket.PODCAST_VOICE, workoutCtx, reward = 0.15)
            bandit.update(AudioArmBucket.PODCAST_VOICE, relaxCtx, reward = 0.95)
            bandit.update(AudioArmBucket.MUSIC_143_PLUS, relaxCtx, reward = 0.10)
        }

        val workoutRec = bandit.recommendArm(WalkMode.PACE_PROGRESSION, workoutCtx)
        val relaxRec = bandit.recommendArm(WalkMode.RELAX, relaxCtx)
        assertEquals(AudioArmBucket.MUSIC_129_142, workoutRec)
        assertEquals(AudioArmBucket.PODCAST_VOICE, relaxRec)

        // Verify serialization round-trip preserves learned preferences
        val restored = LinUcbAudioBandit(alphaUcb = 0.15)
        restored.loadStates(bandit.toStates())
        assertEquals(AudioArmBucket.MUSIC_129_142, restored.recommendArm(WalkMode.PACE_PROGRESSION, workoutCtx))
        assertTrue(restored.totalUpdates == bandit.totalUpdates)
    }
}
