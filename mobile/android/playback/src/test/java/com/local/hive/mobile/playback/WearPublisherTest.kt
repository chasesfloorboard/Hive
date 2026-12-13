package com.local.hive.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Test

/** Covers the pure cover-art budget logic that keeps a full-resolution cover inside the watch push cap. */
class WearPublisherTest {
    private val ladder = intArrayOf(92, 85, 78, 70, 62, 55)

    @Test fun `keeps the top quality when it already fits the budget`() {
        val q = WearPublisher.chooseJpegQuality(100_000, ladder) { 10_000 } // every quality fits
        assertEquals(92, q)
    }

    @Test fun `steps down to the first quality under budget`() {
        val sizeByQuality = mapOf(92 to 120_000, 85 to 90_000, 78 to 60_000, 70 to 48_000, 62 to 30_000, 55 to 20_000)
        val q = WearPublisher.chooseJpegQuality(50_000, ladder) { sizeByQuality.getValue(it) }
        assertEquals(70, q) // 92/85/78 are over 50k; 70 is the first that fits
    }

    @Test fun `treats an exact-budget match as fitting`() {
        val q = WearPublisher.chooseJpegQuality(88_000, ladder) { if (it == 92) 88_000 else 50_000 }
        assertEquals(92, q)
    }

    @Test fun `falls back to the lowest quality when nothing fits`() {
        val q = WearPublisher.chooseJpegQuality(1_000, ladder) { 200_000 } // no quality fits
        assertEquals(55, q)
    }
}
