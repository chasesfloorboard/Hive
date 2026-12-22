package com.local.hive.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalAlbumMatchTest {
    private var nextId = 10L
    private fun album(album: String, artist: String) = AlbumSummary(nextId++, album, artist, 2024, 10)

    @Test fun findsTheExactLocalAlbum() {
        val lib = listOf(album("Untrue", "Burial"), album("GNX", "Kendrick Lamar"))
        assertEquals(11L, LocalAlbumMatch.idFor("GNX", "Kendrick Lamar", lib))
    }

    @Test fun foldsADeluxeOrRemasterOntoTheBaseAlbum() {
        val lib = listOf(album("GNX", "Kendrick Lamar"))
        assertEquals(lib[0].albumId, LocalAlbumMatch.idFor("GNX (Deluxe Edition)", "Kendrick Lamar", lib))
        assertEquals(lib[0].albumId, LocalAlbumMatch.idFor("GNX [Remastered]", "Kendrick Lamar", lib))
    }

    @Test fun keepsASingleDistinctFromTheAlbum() {
        // "a song keeps its release": a single is not the album, so it must NOT fold onto one.
        val lib = listOf(album("Nova / Moth", "Someone"))
        assertNull(LocalAlbumMatch.idFor("Nova / Moth - Single", "Someone", lib))
    }

    @Test fun nullWhenThePhoneDoesNotHaveIt() {
        val lib = listOf(album("Untrue", "Burial"))
        assertNull(LocalAlbumMatch.idFor("GNX", "Kendrick Lamar", lib))
    }

    @Test fun blankAlbumIsNoMatch() {
        assertNull(LocalAlbumMatch.idFor("", "Kendrick Lamar", listOf(album("GNX", "Kendrick Lamar"))))
    }

    @Test fun theArtistPicksAmongSameNamedAlbums() {
        val lib = listOf(album("Greatest Hits", "Queen"), album("Greatest Hits", "ABBA"))
        assertEquals(lib[1].albumId, LocalAlbumMatch.idFor("Greatest Hits", "ABBA", lib))
    }

    @Test fun aLoneSameNamedAlbumWinsEvenIfTheArtistTextDiffers() {
        // Service says "Kendrick Lamar, SZA"; the local tag may read just "Kendrick Lamar".
        val lib = listOf(album("GNX", "Kendrick Lamar"))
        assertEquals(lib[0].albumId, LocalAlbumMatch.idFor("GNX", "Kendrick Lamar, SZA", lib))
    }

    @Test fun ambiguousSameNamedWithNoArtistMatchIsLeftAlone() {
        val lib = listOf(album("Hits", "A"), album("Hits", "B"))
        assertNull(LocalAlbumMatch.idFor("Hits", "C", lib))
    }

    // --- ownedLocalAlbum: does the phone already have this streamed album? ---

    @Test fun aFullyDownloadedAlbumResolvesToItsLocalCopy() {
        assertEquals(42L, LocalAlbumMatch.ownedLocalAlbum(listOf(42L, 42L, 42L, 42L)))
    }

    @Test fun mostlyDownloadedCounts() {
        // Three of four songs matched to the same local album (one failed to match on duration).
        assertEquals(42L, LocalAlbumMatch.ownedLocalAlbum(listOf(42L, 42L, 42L, null)))
    }

    @Test fun onlyHalfDownloadedKeepsTheServicePage() {
        // Two of four — you may still want to download the rest there, so don't hijack.
        assertNull(LocalAlbumMatch.ownedLocalAlbum(listOf(42L, null, 42L, null)))
    }

    @Test fun aLoneSharedSongDoesNotHijackToSomeBigLocalAlbum() {
        // Only one of five streamed songs happens to sit on a local album — not "owned".
        assertNull(LocalAlbumMatch.ownedLocalAlbum(listOf(7L, null, null, null, null)))
    }

    @Test fun ownsNothingWhenNoSongMatches() {
        assertNull(LocalAlbumMatch.ownedLocalAlbum(listOf(null, null, null)))
    }

    @Test fun theDominantLocalAlbumWinsAmongMatches() {
        // Three songs on album 42, one stray on 9: still resolves to 42 (3 of 4 ≥ half).
        assertEquals(42L, LocalAlbumMatch.ownedLocalAlbum(listOf(42L, 42L, 9L, 42L)))
    }

    @Test fun emptyAlbumOwnsNothing() {
        assertNull(LocalAlbumMatch.ownedLocalAlbum(emptyList()))
    }

    @Test fun aSingleDownloadedTrackResolves() {
        assertEquals(5L, LocalAlbumMatch.ownedLocalAlbum(listOf(5L)))
    }
}
