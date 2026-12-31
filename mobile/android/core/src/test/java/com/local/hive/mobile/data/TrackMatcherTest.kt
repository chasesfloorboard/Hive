package com.local.hive.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File

class TrackMatcherTest {
    private fun c(key: String, title: String, artist: String, durationMs: Long = 200_000, albumArtist: String = "") =
        TrackMatcher.Candidate(key, title, artist, albumArtist, durationMs)

    @Test fun aSingleAndTheSameSongOnItsAlbumGoToTheRightCopy() {
        val index = TrackMatcher.Index(listOf(
            TrackMatcher.Candidate("single", "Music", "underscores", "underscores", 180_000, "Music - Single"),
            TrackMatcher.Candidate("album", "Music", "underscores", "underscores", 180_000, "U"),
        ))
        assertEquals("album", index.match("Music", "underscores", "", 180_000, "U")?.key)
        assertEquals("single", index.match("Music", "underscores", "", 180_000, "Music - Single")?.key)
        // No album known: the closest length decides, as before.
        assertTrue(index.match("Music", "underscores", "", 180_000) != null)
    }

    @Test fun strictAlbumNeverPairsAcrossADifferentRelease() {
        // The bug: downloading "King of the Mischievous South" paired its tracks to the loved+rated
        // "...Vol. 2" copies (same title, artist and length), so Vol. 2's loves/ratings bled across.
        val vol2 = TrackMatcher.Candidate("vol2", "COLE PIMP", "Denzel Curry", "Denzel Curry", 200_000, "King Of The Mischievous South Vol. 2")
        val index = TrackMatcher.Index(listOf(vol2))
        // Lenient (default) still matches across albums — history mapping and streamed lookups rely on it.
        assertEquals("vol2", index.match("COLE PIMP", "Denzel Curry", "", 200_000, "KING OF THE MISCHIEVOUS SOUTH")?.key)
        // Sync pairing is release-scoped: a KNOWN-different album never pairs.
        assertNull(index.match("COLE PIMP", "Denzel Curry", "", 200_000, "KING OF THE MISCHIEVOUS SOUTH", strictAlbum = true))
        assertTrue(index.matches("COLE PIMP", "Denzel Curry", "", 200_000, "KING OF THE MISCHIEVOUS SOUTH", strictAlbum = true).isEmpty())
        // The same release still pairs (case/punctuation/diacritics folded).
        assertEquals("vol2", index.match("COLE PIMP", "Denzel Curry", "", 200_000, "king of the mischievous south vol 2", strictAlbum = true)?.key)
        // A blank album on either side can't be proven different, so it still pairs (untagged files sync).
        assertEquals("vol2", index.match("COLE PIMP", "Denzel Curry", "", 200_000, "", strictAlbum = true)?.key)
        assertTrue(TrackMatcher.differentAlbum("OK Computer", "OK NOT OK"))
        assertTrue(!TrackMatcher.differentAlbum("OK Computer", ""))
        assertTrue(!TrackMatcher.differentAlbum("OK Computer", "ok computer"))
    }

    @Test fun matchesAcrossFeatCreditsAndPunctuation() {
        val index = TrackMatcher.Index(listOf(c("pc1", "Together (feat. Nikki Nair, Jessy Lanza & Prentiss)", "The Avalanches")))
        assertEquals("pc1", index.match("Together", "The Avalanches", "", 201_000)?.key)
    }

    @Test fun multiArtistTagsOverlap() {
        // Samsung Music showed "Flume/KUČKA/SOPHIE"; Hive may hold just the lead artist.
        val index = TrackMatcher.Index(listOf(c("pc1", "Voices", "Flume")))
        assertEquals("pc1", index.match("Voices", "Flume/KUČKA/SOPHIE", "", 200_000)?.key)
    }

    @Test fun differentArtistWithSameTitleDoesNotMatch() {
        val index = TrackMatcher.Index(listOf(c("pc1", "Black", "Sevdaliza")))
        assertNull(index.match("Black", "Pearl Jam", "", 343_000))
    }

    @Test fun durationPicksBetweenVersions() {
        val index = TrackMatcher.Index(listOf(c("studio", "Debaser", "Pixies", 172_000), c("live", "Debaser", "Pixies", 260_000)))
        assertEquals("live", index.match("Debaser", "Pixies", "", 258_500)?.key)
        assertEquals("studio", index.match("Debaser", "Pixies", "", 171_000)?.key)
    }

    @Test fun farOffDurationIsADifferentRecording() {
        val index = TrackMatcher.Index(listOf(c("pc1", "Huge", "Boris", 201_000)))
        assertNull(index.match("Huge", "Boris", "", 600_000))
    }

    @Test fun unicodeTitlesNormalize() {
        val index = TrackMatcher.Index(listOf(c("pc1", "James Bonb D - Nipples", "Orange Doll 橘娃娃")))
        assertEquals("pc1", index.match("James Bonb D - Nipples", "Orange Doll 橘娃娃", "", 200_000)?.key)
        assertEquals("beyonce", TrackMatcher.normalize("Beyoncé"))
    }

    /** The vectors Hive's own matcher (app/main/song-match.js) is tested with: both must agree. */
    @Test fun agreesWithHiveOnSharedVectors() {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "test/fixtures/song-match-vectors.json") }.first { it.exists() }
        val root = Json.parseToJsonElement(file.readText()) as JsonObject
        for (pair in root["normalize"]!!.jsonArray) {
            val (input, expected) = pair.jsonArray.map { it.jsonPrimitive.content }
            assertEquals(input, expected, TrackMatcher.normalize(input))
        }
        for (case in root["cases"]!!.jsonArray.map { it as JsonObject }) {
            val index = TrackMatcher.Index(case["candidates"]!!.jsonArray.map { row ->
                val r = row.jsonArray
                c(r[0].jsonPrimitive.content, r[1].jsonPrimitive.content, r[2].jsonPrimitive.content, r[4].jsonPrimitive.long, r[3].jsonPrimitive.content)
            })
            val q = case["query"] as JsonArray
            val got = index.match(q[0].jsonPrimitive.content, q[1].jsonPrimitive.content, q[2].jsonPrimitive.content, q[3].jsonPrimitive.long)?.key
            val expected = case["expect"].takeUnless { it is JsonNull }?.jsonPrimitive?.content
            assertEquals(case["name"]!!.jsonPrimitive.content, expected, got)
        }
    }

    @Test fun derivativeMismatchDetectsInstrumentalsCoversAndVariations() {
        assertTrue(hasDerivativeKeywords("All Eyes On Me (Instrumental)"))
        assertTrue(hasDerivativeKeywords("Clipse - All Eyes On Me [Inst]"))
        assertTrue(hasDerivativeKeywords("Song (Acapella)"))
        assertTrue(hasDerivativeKeywords("Song (A Cappella)"))
        assertTrue(hasDerivativeKeywords("Song (Karaoke Version)"))
        assertTrue(hasDerivativeKeywords("Song (Slowed + Reverb)"))
        assertTrue(hasDerivativeKeywords("Song (Sped Up)"))
        assertTrue(hasDerivativeKeywords("Song (Nightcore)"))

        // Ambient, regular titles, and musical terms do not trigger
        assertTrue(!hasDerivativeKeywords("All Eyes On Me (feat. Keri Hilson)"))
        assertTrue(!hasDerivativeKeywords("Ambient 1: Music for Airports"))
        assertTrue(!hasDerivativeKeywords("Selected Ambient Works 85-92"))
        assertTrue(!hasDerivativeKeywords("Structures from Silence"))
        assertTrue(!hasDerivativeKeywords("Digital Reverb"))
        assertTrue(!hasDerivativeKeywords("Cover Me"))
        assertTrue(!hasDerivativeKeywords("Instant Karma!"))
        assertTrue(!hasDerivativeKeywords("Recovery"))
        assertTrue(!hasDerivativeKeywords("Discovery"))
        assertTrue(!hasDerivativeKeywords("Undercover"))

        // Mismatches for standard vocal tracks
        assertTrue(isDerivativeMismatch("All Eyes On Me", "All Eyes On Me (Instrumental)"))
        assertTrue(isDerivativeMismatch("All Eyes On Me", "Clipse - All Eyes On Me [Inst]"))
        assertTrue(isDerivativeMismatch("All Eyes On Me (Instrumental)", "All Eyes On Me"))
        assertTrue(!isDerivativeMismatch("All Eyes On Me", "All Eyes On Me (feat. Keri Hilson)"))
        assertTrue(!isDerivativeMismatch("All Eyes On Me (Instrumental)", "Clipse - All Eyes On Me (Instrumental)"))

        // When the user specifically requests an instrumental release, instrumental candidates are allowed
        assertTrue(!isDerivativeMismatch("All Eyes On Me", "All Eyes On Me (Instrumental)", wantedAllowed = true))

        // Clean vs explicit version detection
        assertTrue(hasCleanKeywords("All Eyes on Me (Clean Version)"))
        assertTrue(hasCleanKeywords("All Eyes on Me (Radio Edit)"))
        assertTrue(hasCleanKeywords("All Eyes on Me [Censored]"))
        // The iTunes/Qobuz label that used to slip through (a clean copy downloaded in its place).
        assertTrue(hasCleanKeywords("Wheatus - Teenage Dirtbag (Clean Album Version)"))
        assertTrue(hasCleanKeywords("Teenage Dirtbag (clean album version)"))
        assertTrue(hasCleanKeywords("Teenage Dirtbag (Radio Version)"))
        assertTrue(!hasCleanKeywords("All Eyes on Me"))
        assertTrue(!hasCleanKeywords("Clean Bandit"))
        assertTrue(!hasCleanKeywords("Teenage Dirtbag"))

        // Symbol-masked profanity is a censored (clean) edit, even with no "clean"/"radio" word:
        // J. Cole's "Rich N****z" (clean) vs the uncensored "Rich Niggaz" (explicit).
        assertTrue(hasCleanKeywords("Rich N****z"))
        assertTrue(hasCleanKeywords("F*** tha Police"))
        assertTrue(hasCleanKeywords("S**t"))
        // A single stylised symbol is NOT treated as masking, so real artist/track names are left alone
        // (two-or-more in a row is the censorship signal). This is why "Sh#t" with one '#' wouldn't count.
        assertTrue(!hasCleanKeywords("Rich Niggaz"))
        assertTrue(!hasCleanKeywords("P!nk"))
        assertTrue(!hasCleanKeywords("Ke\$ha"))
        assertTrue(!hasCleanKeywords("A\$AP Rocky"))
        assertTrue(!hasCleanKeywords("Sh#t"))

        // The explicit cut, so the picker can prefer it. The (Album Version) tag alone is not explicit.
        assertTrue(hasExplicitKeywords("Teenage Dirtbag (Explicit)"))
        assertTrue(hasExplicitKeywords("Teenage Dirtbag (Explicit Album Version)"))
        assertTrue(hasExplicitKeywords("03 - Teenage Dirtbag [E]"))
        assertTrue(hasExplicitKeywords("Wheatus - Teenage Dirtbag - Explicit Content"))
        assertTrue(!hasExplicitKeywords("Teenage Dirtbag"))
        assertTrue(!hasExplicitKeywords("Teenage Dirtbag (Album Version)"))
        assertTrue(!hasExplicitKeywords("Teenage Dirtbag (Clean Album Version)"))

        // When standard/explicit is wanted, clean candidate is a mismatch
        assertTrue(isCleanMismatch("All Eyes on Me", "All Eyes on Me (Clean)"))
        assertTrue(isCleanMismatch("All Eyes on Me", "All Eyes on Me (Radio Edit)"))
        // The exact "Rich Niggas" bug: wanting the explicit, a masked candidate is a clean mismatch.
        assertTrue(isCleanMismatch("Rich Niggas", "Rich N****z"))
        assertTrue(!isCleanMismatch("Rich Niggas", "Rich Niggaz"))
        // If clean was explicitly wanted, clean candidate is allowed
        assertTrue(!isCleanMismatch("All Eyes on Me (Clean)", "All Eyes on Me (Clean)"))
    }
}
