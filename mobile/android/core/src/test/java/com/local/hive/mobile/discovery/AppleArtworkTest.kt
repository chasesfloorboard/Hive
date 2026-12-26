package com.local.hive.mobile.discovery

import org.junit.Assert.assertEquals
import org.junit.Test

class AppleArtworkTest {

    @Test fun swapsTheSizeSegmentForTheAskedResolution() {
        assertEquals(
            "https://is1.mzstatic.com/image/thumb/abc/1600x1600bb.jpg",
            appleArtworkUrl("https://is1.mzstatic.com/image/thumb/abc/100x100bb.jpg", 1600),
        )
        assertEquals(
            "https://is1.mzstatic.com/image/thumb/abc/1600x1600bb.jpg",
            appleArtworkUrl("https://is1.mzstatic.com/image/thumb/abc/1200x1200bb.jpg", 1600),
        )
    }

    @Test fun leavesANonAppleOrSizelessUrlAlone() {
        assertEquals("", appleArtworkUrl("", 1600))
        assertEquals("http://example.com/cover.jpg", appleArtworkUrl("http://example.com/cover.jpg", 1600))
        assertEquals(
            "https://example.com/cover.jpg",
            appleArtworkUrl("https://example.com/cover.jpg", 1600),
        )
    }

    @Test fun autoTagEmbedsAtOrBelowTheEditorsCoverCap() {
        // coverJpeg (the tag editor) passes a JPEG through untouched up to 1600 px, re-encoding anything larger.
        // Auto-tag must request at or below that so the crisp cover it fetched is embedded, not re-compressed.
        assertEquals(1600, AUTO_TAG_COVER_PX)
    }
}
