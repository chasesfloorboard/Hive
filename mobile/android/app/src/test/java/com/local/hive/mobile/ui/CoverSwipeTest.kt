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
        // Dragging right pans right (positive), left pans left (negative).
        assertEquals(0.5f, CoverSwipe.balance(250f, 500f), 1e-6f)
        assertEquals(-0.5f, CoverSwipe.balance(-250f, 500f), 1e-6f)
    }

    @Test fun panIsClampedToOneCoverWidth() {
        assertEquals(1f, CoverSwipe.balance(900f, 500f), 0f)
        assertEquals(-1f, CoverSwipe.balance(-900f, 500f), 0f)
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
