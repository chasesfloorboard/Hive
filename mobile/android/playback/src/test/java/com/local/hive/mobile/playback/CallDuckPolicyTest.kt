package com.local.hive.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class CallDuckPolicyTest {
    private fun change(c: Int, call: Boolean) = CallDuckPolicy.onFocusChange(c, call)

    @Test fun gainAlwaysRestores() {
        assertEquals(FocusAction.Restore, change(CallDuckPolicy.GAIN, call = false))
        assertEquals(FocusAction.Restore, change(CallDuckPolicy.GAIN, call = true))
    }

    @Test fun aLastingLossPauses() {
        assertEquals(FocusAction.Pause, change(CallDuckPolicy.LOSS, call = false))
        // Even during a call, a LASTING loss (not the transient a call normally sends) still pauses.
        assertEquals(FocusAction.Pause, change(CallDuckPolicy.LOSS, call = true))
    }

    @Test fun aCallDucksTheTransientLossInsteadOfPausing() {
        assertEquals(FocusAction.Duck, change(CallDuckPolicy.LOSS_TRANSIENT, call = true))
    }

    @Test fun aTransientLossThatIsNotACallStillPauses() {
        // Assistant, call screening, another player's brief grab: not a call, so pause as usual.
        assertEquals(FocusAction.Pause, change(CallDuckPolicy.LOSS_TRANSIENT, call = false))
    }

    @Test fun aMayDuckLossAlwaysDucks() {
        assertEquals(FocusAction.Duck, change(CallDuckPolicy.LOSS_TRANSIENT_CAN_DUCK, call = false))
        assertEquals(FocusAction.Duck, change(CallDuckPolicy.LOSS_TRANSIENT_CAN_DUCK, call = true))
    }

    @Test fun theDuckLevelMatchesTheSystemNavDuck() {
        assertEquals(0.2f, CallDuckPolicy.DUCK_LEVEL, 0f)
    }

    // --- acquire (starting playback) ---

    @Test fun grantedFocusJustPlays() {
        assertEquals(AcquireAction.Play, CallDuckPolicy.onAcquire(focusGranted = true, callOn = false))
        // Even during a call, if the system did grant focus, play normally.
        assertEquals(AcquireAction.Play, CallDuckPolicy.onAcquire(focusGranted = true, callOn = true))
    }

    @Test fun refusedFocusDuringACallPlaysDuckedUnderIt() {
        // A call locks focus so the request is refused — but the user wants the music under the call,
        // not silence. (This is the vc376 regression being fixed: it used to refuse to play here.)
        assertEquals(AcquireAction.PlayDuckedUnderCall, CallDuckPolicy.onAcquire(focusGranted = false, callOn = true))
    }

    @Test fun refusedFocusWithNoCallDoesNotPlay() {
        // No call: a refusal is a genuine denial (another app owns the sound), so don't play.
        assertEquals(AcquireAction.Refuse, CallDuckPolicy.onAcquire(focusGranted = false, callOn = false))
    }
}
