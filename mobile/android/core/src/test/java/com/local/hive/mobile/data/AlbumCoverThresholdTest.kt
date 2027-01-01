package com.local.hive.mobile.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The embedded-cover quality bar [AlbumArtFetcher.coverIsSharpEnough] uses to decide whether to look up a
 * crisper same-release cover online. The soft 600–999 px covers common in ripped/downloaded libraries must
 * be upgraded (not sharp enough); genuinely large covers are kept as-is.
 */
class AlbumCoverThresholdTest {
    @Test fun softSixHundredToNineNineNineCoversAreUpgraded() {
        assertFalse(AlbumArtFetcher.coverIsSharpEnough(600)) // the old bar — no longer "good enough"
        assertFalse(AlbumArtFetcher.coverIsSharpEnough(640)) // the Wham! "Make It Big" case the user hit
        assertFalse(AlbumArtFetcher.coverIsSharpEnough(999))
    }

    @Test fun genuinelyLargeCoversAreKept() {
        assertTrue(AlbumArtFetcher.coverIsSharpEnough(1000)) // at the bar
        assertTrue(AlbumArtFetcher.coverIsSharpEnough(1400)) // an online-grade cover
        assertTrue(AlbumArtFetcher.coverIsSharpEnough(3000))
    }

    @Test fun aCoverlessAlbumIsNotSharpEnough() {
        // 0 px (no embedded cover) must fall to the online lookup, not be mistaken for a kept cover.
        assertFalse(AlbumArtFetcher.coverIsSharpEnough(0))
    }

    /**
     * Grid and list requests must NOT trigger an online Apple Music lookup: a long scroll through a big
     * library would otherwise queue hundreds behind the 2/second throttle and covers stop loading. Only a
     * full-screen / now-playing request (>= [AlbumArtFetcher.ONLINE_LOOKUP_PX], or an unbounded ORIGINAL
     * size) is worth the network fetch.
     */
    @Test fun onlyFullScreenRequestsFetchOnline() {
        assertFalse(AlbumArtFetcher.wantsOnlineLookup(130))  // a 44 dp list row
        assertFalse(AlbumArtFetcher.wantsOnlineLookup(256))  // the old thumbnail bar
        assertFalse(AlbumArtFetcher.wantsOnlineLookup(520))  // a two-column Recently Added grid cell
        assertFalse(AlbumArtFetcher.wantsOnlineLookup(999))
    }

    @Test fun nowPlayingSizedRequestsFetchOnline() {
        assertTrue(AlbumArtFetcher.wantsOnlineLookup(1000))          // at the bar (album-detail header)
        assertTrue(AlbumArtFetcher.wantsOnlineLookup(1440))          // a full-screen now-playing cover
        assertTrue(AlbumArtFetcher.wantsOnlineLookup(Int.MAX_VALUE)) // an unbounded ORIGINAL request
    }
}
