package com.local.hive.mobile.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The runaway-skip circuit breaker: a tight cluster of quick abandonments trips it; isolated ones don't. */
class RapidSkipGuardTest {
    @Test fun aLoneFailureDoesNotTrip() {
        val g = RapidSkipGuard(threshold = 4, windowMs = 12_000L)
        assertFalse(g.recordSkip(0L))
    }

    @Test fun fourQuickFailuresInTheWindowTrip() {
        val g = RapidSkipGuard(threshold = 4, windowMs = 12_000L)
        assertFalse(g.recordSkip(0L))
        assertFalse(g.recordSkip(600L))
        assertFalse(g.recordSkip(1_300L))
        assertTrue("the fourth quick failure trips it", g.recordSkip(2_000L))
    }

    @Test fun failuresSpreadBeyondTheWindowNeverTrip() {
        val g = RapidSkipGuard(threshold = 4, windowMs = 12_000L)
        // One failure every 20s: each starts a fresh run, so the count never reaches the threshold.
        var now = 0L
        repeat(10) {
            assertFalse("a failure every 20s is normal, not a storm", g.recordSkip(now))
            now += 20_000L
        }
    }

    @Test fun aGoodPlayResetsTheRun() {
        val g = RapidSkipGuard(threshold = 4, windowMs = 12_000L)
        g.recordSkip(0L); g.recordSkip(500L); g.recordSkip(1_000L)
        g.reset() // a track actually played
        assertFalse("after a good play the next failure starts over", g.recordSkip(1_500L))
    }

    @Test fun theWindowIsMeasuredFromThePreviousFailureNotTheFirst() {
        val g = RapidSkipGuard(threshold = 4, windowMs = 12_000L)
        // Each failure is within the window of the one before it, so they form one run even though the
        // fourth is 24s after the first. (The old code anchored the window on the first failure, so this
        // run reset before it ever reached the threshold.)
        assertFalse(g.recordSkip(0L))
        assertFalse(g.recordSkip(8_000L))
        assertFalse(g.recordSkip(16_000L))
        assertTrue("steady failures 8s apart are still one run", g.recordSkip(24_000L))
    }

    @Test fun aSingleUnplayableSongThatRetriesEvery8sIsStopped() {
        // The real bug: a stream that errors at 0ms, retries, and auto-skips back to itself under repeat,
        // failing on a steady ~8s cadence paced by the failing network call. It must trip and be paused,
        // not retried forever.
        val g = RapidSkipGuard(threshold = 4, windowMs = 12_000L)
        var now = 0L
        var tripped = false
        repeat(6) {
            tripped = tripped || g.recordSkip(now)
            now += 8_000L
        }
        assertTrue("a song failing every 8s eventually trips the breaker", tripped)
    }
}
