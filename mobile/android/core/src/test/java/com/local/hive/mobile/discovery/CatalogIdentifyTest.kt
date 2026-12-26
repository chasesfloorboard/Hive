package com.local.hive.mobile.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CatalogIdentifyTest {

    private fun best(title: String, artist: String, vararg cands: CatalogSong) =
        CatalogIdentify.chooseBest(title, artist, cands.toList())

    @Test
    fun takesTheStudioRecordingOverLiveAndSpedUpVariants() {
        val chosen = best(
            "Bohemian Rhapsody", "Queen",
            CatalogSong("Bohemian Rhapsody", "Queen", "A Night at the Opera", "1975"),
            CatalogSong("Bohemian Rhapsody (Live Aid)", "Queen", "Live Aid", "1985"),
            CatalogSong("Bohemian Rhapsody - Sped Up", "Sped Up Songs", "Nightcore Mixes", "2022"),
        )
        assertEquals("A Night at the Opera", chosen?.album)
    }

    @Test
    fun neverIdentifiesTheSongAsAKaraokeOrInstrumentalDerivative() {
        // The only catalogue entry is a karaoke cover: identify nothing (the caller then streams the raw words).
        val chosen = best(
            "Shallow", "Lady Gaga",
            CatalogSong("Shallow (Karaoke Version)", "Karaoke Crew", "Karaoke Chart Hits", "2019"),
            CatalogSong("Shallow (Instrumental)", "Studio Players", "Instrumental Covers", "2019"),
        )
        assertNull(chosen)
    }

    @Test
    fun prefersAProperAlbumOverAGreatestHitsCompilationOfTheSameSong() {
        val chosen = best(
            "Africa", "Toto",
            CatalogSong("Africa", "Toto", "Greatest Hits", "1990"),
            CatalogSong("Africa", "Toto", "Toto IV", "1982"),
        )
        assertEquals("Toto IV", chosen?.album)
    }

    @Test
    fun stillIdentifiesASongThatOnlyAppearsOnACompilation() {
        val chosen = best(
            "Rare Cut", "Some Artist",
            CatalogSong("Rare Cut", "Some Artist", "B-Sides & Rarities", "2001"),
        )
        assertEquals("Rare Cut", chosen?.title)
        assertEquals("Some Artist", chosen?.artist)
    }

    @Test
    fun picksTheRightArtistsRecordingWhenTitlesCollide() {
        val chosen = best(
            "Hello", "Adele",
            CatalogSong("Hello", "Lionel Richie", "Can't Slow Down", "1983"),
            CatalogSong("Hello", "Adele", "25", "2015"),
        )
        assertEquals("Adele", chosen?.artist)
        assertEquals("25", chosen?.album)
    }

    @Test
    fun returnsNothingWhenNoCandidateIsAConfidentMatch() {
        assertNull(
            best(
                "zzxqw plplpl", "",
                CatalogSong("Africa", "Toto", "Toto IV", "1982"),
                CatalogSong("Hold the Line", "Toto", "Toto", "1978"),
            )
        )
    }

    @Test
    fun aTitleOnlyQueryNeedsAStrongTitleMatch() {
        // No spoken artist: a near-exact title is accepted…
        assertEquals(
            "A Night at the Opera",
            best(
                "Bohemian Rhapsody", "",
                CatalogSong("Bohemian Rhapsody", "Queen", "A Night at the Opera", "1975"),
            )?.album
        )
        // …but a title that only partly overlaps is not enough on its own.
        assertNull(
            best(
                "Love", "",
                CatalogSong("Crazy Little Thing Called Love", "Queen", "The Game", "1980"),
            )
        )
    }
}
