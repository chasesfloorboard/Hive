package com.local.hive.mobile.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the synced-lyrics view follows the current line: until the reader scrolls it by hand. */
class LyricsAutoScrollTest {
    @Test fun followsTheSongUntilTheReaderScrolls() {
        assertTrue("a fresh view follows the highlighted line", LyricsAutoScroll.follows(userScrolled = false))
    }

    @Test fun stopsFollowingOnceTheReaderMovesTheLyrics() {
        assertFalse("hands off while the reader is scrolling", LyricsAutoScroll.follows(userScrolled = true))
    }
}
