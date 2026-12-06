package com.local.hive.mobile.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hand-scroll grace period behind the synced-lyrics view: a finger reading the words is never yanked. */
class LyricsAutoScrollTest {
    @Test fun aFingerOnTheLyricsHoldsAutoScrollOffEntirely() {
        val paused = LyricsAutoScroll.pausedUntil(dragging = true, releasedAtMs = 1_000L)
        assertFalse("no auto-scroll while the finger is down", LyricsAutoScroll.shouldFollow(nowMs = 9_999_999L, pausedUntilMs = paused))
    }

    @Test fun autoScrollStaysOffDuringTheGraceWindowAfterLettingGo() {
        val released = 10_000L
        val paused = LyricsAutoScroll.pausedUntil(dragging = false, releasedAtMs = released)
        assertFalse("still the reader's turn 1s after letting go", LyricsAutoScroll.shouldFollow(released + 1_000L, paused))
        assertFalse("and just before the grace ends", LyricsAutoScroll.shouldFollow(released + LyricsAutoScroll.GRACE_MS - 1L, paused))
    }

    @Test fun autoScrollResumesOnceTheGraceWindowPasses() {
        val released = 10_000L
        val paused = LyricsAutoScroll.pausedUntil(dragging = false, releasedAtMs = released)
        assertTrue("follows the song again after the grace period", LyricsAutoScroll.shouldFollow(released + LyricsAutoScroll.GRACE_MS, paused))
    }

    @Test fun withNoPauseItFollowsImmediately() {
        assertTrue(LyricsAutoScroll.shouldFollow(nowMs = 0L, pausedUntilMs = 0L))
    }
}
