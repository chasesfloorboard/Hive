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

    @Test fun theWindowIsMeasuredFromTheRunsStart() {
        val g = RapidSkipGuard(threshold = 4, windowMs = 12_000L)
        assertFalse(g.recordSkip(0L))
        assertFalse(g.recordSkip(5_000L))
        assertFalse(g.recordSkip(10_000L))
        // 13s after the run began: outside the window, so this opens a new run instead of tripping.
        assertFalse("a straggler past the window opens a fresh run", g.recordSkip(13_000L))
    }
}
