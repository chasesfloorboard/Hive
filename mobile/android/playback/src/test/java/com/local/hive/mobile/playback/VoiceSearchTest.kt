package com.local.hive.mobile.playback

import com.local.hive.mobile.data.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class VoiceSearchTest {
    private var nextId = 1L
    private fun t(title: String, artist: String, album: String, n: Int, genre: String = "", albumId: Long = album.hashCode().toLong()) =
        Track(nextId++, title, artist, album, "", albumId, 200_000, n, 1, 2000, genre, "Music", "$title.mp3", 0, 1000)

    private val lib = listOf(
        t("Hey Ya!", "OutKast", "Speakerboxxx/The Love Below", 9, "Hip-Hop"),
        t("Roses", "OutKast", "Speakerboxxx/The Love Below", 12, "Hip-Hop"),
        t("Ms. Jackson", "OutKast", "Stankonia", 3, "Hip-Hop"),
        t("B.O.B.", "OutKast", "Stankonia", 1, "Hip-Hop"),
        t("An Ending (Ascent)", "Brian Eno", "Apollo", 2, "Ambient"),
        t("Deep Blue Day", "Brian Eno", "Apollo", 1, "Ambient"),
    )

    @Test fun anArtistPlaysAllTheirSongsShuffled() {
        val got = VoiceSearch.pick(lib, "play outkast on Hive", random = Random(1))
        assertEquals(4, got.size); assertTrue(got.all { it.artist == "OutKast" })
    }

    @Test fun carAndConversationalPhrasesAreCleaned() {
        val carQueries = listOf(
            "play outkast while I'm driving",
            "can you play sade",
            "could you please play outkast in the car",
            "i want to hear outkast while driving",
            "play some outkast in my car",
            "put on some outkast for my drive",
            "play outkast on the road",
            "start outkast right now",
        )
        for (q in carQueries) {
            val got = VoiceSearch.pick(lib, q, random = Random(1))
            if ("sade" in q) {
                assertTrue(got.isEmpty()) // Sade is not in this mini lib
            } else {
                assertEquals(q, 4, got.size)
                assertTrue(q, got.all { it.artist == "OutKast" })
            }
        }
    }

    @Test fun songAndAlbumWithCarPhrases() {
        assertEquals(listOf("B.O.B.", "Ms. Jackson"), VoiceSearch.pick(lib, "play stankonia while I am driving").map { it.title })
        assertEquals(listOf("Hey Ya!", "Roses"), VoiceSearch.pick(lib, "play hey ya while driving").map { it.title })
    }

    @Test fun favoritesAndLikedSongs() {
        val favIds = setOf(lib[0].id, lib[2].id) // Hey Ya! and Ms. Jackson
        val gotFavs = VoiceSearch.pick(lib, "play my favorites in the car", favorites = favIds, random = Random(1))
        assertEquals(2, gotFavs.size)
        assertTrue(gotFavs.all { it.id in favIds })

        val gotLiked = VoiceSearch.pick(lib, "play liked songs while driving", favorites = favIds, random = Random(1))
        assertEquals(2, gotLiked.size)
        assertTrue(gotLiked.all { it.id in favIds })
    }

    @Test fun anAlbumPlaysInOrder() {
        assertEquals(listOf("B.O.B.", "Ms. Jackson"), VoiceSearch.pick(lib, "Stankonia").map { it.title })
        assertEquals(listOf("B.O.B.", "Ms. Jackson"), VoiceSearch.pick(lib, "play the album Stankonia").map { it.title })
        assertEquals(listOf("B.O.B.", "Ms. Jackson"), VoiceSearch.pick(lib, "play Outkast Stankonia").map { it.title })
    }

    @Test fun artistNotAlbumShufflesArtist() {
        val notAlbum1 = VoiceSearch.pick(lib, "play outkast not an album", random = Random(1))
        assertEquals(4, notAlbum1.size)
        assertTrue(notAlbum1.all { it.artist == "OutKast" })

        val notAlbum2 = VoiceSearch.pick(lib, "play outkast and not an album while driving", random = Random(1))
        assertEquals(4, notAlbum2.size)
        assertTrue(notAlbum2.all { it.artist == "OutKast" })
    }

    @Test fun aSongPlaysFirstThenItsAlbum() {
        assertEquals(listOf("Ms. Jackson", "B.O.B."), VoiceSearch.pick(lib, "ms jackson by outkast").map { it.title })
    }

    @Test fun theAssistantsHintsWinAndAGenreShuffles() {
        assertEquals(listOf("Deep Blue Day", "An Ending (Ascent)"), VoiceSearch.pick(lib, "anything", VoiceSearch.Hint(album = "Apollo")).map { it.title })
        assertEquals(2, VoiceSearch.pick(lib, "ambient").size)
    }

    @Test fun plainMusicShufflesEverythingAndNothingFoundIsEmpty() {
        assertEquals(lib.size, VoiceSearch.pick(lib, "play some music").size)
        assertTrue(VoiceSearch.pick(lib, "nonexistent band").isEmpty())
    }

    @Test fun aSongNotInTheLibraryBecomesAYouTubeMusicStream() {
        // "Hit 'Em Up 2Pac" isn't in the mini library, so the library pick finds nothing...
        assertTrue(VoiceSearch.pick(lib, "play Hit 'Em Up 2Pac").isEmpty())
        // ...and it falls back to a song to stream from YouTube Music, named from the spoken words.
        assertEquals("Hit 'Em Up 2Pac", VoiceSearch.streamFallback("play Hit 'Em Up 2Pac")!!.title)
        // The assistant's own title/artist hints win when it supplies them.
        val hinted = VoiceSearch.streamFallback("play hit em up", VoiceSearch.Hint(artist = "2Pac", title = "Hit 'Em Up"))!!
        assertEquals("Hit 'Em Up", hinted.title)
        assertEquals("2Pac", hinted.artist)
        // "<song> by <artist>" is split into the two.
        val split = VoiceSearch.streamFallback("ms jackson by outkast")!!
        assertEquals("ms jackson", split.title)
        assertEquals("outkast", split.artist)
        // The key is stable for the same words (so its matched YouTube link caches).
        assertEquals(VoiceSearch.streamFallback("ms jackson by outkast")!!.key, split.key)
        // Blank words name nothing to stream.
        assertNull(VoiceSearch.streamFallback("   "))
    }

    // A library the assistant will mishear: a dropped/added letter, a slash heard as a space.
    private val heard = lib + listOf(
        t("Say Yes", "Elliott Smith", "Either/Or", 9, "Indie"),
        t("Between the Bars", "Elliott Smith", "Either/Or", 5, "Indie"),
        t("Angel", "Death Grips", "Government Plates", 3, "Experimental", albumId = 501),
        t("Big House", "Death Grips", "Government Plates", 7, "Experimental", albumId = 501),
    )

    @Test fun aMishearingStillFindsTheAlbum() {
        // "Elliott" heard as "Elliot" (a dropped t); "Either/Or" heard as two words.
        val got = VoiceSearch.pick(heard, "play Elliot Smith Either Or")
        assertEquals(listOf("Between the Bars", "Say Yes"), got.map { it.title }) // album, in track order
        // The exact acceptance case: "Death Grips Government Plates" plays Government Plates.
        assertEquals(listOf("Angel", "Big House"), VoiceSearch.pick(heard, "play death grips government plates").map { it.title })
    }

    @Test fun aConfidentMatchIsPlayedAUnsureOneIsOffered() {
        // Whole request accounted for → Confident (just play it).
        val sure = VoiceSearch.pickBest(heard, "play either or by elliott smith")
        assertEquals(VoiceSearch.Confidence.Confident, sure.confidence)
        assertEquals("Either/Or by Elliott Smith", sure.what)

        // A word misheard badly enough that not all of it lines up → a near miss, named for a "did you mean?".
        val unsure = VoiceSearch.pickBest(heard, "play governor plates by death grips")
        assertEquals(VoiceSearch.Confidence.Unsure, unsure.confidence)
        assertEquals("Government Plates by Death Grips", unsure.what)
        assertEquals(listOf("Angel", "Big House"), unsure.tracks.map { it.title })

        // Nothing in the library is close → None, so the caller streams it instead.
        assertEquals(VoiceSearch.Confidence.None, VoiceSearch.pickBest(heard, "play nocturnal koala xylophone").confidence)
    }

    @Test fun aConfidentSpokenMatchBeatsAShakyAssistantHint() {
        // The assistant's hint only half-matches (a near miss), but the spoken words clearly name an album.
        // The stronger of the two wins, so the shaky hint doesn't bury the good spoken match.
        val got = VoiceSearch.pick(heard, "death grips government plates", VoiceSearch.Hint(artist = "Elliot Zylophone"))
        assertEquals(listOf("Angel", "Big House"), got.map { it.title })
    }

    @Test fun anAlbumlessSongPlaysAloneNotTheWholeCatchAllBucket() {
        // MediaStore files album-less songs under one shared albumId; a matched one must NOT drag the other
        // unrelated album-less songs along as "the rest of its album".
        val loose = listOf(
            t("Loose One", "Rando A", "", 0, albumId = 0),
            t("Loose Two", "Rando B", "", 0, albumId = 0),
        )
        val got = VoiceSearch.pick(lib + loose, "play loose one")
        assertEquals(listOf("Loose One"), got.map { it.title })
    }

    @Test fun aOneWordSubstitutionIsOfferedNotPlayedBlindly() {
        // "wars" is one substitution from "ward" (not a dropped letter) — a near miss, so it's offered as a
        // "did you mean?", not silently played as confident.
        val names = lib + listOf(t("Only Track", "Ward", "Ward", 1))
        assertEquals(VoiceSearch.Confidence.Unsure, VoiceSearch.pickBest(names, "play wars").confidence)
    }

    @Test fun aMisheardArtistStillResolvesToTheirSongs() {
        // "Elliot Smith" (misheard) with no album named → shuffle the artist's songs.
        val got = VoiceSearch.pick(heard, "play elliot smith")
        assertEquals(2, got.size)
        assertTrue(got.all { it.artist == "Elliott Smith" })
    }

    @Test fun geminiGluesItsReplyOntoTheQueryAndWeStripIt() {
        // Real failure (2026-12-24 car-log): the request "Christmas Wrapping" arrived as
        // "Christmas Wrapping.Sure, I can help with that" — Gemini's spoken reply run onto the title with no
        // space. The filler used to drag the match onto a random track that shared words like "i"/"want".
        val garbage = "Christmas Wrapping.Sure, I can help with that"
        assertEquals("Christmas Wrapping", VoiceSearch.clean(garbage))

        // With the song present, the real request plays — not a random song dragged in by the filler.
        val withSong = lib + t("Christmas Wrapping", "The Waitresses", "I Could Rule the World if I Could Only Get the Parts", 1, "New Wave", albumId = 909)
        assertEquals(listOf("Christmas Wrapping"), VoiceSearch.pick(withSong, garbage).map { it.title })

        // Not in the library → the stream fallback searches the real request, not the filler.
        assertNull(VoiceSearch.pickBest(lib, garbage).tracks.firstOrNull())
        assertEquals(VoiceSearch.Confidence.None, VoiceSearch.pickBest(lib, garbage).confidence)
        assertEquals("Christmas Wrapping", VoiceSearch.streamFallback(garbage)!!.title)

        // Other shapes of the same glitch.
        assertEquals("Hey Ya", VoiceSearch.clean("Hey Ya. Sure thing, playing that now"))
        assertEquals("Stankonia", VoiceSearch.clean("play Stankonia, okay I'll play that"))
        assertEquals("Stankonia", VoiceSearch.clean("Stankonia I can help with that"))
    }

    @Test fun titlesThatLookLikeAcknowledgementsAreNotStripped() {
        // No sentence punctuation before the word, so these are the request itself, not an appended reply.
        assertEquals("sure shot", VoiceSearch.clean("play sure shot"))
        assertEquals("ok computer", VoiceSearch.clean("ok computer"))
        assertEquals("alright", VoiceSearch.clean("play alright"))
        assertEquals("here comes the sun", VoiceSearch.clean("play here comes the sun"))
        // Acronym/abbreviation dots are left alone (the request is all that's there; tokenization folds them).
        assertEquals("ms. jackson by outkast", VoiceSearch.clean("ms. jackson by outkast"))
        assertEquals("dopamine chamber by fontaines d.c.", VoiceSearch.clean("play dopamine chamber by fontaines d.c. on hive"))
    }

    @Test fun anAlbumByAnArtistWithDotsPlaysHoweverItIsSpelled() {
        val fontaines = listOf(
            t("Six Shot Morning", "Fontaines D.C.", "Dopamine Chamber", 1, albumId = 77),
            t("Marianne", "Fontaines D.C.", "Dopamine Chamber", 2, albumId = 77),
        )
        val library = lib + fontaines
        for (said in listOf("dopamine chamber by fontaines dc", "Dopamine Chamber by Fontaine's DC", "play dopamine chamber by fontaines d.c. on hive", "dopamine chamber by fontaine dc", "dopamine chamber"))
            assertEquals(said, listOf("Six Shot Morning", "Marianne"), VoiceSearch.pick(library, said).map { it.title })
        assertEquals(listOf("Six Shot Morning", "Marianne"), VoiceSearch.pick(library, "", VoiceSearch.Hint(artist = "Fontaine DC", album = "Dopamine Chamber")).map { it.title })
        assertEquals(listOf("Marianne", "Six Shot Morning"), VoiceSearch.pick(library, "marianne by fontaine dc").map { it.title })
    }
}
