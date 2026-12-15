package com.local.hive.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When the synced-lyrics view follows the highlighted line: at once on a fresh view or song change, then
 * for a grace period after the reader scrolls by hand it steps aside and resumes once the grace passes.
 */
class LyricsAutoScrollTest {
    @Test fun aFreshViewFollowsTheHighlightedLineAtOnce() {
        // lastScrollMs == 0 means the reader hasn't touched the lyrics (fresh view or just-changed song).
        assertTrue("a fresh view follows the highlighted line", LyricsAutoScroll.follows(nowMs = 10_000L, lastScrollMs = 0L))
        assertEquals(0L, LyricsAutoScroll.msUntilResume(nowMs = 10_000L, lastScrollMs = 0L))
    }

    @Test fun handScrollingStopsFollowingDuringTheGrace() {
        val scrolledAt = 50_000L
        assertFalse(
            "hands off right after the reader scrolls",
            LyricsAutoScroll.follows(nowMs = scrolledAt + 1_000L, lastScrollMs = scrolledAt),
        )
        assertEquals(
            LyricsAutoScroll.RESUME_AFTER_MS - 1_000L,
            LyricsAutoScroll.msUntilResume(nowMs = scrolledAt + 1_000L, lastScrollMs = scrolledAt),
        )
    }

    @Test fun followingResumesOnceTheGraceHasPassed() {
        val scrolledAt = 50_000L
        assertTrue(
            "following resumes exactly at the end of the grace",
            LyricsAutoScroll.follows(nowMs = scrolledAt + LyricsAutoScroll.RESUME_AFTER_MS, lastScrollMs = scrolledAt),
        )
        assertTrue(
            "and stays following afterwards",
            LyricsAutoScroll.follows(nowMs = scrolledAt + LyricsAutoScroll.RESUME_AFTER_MS + 5_000L, lastScrollMs = scrolledAt),
        )
        assertEquals(0L, LyricsAutoScroll.msUntilResume(nowMs = scrolledAt + LyricsAutoScroll.RESUME_AFTER_MS, lastScrollMs = scrolledAt))
    }
}
