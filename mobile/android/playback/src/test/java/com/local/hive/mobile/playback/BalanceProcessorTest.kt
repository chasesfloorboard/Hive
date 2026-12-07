package com.local.hive.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Test

/** The stereo-balance gain curve for the Now Playing cover swipe. */
class BalanceProcessorTest {
    private fun left(b: Float) = BalanceProcessor.gains(b).first
    private fun right(b: Float) = BalanceProcessor.gains(b).second

    @Test fun centredLeavesBothChannelsFull() {
        assertEquals(1f, left(0f), 0f)
        assertEquals(1f, right(0f), 0f)
    }

    @Test fun hardRightSilencesTheLeftChannel() {
        assertEquals(0f, left(1f), 0f)
        assertEquals(1f, right(1f), 0f)
    }

    @Test fun hardLeftSilencesTheRightChannel() {
        assertEquals(1f, left(-1f), 0f)
        assertEquals(0f, right(-1f), 0f)
    }

    @Test fun partwayAttenuatesOnlyTheFarChannel() {
        // Half right: left halves, right untouched (centre stays at full level).
        assertEquals(0.5f, left(0.5f), 1e-6f)
        assertEquals(1f, right(0.5f), 0f)
        // Half left: the mirror image.
        assertEquals(1f, left(-0.5f), 0f)
        assertEquals(0.5f, right(-0.5f), 1e-6f)
    }

    @Test fun beyondTheEndsIsClamped() {
        assertEquals(left(1f), left(4f), 0f)
        assertEquals(right(-1f), right(-9f), 0f)
    }
}
