package com.local.hive.mobile.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The library payload handed to `library.read` plugins: correct shape, safe content. */
class PluginLibraryTest {
    private fun track(
        id: Long,
        title: String,
        artist: String = "A",
        album: String = "Alb",
        albumArtist: String = "",
        year: Int = 2000,
        genre: String = "",
    ) = Track(
        id = id, title = title, artist = artist, album = album, albumArtist = albumArtist,
        albumId = 1, durationMs = 1000, trackNumber = 1, discNumber = 1, year = year,
        genre = genre, folder = "/secret/path", fileName = "file.mp3", dateAdded = 0, sizeBytes = 1,
    )

    private fun parse(json: String): JsonArray = Json.parseToJsonElement(json) as JsonArray

    @Test
    fun carriesMetadataAndPlayCounts() {
        val json = PluginLibrary.tracksJson(
            listOf(track(1, "Song One", artist = "Nova", year = 2001, genre = "Rock")),
            mapOf(1L to 7),
        )
        val obj = parse(json).single() as JsonObject
        assertEquals("Song One", obj["title"]!!.jsonPrimitive.content)
        assertEquals("Nova", obj["artist"]!!.jsonPrimitive.content)
        assertEquals(2001, obj["year"]!!.jsonPrimitive.int)
        assertEquals("Rock", obj["genre"]!!.jsonPrimitive.content)
        assertEquals(7, obj["plays"]!!.jsonPrimitive.int)
    }

    @Test
    fun playsDefaultToZeroWhenUnknown() {
        val json = PluginLibrary.tracksJson(listOf(track(1, "Untouched")), emptyMap())
        assertEquals(0, (parse(json).single() as JsonObject)["plays"]!!.jsonPrimitive.int)
    }

    @Test
    fun albumArtistFallsBackToArtist() {
        val json = PluginLibrary.tracksJson(listOf(track(1, "S", artist = "Solo", albumArtist = "")), emptyMap())
        assertEquals("Solo", (parse(json).single() as JsonObject)["albumArtist"]!!.jsonPrimitive.content)
    }

    @Test
    fun neverLeaksFilePathsOrIds() {
        val json = PluginLibrary.tracksJson(listOf(track(42, "S")), mapOf(42L to 1))
        assertFalse("file paths must not cross into the sandbox", json.contains("/secret/path"))
        assertFalse(json.contains("file.mp3"))
        // The only keys exposed are safe metadata.
        val keys = (parse(json).single() as JsonObject).keys
        assertEquals(setOf("title", "artist", "album", "albumArtist", "year", "genre", "plays"), keys)
    }

    @Test
    fun escapesQuotesAndSpecialCharacters() {
        val json = PluginLibrary.tracksJson(listOf(track(1, "She said \"hi\"\n\t<ok>")), emptyMap())
        // Must still parse, and round-trip the exact title.
        assertEquals("She said \"hi\"\n\t<ok>", (parse(json).single() as JsonObject)["title"]!!.jsonPrimitive.content)
    }

    @Test
    fun cappedToMaxTracks() {
        val many = (1..(PluginLibrary.MAX_TRACKS + 50)).map { track(it.toLong(), "T$it") }
        assertEquals(PluginLibrary.MAX_TRACKS, parse(PluginLibrary.tracksJson(many, emptyMap())).size)
    }

    @Test
    fun emptyLibraryIsEmptyArray() {
        assertTrue(parse(PluginLibrary.tracksJson(emptyList(), emptyMap())).isEmpty())
    }
}
