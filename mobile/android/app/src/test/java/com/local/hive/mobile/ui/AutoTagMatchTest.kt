package com.local.hive.mobile.ui

import com.local.hive.mobile.data.Track
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoTagMatchTest {
    private fun t(id: Long, title: String, n: Int, file: String = "$title.mp3") = Track(id, title, "A", "Album", "", 1, 200_000, n, 0, 0, "", "Music", file, 0, 1000)
    private val release = listOf("Intro", "Black (Remastered)", "Jeremy")

    @Test fun numbersASingleDiscFromItsOwnTrackNumbers() {
        // The album names the track number: use it, not the match position; no disc on a single-disc album.
        assertEquals("7" to null, autoTagNumbering(trackNumber = 7, discNumber = 1, matchIndex = 3, multiDisc = false))
    }

    @Test fun multiDiscKeepsEachDiscsOwnNumbersAndWritesTheDisc() {
        assertEquals("1" to "2", autoTagNumbering(trackNumber = 1, discNumber = 2, matchIndex = 14, multiDisc = true))
    }

    @Test fun fallsBackToMatchPositionWhenTheReleaseOmitsTheTrackNumber() {
        assertEquals("5" to null, autoTagNumbering(trackNumber = 0, discNumber = 0, matchIndex = 4, multiDisc = false))
    }

    @Test fun byTrackNumberWhenTheAlbumHasThem() {
        val got = matchRelease(listOf(t(1, "whatever", 2), t(2, "x", 3)), release) { it }
        assertEquals(listOf(1L to 1, 2L to 2), got.map { it.first.id to it.second })
    }

    @Test fun byTitleWithoutNumbers() {
        val got = matchRelease(listOf(t(1, "Jeremy", 0), t(2, "Black", 0)), release) { it }
        assertEquals(setOf(1L to 2, 2L to 1), got.map { it.first.id to it.second }.toSet())
    }

    @Test fun singleTrackMatchesByTitleEvenWhenNumbered() {
        val got = matchRelease(listOf(t(1, "Jeremy", 1)), release) { it }
        assertEquals(listOf(1L to 2), got.map { it.first.id to it.second })
    }

    @Test fun singleTrackMatchesByTrackNumberWhenTitleUnknown() {
        val got = matchRelease(listOf(t(1, "Unknown Song", 2)), release) { it }
        assertEquals(listOf(1L to 1), got.map { it.first.id to it.second })
    }

    @Test fun inOrderAsALastResort() {
        val got = matchRelease(listOf(t(1, "Track 02", 0, "b.mp3"), t(2, "Track 01", 0, "a.mp3")), release) { it }
        assertEquals(listOf(2L to 0, 1L to 1), got.map { it.first.id to it.second })
    }
}
