package com.local.hive.mobile.wear.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneReachTest {
    @Test
    fun oneMissedCheckDoesNotShowOutOfReachButRechecksSoon() {
        val r = PhoneReach()
        r.missed()
        assertTrue(r.reachable)
        assertEquals(1_000L, r.recheckInMs())
    }

    @Test
    fun twoMissesShowOutOfReachAndTheWatchKeepsLookingForThePhone() {
        val r = PhoneReach()
        r.missed(); r.missed()
        assertFalse(r.reachable)
        assertEquals(3_000L, r.recheckInMs())
        repeat(10) { r.missed() }
        // Never gives up: still rechecks, just less often.
        assertEquals(15_000L, r.recheckInMs())
    }

    @Test
    fun hearingFromThePhoneClearsOutOfReachAtOnce() {
        val r = PhoneReach()
        repeat(5) { r.missed() }
        r.heard()
        assertTrue(r.reachable)
        assertNull(r.recheckInMs())
    }
}
