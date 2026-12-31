package com.local.hive.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class CallThroughPolicyTest {
    @Test fun exoPlayerKeepsFocusHandlingWhenNoCallIsOn() {
        assertEquals(true, CallThroughPolicy.handleAudioFocus(callOn = false))
    }

    @Test fun hiveTakesOverPlaybackThroughACall() {
        // During a call Hive controls play/pause itself, so ExoPlayer's own focus handling is turned off.
        assertEquals(false, CallThroughPolicy.handleAudioFocus(callOn = true))
    }

    @Test fun entersOnTheWayIntoACall() {
        assertEquals(
            CallThroughPolicy.Transition.Enter,
            CallThroughPolicy.transition(callOn = true, managingThroughCall = false),
        )
    }

    @Test fun exitsOnTheWayOutOfACall() {
        assertEquals(
            CallThroughPolicy.Transition.Exit,
            CallThroughPolicy.transition(callOn = false, managingThroughCall = true),
        )
    }

    @Test fun noEdgeWhenAlreadyInTheRightState() {
        // Already managing a still-ongoing call, and the plain no-call resting state.
        assertEquals(
            CallThroughPolicy.Transition.None,
            CallThroughPolicy.transition(callOn = true, managingThroughCall = true),
        )
        assertEquals(
            CallThroughPolicy.Transition.None,
            CallThroughPolicy.transition(callOn = false, managingThroughCall = false),
        )
    }

    // --- which stream the music rides during a call ---

    @Test fun aCellularCallForcesTheMusicOntoTheVoiceStream() {
        // Telephony force-mutes media and the headset/car drops A2DP, so the voice stream is the only path.
        assertEquals(true, CallThroughPolicy.useVoiceStream(LockPlayerPolicy.AUDIO_MODE_IN_CALL))
    }

    @Test fun aRingingPhoneUsesTheVoiceStream() {
        assertEquals(true, CallThroughPolicy.useVoiceStream(LockPlayerPolicy.AUDIO_MODE_RINGTONE))
    }

    @Test fun aVoipCallKeepsTheMusicOnTheMediaStreamAtFullQuality() {
        // A VoIP call doesn't mute media and leaves A2DP up — no reason to degrade the music.
        assertEquals(false, CallThroughPolicy.useVoiceStream(LockPlayerPolicy.AUDIO_MODE_IN_COMMUNICATION))
    }

    // --- resume-after-the-call ---

    @Test fun resumesAfterACallOnlyWhenWantedAndPaused() {
        assertEquals(true, CallThroughPolicy.shouldResumeOnExit(userWantsPlay = true, currentlyPlaying = false))
    }

    @Test fun doesNotResumeIfTheUserDidNotWantPlay() {
        assertEquals(false, CallThroughPolicy.shouldResumeOnExit(userWantsPlay = false, currentlyPlaying = false))
    }

    @Test fun doesNotReAssertPlayIfAlreadyPlayingThroughTheCall() {
        assertEquals(false, CallThroughPolicy.shouldResumeOnExit(userWantsPlay = true, currentlyPlaying = true))
    }

    // --- intent tracking: Hive's own pause/resume must not read as the user's choice ---

    @Test fun hivesOwnCallPauseDoesNotClearTheUsersPlayIntent() {
        // User was playing; Hive pauses for the call (pendingSelf = false). That change comes back as a
        // USER_REQUEST, but it's consumed and the standing intent stays "play", so the music resumes later.
        val update = CallThroughPolicy.applyPlayWhenReadyChange(
            userWantsPlay = true,
            pendingSelf = false,
            isUserOrRemote = true,
            playWhenReady = false,
        )
        assertEquals(true, update.userWantsPlay)
        assertEquals(true, update.consumedPendingSelf)
    }

    @Test fun aGenuineUserPauseDuringACallClearsThePlayIntent() {
        // No self-change pending: the user really did pause, so don't resume after the call.
        val update = CallThroughPolicy.applyPlayWhenReadyChange(
            userWantsPlay = true,
            pendingSelf = null,
            isUserOrRemote = true,
            playWhenReady = false,
        )
        assertEquals(false, update.userWantsPlay)
        assertEquals(false, update.consumedPendingSelf)
    }

    @Test fun aGenuineUserPlayDuringACallSetsThePlayIntent() {
        val update = CallThroughPolicy.applyPlayWhenReadyChange(
            userWantsPlay = false,
            pendingSelf = null,
            isUserOrRemote = true,
            playWhenReady = true,
        )
        assertEquals(true, update.userWantsPlay)
        assertEquals(false, update.consumedPendingSelf)
    }

    @Test fun aFocusLossPauseLeavesThePlayIntentAlone() {
        // Not a user/remote change (e.g. AUDIO_FOCUS_LOSS): intent is preserved so a later resume is honest.
        val update = CallThroughPolicy.applyPlayWhenReadyChange(
            userWantsPlay = true,
            pendingSelf = null,
            isUserOrRemote = false,
            playWhenReady = false,
        )
        assertEquals(true, update.userWantsPlay)
        assertEquals(false, update.consumedPendingSelf)
    }

    @Test fun aChangeThatDoesNotMatchThePendingSelfValueIsTreatedNormally() {
        // Hive is waiting to see a pause (pendingSelf = false) but a play arrives: that's the user, take it.
        val update = CallThroughPolicy.applyPlayWhenReadyChange(
            userWantsPlay = false,
            pendingSelf = false,
            isUserOrRemote = true,
            playWhenReady = true,
        )
        assertEquals(true, update.userWantsPlay)
        assertEquals(false, update.consumedPendingSelf)
    }
}
