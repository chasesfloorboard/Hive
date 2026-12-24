package com.local.hive.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Test

class TrimSyncTest {

    // ---- the PC has a trim, the phone is not mid-edit ----

    @Test fun adoptsPcTrimWhenPhoneHasNone() {
        assertEquals(TrimSync.Action.Adopt(83_000L, 0L), TrimSync.decide("83", "", null, null, rowPending = false))
    }

    @Test fun adoptsPcStartAndStop() {
        assertEquals(TrimSync.Action.Adopt(5_000L, 90_000L), TrimSync.decide("5", "1:30", null, null, rowPending = false))
    }

    @Test fun keepsWhenPcMatchesTheSettledRow() {
        assertEquals(TrimSync.Action.Keep, TrimSync.decide("83", "", 83_000L, 0L, rowPending = false))
    }

    @Test fun adoptsWhenPcChangedTheSettledRow() {
        assertEquals(TrimSync.Action.Adopt(10_000L, 0L), TrimSync.decide("10", "", 83_000L, 0L, rowPending = false))
    }

    // ---- the PC has no trim ----

    @Test fun clearsAdoptedRowWhenPcRemovedItsTrim() {
        assertEquals(TrimSync.Action.Clear, TrimSync.decide("", "", 83_000L, 0L, rowPending = false))
    }

    @Test fun nothingToDoWhenNeitherSideHasATrim() {
        assertEquals(TrimSync.Action.Keep, TrimSync.decide("", "", null, null, rowPending = false))
        assertEquals(TrimSync.Action.Keep, TrimSync.decide(null, null, null, null, rowPending = false))
    }

    // ---- the phone has a fresh local edit (pending): it must never be clobbered ----

    @Test fun shieldsFreshPhoneTrimWhilePcStillStale() {
        // Phone just set 1:00; the PC hasn't got it yet (still reports nothing).
        assertEquals(TrimSync.Action.Keep, TrimSync.decide("", "", 60_000L, 0L, rowPending = true))
    }

    @Test fun shieldsFreshPhoneTrimWhilePcShowsOldValue() {
        // Phone retargeted to 1:00; the PC still reports the previous 0:30.
        assertEquals(TrimSync.Action.Keep, TrimSync.decide("30", "", 60_000L, 0L, rowPending = true))
    }

    @Test fun settlesWhenPcCatchesUpToThePhoneTrim() {
        assertEquals(TrimSync.Action.Settle, TrimSync.decide("60", "", 60_000L, 0L, rowPending = true))
    }

    @Test fun shieldsFreshPhoneClearWhilePcStillHasTheTrim() {
        // Phone cleared the trim; a cleared edit is held as a (0, 0) pending row until the PC also clears.
        assertEquals(TrimSync.Action.Keep, TrimSync.decide("83", "", 0L, 0L, rowPending = true))
    }

    @Test fun settlesTheClearWhenPcAlsoClears() {
        assertEquals(TrimSync.Action.Settle, TrimSync.decide("", "", 0L, 0L, rowPending = true))
    }

    // ---- format-agnostic: the PC may report seconds or m:ss; a stop at/after the end is "to the end" ----

    @Test fun parsesSecondsAndClockTheSame() {
        assertEquals(TrimSync.Action.Settle, TrimSync.decide("90", "", 90_000L, 0L, rowPending = true))
        assertEquals(TrimSync.Action.Settle, TrimSync.decide("1:30", "", 90_000L, 0L, rowPending = true))
    }

    @Test fun malformedPcValueIsTreatedAsNoTrim() {
        // parseMs returns null for garbage; decide falls back to 0 (no trim) rather than throwing.
        assertEquals(TrimSync.Action.Clear, TrimSync.decide("junk", "junk", 5_000L, 0L, rowPending = false))
    }
}
