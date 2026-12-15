package com.local.hive.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The sideways Now Playing cover drag: how far it moves maps to the pan, and which neighbour peeks in. */
class CoverSwipeTest {
    @Test fun atRestThePanIsCentred() {
        assertEquals(0f, CoverSwipe.balance(0f, 500f), 0f)
    }

    @Test fun theSoundFollowsTheCover() {
        // Dragging right pans right (positive), left pans left (negative); full pan at the skip-commit
        // distance, half the pan at half that distance.
        val cover = 500f
        val commit = cover * CoverSwipe.SKIP_FRACTION
        assertEquals(1f, CoverSwipe.balance(commit, cover), 1e-6f)
        assertEquals(-1f, CoverSwipe.balance(-commit, cover), 1e-6f)
        assertEquals(0.5f, CoverSwipe.balance(commit / 2f, cover), 1e-6f)
        assertEquals(-0.5f, CoverSwipe.balance(-commit / 2f, cover), 1e-6f)
    }

    @Test fun panIsClampedBeyondFull() {
        assertEquals(1f, CoverSwipe.balance(5000f, 500f), 0f)
        assertEquals(-1f, CoverSwipe.balance(-5000f, 500f), 0f)
    }

    @Test fun aZeroWidthCoverNeverDividesByIt() {
        assertEquals(0f, CoverSwipe.balance(250f, 0f), 0f)
    }

    @Test fun draggingLeftRevealsTheNextSong() {
        assertEquals("next", CoverSwipe.peek(-120f, "next", "prev"))
    }

    @Test fun draggingRightRevealsThePreviousSong() {
        assertEquals("prev", CoverSwipe.peek(120f, "next", "prev"))
    }

    @Test fun atRestNoNeighbourPeeks() {
        assertNull(CoverSwipe.peek(0f, "next", "prev"))
    }
}
