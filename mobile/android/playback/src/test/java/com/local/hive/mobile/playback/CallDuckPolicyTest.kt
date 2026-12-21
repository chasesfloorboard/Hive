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
}
