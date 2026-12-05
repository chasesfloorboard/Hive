package com.local.hive.mobile.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The wide-vs-square choice behind [CoverShelf]: square covers scroll, wide editorial art paginates. */
class CoverShelfTest {
    private fun cards(vararg aspects: Float) = aspects.map { ServiceCard("n", "s", "art", "u", it) }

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
}
