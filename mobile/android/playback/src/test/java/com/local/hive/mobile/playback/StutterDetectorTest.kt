package com.local.hive.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StutterDetectorTest {
    private val IDLE = StutterDetector.STATE_IDLE
    private val BUFFERING = StutterDetector.STATE_BUFFERING
    private val READY = StutterDetector.STATE_READY
    private val ENDED = StutterDetector.STATE_ENDED

    /** Drives a song from idle to playing; returns the detector already in the READY+playing state. */
    private fun playing(d: StutterDetector, t: Long = 0L): StutterDetector {
        d.onState(IDLE, playWhenReady = true, nowMs = t)
        d.onState(BUFFERING, playWhenReady = true, nowMs = t)
        d.onState(READY, playWhenReady = true, nowMs = t)
        return d
    }

    @Test fun `a mid-song rebuffer is reported with its gap length`() {
        val d = playing(StutterDetector())
        assertNull(d.onState(BUFFERING, playWhenReady = true, nowMs = 1_000L))
        assertEquals(400L, d.onState(READY, playWhenReady = true, nowMs = 1_400L))
    }

    @Test fun `the first load of a song is not a stall`() {
        val d = StutterDetector()
        assertNull(d.onState(IDLE, playWhenReady = true, nowMs = 0L))
        assertNull(d.onState(BUFFERING, playWhenReady = true, nowMs = 0L))
        assertNull(d.onState(READY, playWhenReady = true, nowMs = 500L))
    }

    @Test fun `a track change is a load, not a stall`() {
        val d = playing(StutterDetector())
        d.onDiscontinuity() // next song starts
        assertNull(d.onState(BUFFERING, playWhenReady = true, nowMs = 2_000L))
        assertNull(d.onState(READY, playWhenReady = true, nowMs = 2_800L))
    }

    @Test fun `a seek is a load, not a stall`() {
        val d = playing(StutterDetector())
        d.onDiscontinuity() // user scrubbed
        assertNull(d.onState(BUFFERING, playWhenReady = true, nowMs = 5_000L))
        assertNull(d.onState(READY, playWhenReady = true, nowMs = 5_300L))
    }

    @Test fun `buffering while paused is not counted`() {
        val d = playing(StutterDetector())
        // Paused, then it buffers in the background: not a stutter the user hears.
        assertNull(d.onState(BUFFERING, playWhenReady = false, nowMs = 1_000L))
        assertNull(d.onState(READY, playWhenReady = false, nowMs = 1_400L))
    }

    @Test fun `a gap shorter than the audible threshold is ignored`() {
        val d = playing(StutterDetector(minStallMs = 150L))
        assertNull(d.onState(BUFFERING, playWhenReady = true, nowMs = 1_000L))
        assertNull(d.onState(READY, playWhenReady = true, nowMs = 1_100L)) // 100ms < 150ms
    }

    @Test fun `back-to-back stalls are each reported`() {
        val d = playing(StutterDetector())
        assertNull(d.onState(BUFFERING, playWhenReady = true, nowMs = 1_000L))
        assertEquals(300L, d.onState(READY, playWhenReady = true, nowMs = 1_300L))
        assertNull(d.onState(BUFFERING, playWhenReady = true, nowMs = 2_000L))
        assertEquals(500L, d.onState(READY, playWhenReady = true, nowMs = 2_500L))
    }

    @Test fun `ending a pending stall clears it`() {
        val d = playing(StutterDetector())
        d.onState(BUFFERING, playWhenReady = true, nowMs = 1_000L) // stall begins
        assertNull(d.onState(ENDED, playWhenReady = true, nowMs = 1_200L)) // song ended instead
        // A fresh song's load afterwards is not charged the old stall.
        assertNull(d.onState(BUFFERING, playWhenReady = true, nowMs = 1_300L))
        assertNull(d.onState(READY, playWhenReady = true, nowMs = 1_900L))
    }
}
