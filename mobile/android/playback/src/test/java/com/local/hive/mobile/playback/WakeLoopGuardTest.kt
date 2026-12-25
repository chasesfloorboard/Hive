package com.local.hive.mobile.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeLoopGuardTest {
    private fun guard() = WakeLoopGuard(windowMs = 90_000L, strikesToTrip = 3, cooldownMs = 90_000L)

    @Test fun `fresh guard suppresses nothing`() {
        assertFalse(guard().suppressed(0L))
    }

    @Test fun `one or two immediate covers do not trip`() {
        val g = guard()
        g.recordImmediateCover(1_000L)
        g.recordImmediateCover(2_000L)
        assertFalse(g.suppressed(2_001L))
    }

    @Test fun `three immediate covers inside the window trip the breaker`() {
        val g = guard()
        g.recordImmediateCover(0L)
        g.recordImmediateCover(20_000L)
        g.recordImmediateCover(49_000L) // matches the observed loop: 3 covers in ~49s
        assertTrue(g.suppressed(49_001L))
    }

    @Test fun `suppression lasts the cooldown then auto-expires`() {
        val g = guard()
        g.recordImmediateCover(0L)
        g.recordImmediateCover(10_000L)
        g.recordImmediateCover(20_000L)
        assertTrue(g.suppressed(20_000L))
        assertTrue(g.suppressed(20_000L + 89_999L))
        assertFalse(g.suppressed(20_000L + 90_000L)) // cooldown elapsed from the trip instant
    }

    @Test fun `covers spread beyond the window never accumulate to a trip`() {
        val g = guard()
        // One cover every 60s: never 3 within a 90s window.
        g.recordImmediateCover(0L)
        g.recordImmediateCover(60_000L)
        g.recordImmediateCover(120_000L)
        g.recordImmediateCover(180_000L)
        assertFalse(g.suppressed(180_001L))
    }

    @Test fun `a healthy show clears strikes so normal use never trips`() {
        val g = guard()
        // Normal wake: one immediate cover (SystemUI's brief transition), then the card stays up.
        g.recordImmediateCover(0L)
        g.recordHealthyShow(1_000L)
        // Next normal wake, later: another lone cover + healthy show. Still far from a trip.
        g.recordImmediateCover(30_000L)
        g.recordHealthyShow(31_000L)
        g.recordImmediateCover(60_000L)
        g.recordHealthyShow(61_000L)
        assertFalse(g.suppressed(61_001L))
    }

    @Test fun `a healthy show lifts an active suppression`() {
        val g = guard()
        g.recordImmediateCover(0L)
        g.recordImmediateCover(1_000L)
        g.recordImmediateCover(2_000L)
        assertTrue(g.suppressed(2_000L))
        g.recordHealthyShow(3_000L)
        assertFalse(g.suppressed(3_000L))
    }

    @Test fun `while suppressed, further covers do not re-arm off the same storm`() {
        val g = guard()
        g.recordImmediateCover(0L)
        g.recordImmediateCover(1_000L)
        g.recordImmediateCover(2_000L) // trips: suppressUntil = 92_000
        // The storm keeps covering during the cooldown; these must be ignored, not stack a new trip.
        g.recordImmediateCover(3_000L)
        g.recordImmediateCover(4_000L)
        g.recordImmediateCover(5_000L)
        assertFalse(g.suppressed(92_000L)) // still exactly the original cooldown, no extension
    }
}
