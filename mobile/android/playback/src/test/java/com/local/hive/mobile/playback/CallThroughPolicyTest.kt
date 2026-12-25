package com.local.hive.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class CallThroughPolicyTest {
    @Test fun exoPlayerKeepsFocusHandlingWhenNoCallIsOn() {
        assertEquals(true, CallThroughPolicy.handleAudioFocus(callOn = false))
    }

    @Test fun hiveHoldsTheMusicThroughACall() {
        // During a call Hive must stop ceding to focus, so ExoPlayer's own handling is turned off.
        assertEquals(false, CallThroughPolicy.handleAudioFocus(callOn = true))
    }

    @Test fun entersOnTheWayIntoACall() {
        assertEquals(
            CallThroughPolicy.Transition.Enter,
            CallThroughPolicy.transition(callOn = true, holdingThroughCall = false),
        )
    }

    @Test fun exitsOnTheWayOutOfACall() {
        assertEquals(
            CallThroughPolicy.Transition.Exit,
            CallThroughPolicy.transition(callOn = false, holdingThroughCall = true),
        )
    }

    @Test fun noEdgeWhenAlreadyInTheRightState() {
        // Already holding through a still-ongoing call, and the plain no-call resting state.
        assertEquals(
            CallThroughPolicy.Transition.None,
            CallThroughPolicy.transition(callOn = true, holdingThroughCall = true),
        )
        assertEquals(
            CallThroughPolicy.Transition.None,
            CallThroughPolicy.transition(callOn = false, holdingThroughCall = false),
        )
    }
}
