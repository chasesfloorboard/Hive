package com.local.hive.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NetworkPacingTest {
    @Before fun reset() {
        ForegroundNetwork.resetForTest()
    }

    @Test fun foregroundNetworkTracksInFlightAndGraceTail() {
        assertFalse(ForegroundNetwork.isBusy(nowMs = 1_000L))
        ForegroundNetwork.begin()
        assertTrue(ForegroundNetwork.isBusy(nowMs = 1_000L))
        ForegroundNetwork.end(graceMs = 2_000L, nowMs = 1_500L)
        // Still busy during the grace window after the request finishes.
        assertTrue(ForegroundNetwork.isBusy(nowMs = 3_499L))
        // Quiet once the grace window elapses.
        assertFalse(ForegroundNetwork.isBusy(nowMs = 3_500L))
    }

    @Test fun foregroundPulseExtendsBusyWindow() {
        ForegroundNetwork.pulse(durationMs = 4_000L, nowMs = 5_000L)
        assertTrue(ForegroundNetwork.isBusy(nowMs = 8_999L))
        assertFalse(ForegroundNetwork.isBusy(nowMs = 9_000L))
    }

    @Test fun bandwidthPolicyYieldsInAllModesWhenForegroundIsBusy() {
        for (mode in DownloadSpeedMode.entries) {
            assertEquals(
                BandwidthPolicy.YIELD_BYTES_PER_SEC,
                BandwidthPolicy.effectiveBytesPerSec(mode, foregroundBusy = true, linkDownstreamKbps = 100_000),
            )
        }
    }

    @Test fun bandwidthPolicyScalesAutoToLinkCapacityAndHonorsModesWhenIdle() {
        // 10 Mbps (10_000 kbps) -> 1,250,000 B/s * 55% = 687,500 B/s.
        assertEquals(
            687_500L,
            BandwidthPolicy.effectiveBytesPerSec(DownloadSpeedMode.Auto, foregroundBusy = false, linkDownstreamKbps = 10_000),
        )
        // Very slow link clamps at AUTO_MIN_BYTES_PER_SEC.
        assertEquals(
            BandwidthPolicy.AUTO_MIN_BYTES_PER_SEC,
            BandwidthPolicy.effectiveBytesPerSec(DownloadSpeedMode.Auto, foregroundBusy = false, linkDownstreamKbps = 1_000),
        )
        // Gigabit link clamps at AUTO_MAX_BYTES_PER_SEC.
        assertEquals(
            BandwidthPolicy.AUTO_MAX_BYTES_PER_SEC,
            BandwidthPolicy.effectiveBytesPerSec(DownloadSpeedMode.Auto, foregroundBusy = false, linkDownstreamKbps = 1_000_000),
        )
        // Unknown link falls back to AUTO_FALLBACK_BYTES_PER_SEC.
        assertEquals(
            BandwidthPolicy.AUTO_FALLBACK_BYTES_PER_SEC,
            BandwidthPolicy.effectiveBytesPerSec(DownloadSpeedMode.Auto, foregroundBusy = false, linkDownstreamKbps = 0),
        )
        // Gentle caps at 512 KB/s, Fast is unlimited (0) when idle.
        assertEquals(
            BandwidthPolicy.GENTLE_BYTES_PER_SEC,
            BandwidthPolicy.effectiveBytesPerSec(DownloadSpeedMode.Gentle, foregroundBusy = false, linkDownstreamKbps = 100_000),
        )
        assertEquals(
            0L,
            BandwidthPolicy.effectiveBytesPerSec(DownloadSpeedMode.Fast, foregroundBusy = false, linkDownstreamKbps = 100_000),
        )
    }

    @Test fun bandwidthPacerSleepsAtTargetRateAndWakesImmediatelyWhenLimitLifted() {
        var clock = 0L
        var sleptMs = 0L
        var limit = 100_000L // 100 KB/s
        val pacer = BandwidthPacer(
            rateBytesPerSec = { limit },
            nowMs = { clock },
            sleepMs = { ms -> sleptMs += ms; clock += ms },
        )
        // Consume 100,000 bytes in 10 KB chunks at 100 KB/s -> should take ~750-1000ms (accounting for 25KB burst).
        repeat(10) { pacer.consume(10_000) }
        assertTrue("expected pacing sleep >= 700ms, got $sleptMs", sleptMs >= 700L)
        assertTrue("expected pacing sleep <= 1100ms, got $sleptMs", sleptMs <= 1100L)

        // Switching to unlimited (0) immediately stops sleeping.
        val before = sleptMs
        limit = 0L
        repeat(10) { pacer.consume(64_000) }
        assertEquals(before, sleptMs)
    }
}
