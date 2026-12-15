package com.local.hive.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class QueueEditsTest {
    @Test fun emptyHasNoRuns() {
        assertEquals(emptyList<Pair<Int, Int>>(), QueueEdits.contiguousRuns(emptyList()))
    }

    @Test fun oneIndexIsOneRunOfLengthOne() {
        assertEquals(listOf(3 to 4), QueueEdits.contiguousRuns(listOf(3)))
    }

    @Test fun adjacentIndicesCollapseToASingleRange() {
        // The "select all, remove" case: one contiguous block becomes one range removal.
        assertEquals(listOf(0 to 6000), QueueEdits.contiguousRuns((0 until 6000).toList()))
    }

    @Test fun gapsSplitIntoSeparateRuns() {
        assertEquals(listOf(0 to 3, 5 to 7, 9 to 10), QueueEdits.contiguousRuns(listOf(0, 1, 2, 5, 6, 9)))
    }

    @Test fun selectAllExceptTheCurrentTrackIsTwoRuns() {
        // Everything but index 2 (the playing song) -> a run before it and a run after it.
        val everythingButCurrent = (0 until 10).filter { it != 2 }
        assertEquals(listOf(0 to 2, 3 to 10), QueueEdits.contiguousRuns(everythingButCurrent))
    }
}
