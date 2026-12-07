package com.local.hive.mobile.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

/**
 * Builds the JSON array handed to a sandboxed plugin's `Hive.library.getTracks()`
 * (gated by the `library.read` permission).
 *
 * Deliberately carries only the metadata a plugin needs to reason about the library —
 * title, artist, album/album-artist, year, genre and play count (for "rareness") — and
 * never file paths, MediaStore ids or anything that could identify the device or its owner.
 * Pure and dependency-free so it is unit-testable without Android.
 */
object PluginLibrary {
    /** Upper bound on how many tracks are serialised into the WebView, to bound the payload size. */
    const val MAX_TRACKS = 6000

    private fun q(s: String): String = Json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(s))

    fun tracksJson(tracks: List<Track>, plays: Map<Long, Int>): String =
        tracks.asSequence().take(MAX_TRACKS).joinToString(",", "[", "]") { t ->
            buildString {
                append("{\"title\":").append(q(t.title))
                append(",\"artist\":").append(q(t.artist))
                append(",\"album\":").append(q(t.album))
                append(",\"albumArtist\":").append(q(t.displayAlbumArtist))
                append(",\"year\":").append(t.year)
                append(",\"genre\":").append(q(t.genre))
                append(",\"plays\":").append(plays[t.id] ?: 0)
                append("}")
            }
        }
}
