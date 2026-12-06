package com.local.hive.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The wide-vs-square choice behind [CoverShelf]: square covers scroll, wide editorial art paginates. */
class CoverShelfTest {
    private fun cards(vararg aspects: Float) = aspects.mapIndexed { i, a -> ServiceCard("n", "s", "art", "u$i", a) }

    @Test fun squareCoversStayATileRow() {
        assertFalse(shelfIsWide(cards(1f, 1f, 1f, 1f, 1f)))
    }

    @Test fun wideEditorialBannersBecomeACarousel() {
        assertTrue(shelfIsWide(cards(1.6f, 1.6f, 1.6f))) // Apple's "2026" chart art
        assertTrue(shelfIsWide(cards(2.0f)))             // a single hero banner
    }

    @Test fun theMajorityOfTheShelfDecidesIt() {
        assertTrue(shelfIsWide(cards(1.6f, 1.6f, 1f)))   // 2 of 3 wide → carousel
        assertFalse(shelfIsWide(cards(1.6f, 1f, 1f)))    // 1 of 3 wide → tiles
    }

    @Test fun nearlySquareArtStaysTiles() {
        assertFalse(shelfIsWide(cards(1.2f, 1.2f, 1.2f))) // 1.2 is the cutoff, not past it
    }

    @Test fun emptyShelfIsNotWide() {
        assertFalse(shelfIsWide(emptyList()))
    }

    @Test fun aBrokenAspectNeverCountsAsWide() {
        assertFalse(shelfIsWide(cards(Float.NaN, Float.NaN, Float.NaN)))
        assertFalse(shelfIsWide(cards(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)))
    }

    // shelfLayout: only the Featured hero is a full-width swipe banner; other wide shelves become square tiles.
    @Test fun onlyTheHeroShelfIsABanner() {
        assertEquals(ShelfLayout.HERO_BANNER, shelfLayout(cards(1.6f, 1.6f, 1.6f), hero = true))
    }

    @Test fun aWideChartShelfBecomesSquareTilesNotABanner() {
        // "The Top Songs of 2026": wide chart art, but not the hero → square tiles, 4 across (the user's fix).
        assertEquals(ShelfLayout.WIDE_TILES, shelfLayout(cards(1.6f, 1.6f, 1.6f), hero = false))
    }

    @Test fun albumsAndPlaylistsKeepTheirSquareCovers() {
        assertEquals(ShelfLayout.COVER_TILES, shelfLayout(cards(1f, 1f, 1f), hero = false))
        // Even if flagged hero, square art has no banner to show — it stays cover tiles.
        assertEquals(ShelfLayout.COVER_TILES, shelfLayout(cards(1f, 1f, 1f), hero = true))
    }

    @Test fun fourSquaresFillOneBar() {
        assertEquals(4, WIDE_TILES_PER_ROW)
    }

    // The Featured hero carousel steps forward and loops back to the first banner after the last.
    @Test fun theHeroCarouselAdvancesThenLoopsToTheStart() {
        assertEquals(1, nextBanner(current = 0, count = 3))
        assertEquals(2, nextBanner(current = 1, count = 3))
        assertEquals(0, nextBanner(current = 2, count = 3)) // last → back to the beginning
    }

    @Test fun aLoneBannerNeverRotates() {
        assertEquals(0, nextBanner(current = 0, count = 1))
        assertEquals(0, nextBanner(current = 0, count = 0))
    }

    // The "Popular playlists" home row keeps only square covers; wide chart art is dropped there.
    @Test fun squareCoversAreKeptForThePopularRow() {
        assertTrue(isSquareCover(1f))
        assertTrue(isSquareCover(1.2f))        // at the cutoff, still a cover
        assertTrue(isSquareCover(Float.NaN))   // unknown shape is treated as a cover, not dropped
    }

    @Test fun wideChartArtIsNotASquareCover() {
        assertFalse(isSquareCover(1.7f))       // Apple's wide "Top Songs of 2026" banner
        assertFalse(isSquareCover(2.0f))
    }
}
