package com.local.hive.mobile.playback

import com.local.hive.mobile.playback.PlaybackRecovery.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackRecoveryTest {
    private fun decide(
        isYtm: Boolean = false,
        isPc: Boolean = false,
        ytmEnabled: Boolean = true,
        retried: Boolean = false,
        hasNext: Boolean = false,
    ) = PlaybackRecovery.decide(isYtm, isPc, ytmEnabled, retried, hasNext)

    @Test fun aYouTubeMusicSongRetriesOnAFreshLinkButOnlyOnce() {
        assertEquals(Action.RetryFreshYtm, decide(isYtm = true))
        // Already retried on a fresh link: don't loop forever — move on.
        assertEquals(Action.SkipToNext, decide(isYtm = true, retried = true, hasNext = true))
        assertEquals(Action.DropBroken, decide(isYtm = true, retried = true, hasNext = false))
    }

    @Test fun aPcStreamFallsBackToYouTubeMusicWhenItIsAvailable() {
        assertEquals(Action.RetryViaYtm, decide(isPc = true))
        // No YouTube Music to fall back to: skip if there's a next song, else drop.
        assertEquals(Action.SkipToNext, decide(isPc = true, ytmEnabled = false, hasNext = true))
        assertEquals(Action.DropBroken, decide(isPc = true, ytmEnabled = false, hasNext = false))
    }

    @Test fun aBrokenSongInTheMiddleOfAQueueSkipsToTheNext() {
        // The old gap: a plain (non-streamed) song error did nothing and the player wedged mid-queue.
        assertEquals(Action.SkipToNext, decide(hasNext = true))
    }

    @Test fun aBrokenSongWithNothingAfterItIsDroppedNotLeftWedged() {
        // The reported bug: a single failed song froze the scrubber at zero, killed the play button,
        // and the car dropped the session. It must be dropped so the player recovers.
        assertEquals(Action.DropBroken, decide())
        assertEquals(Action.DropBroken, decide(isYtm = true, retried = true))
    }
}
