package com.caminata.domain.prescription

import com.caminata.domain.model.ChallengeStatus
import com.caminata.domain.model.WalkChallenge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChallengeCoachTest {

    @Test
    fun onTrackEmitsSingleHalfwayPositiveCue() {
        val coach = ChallengeCoach(warmupMs = 45_000L, cooldownMs = 90_000L)
        val challenge = WalkChallenge(targetDistanceKm = 4.0f, targetDurationMin = 40) // 10:00 /km = 1.667 m/s

        val ev1 = coach.evaluate(
            challenge = challenge,
            distanceM = 2050f,
            elapsedSec = 1200, // 20:00 for 2.05 km -> slightly ahead
            currentSpeedMps = 1.72f,
            currentCadenceSpm = 120,
            timestampMs = 1_200_000L,
            ttsEnabled = true
        )
        assertEquals(ChallengeStatus.ON_TRACK, ev1.progress.status)
        assertNotNull("Expected halfway milestone cue", ev1.cue)
        assertEquals("challenge_halfway", ev1.cue?.reason)

        // Second evaluation past halfway should not repeat halfway cue
        val ev2 = coach.evaluate(
            challenge = challenge,
            distanceM = 2250f,
            elapsedSec = 1320,
            currentSpeedMps = 1.72f,
            currentCadenceSpm = 120,
            timestampMs = 1_320_000L,
            ttsEnabled = true
        )
        assertNull(ev2.cue)
    }

    @Test
    fun behindPaceEmitsActionableKmhCueAndRespectsCooldown() {
        val coach = ChallengeCoach(warmupMs = 45_000L, cooldownMs = 90_000L)
        val challenge = WalkChallenge(targetDistanceKm = 5.0f, targetDurationMin = 50) // 6.0 km/h

        // After 10 min (600 s), user only covered 700 m at 1.15 m/s -> 180 s behind schedule
        val ev1 = coach.evaluate(
            challenge = challenge,
            distanceM = 700f,
            elapsedSec = 600,
            currentSpeedMps = 1.15f,
            currentCadenceSpm = 96,
            timestampMs = 600_000L,
            ttsEnabled = true
        )
        assertEquals(ChallengeStatus.BEHIND, ev1.progress.status)
        assertNotNull("Expected behind-pace cue", ev1.cue)
        assertEquals("challenge_behind", ev1.cue?.reason)
        val msg = ev1.cue!!.message
        assertTrue("Cue should state speed in kilómetros por hora: $msg", msg.contains("kilómetros por hora"))
        assertFalse("Cue should not contain clock-style colon pace: $msg", msg.contains(":"))

        // 30 s later -> suppressed by 90 s cooldown
        val evCooldown = coach.evaluate(
            challenge = challenge,
            distanceM = 735f,
            elapsedSec = 630,
            currentSpeedMps = 1.15f,
            currentCadenceSpm = 96,
            timestampMs = 630_000L,
            ttsEnabled = true
        )
        assertNull(evCooldown.cue)

        // 100 s later -> allowed again
        val evAfter = coach.evaluate(
            challenge = challenge,
            distanceM = 810f,
            elapsedSec = 700,
            currentSpeedMps = 1.15f,
            currentCadenceSpm = 96,
            timestampMs = 700_000L,
            ttsEnabled = true
        )
        assertNotNull(evAfter.cue)
    }

    @Test
    fun slowStartNeverProducesMultiHourDelay() {
        val coach = ChallengeCoach(warmupMs = 45_000L, cooldownMs = 90_000L)
        val challenge = WalkChallenge(targetDistanceKm = 10.0f, targetDurationMin = 90)

        // Slow GPS start: 60 s elapsed, 18 m covered at 0.30 m/s
        val ev = coach.evaluate(
            challenge = challenge,
            distanceM = 18f,
            elapsedSec = 60,
            currentSpeedMps = 0.30f,
            currentCadenceSpm = 60,
            timestampMs = 60_000L,
            ttsEnabled = true
        )
        assertTrue("Delay should reflect actual lag (~50 s), got ${ev.progress.delaySec}", ev.progress.delaySec in 0..120)
        assertNull("Should not speak before minimum distance/time threshold", ev.cue)
        assertNull("Projected finish should stay suppressed on tiny initial distance", ev.progress.projectedFinishSec)
    }

    @Test
    fun flagsUnrealisticPaceAndCelebratesCompletionOnce() {
        val coach = ChallengeCoach(warmupMs = 45_000L, cooldownMs = 90_000L)
        val challenge = WalkChallenge(targetDistanceKm = 5.0f, targetDurationMin = 30)

        // 25 min elapsed, only 1 km done -> 4 km in 5 min (48 -> clamped 25 km/h) -> UNREALISTIC
        val evHard = coach.evaluate(
            challenge = challenge,
            distanceM = 1000f,
            elapsedSec = 1500,
            currentSpeedMps = 1.1f,
            currentCadenceSpm = 95,
            timestampMs = 1_500_000L,
            ttsEnabled = true
        )
        assertEquals(ChallengeStatus.UNREALISTIC, evHard.progress.status)
        assertEquals("challenge_unrealistic", evHard.cue?.reason)
        assertTrue(evHard.cue!!.message.contains("kilómetros por hora"))

        // Completed once
        val done1 = coach.evaluate(
            challenge = challenge,
            distanceM = 5050f,
            elapsedSec = 1750,
            currentSpeedMps = 1.5f,
            currentCadenceSpm = 120,
            timestampMs = 1_750_000L,
            ttsEnabled = true
        )
        assertEquals(ChallengeStatus.COMPLETED, done1.progress.status)
        assertEquals("challenge_completed", done1.cue?.reason)

        val done2 = coach.evaluate(
            challenge = challenge,
            distanceM = 5080f,
            elapsedSec = 1765,
            currentSpeedMps = 1.5f,
            currentCadenceSpm = 120,
            timestampMs = 1_765_000L,
            ttsEnabled = true
        )
        assertNull(done2.cue)
    }
}
