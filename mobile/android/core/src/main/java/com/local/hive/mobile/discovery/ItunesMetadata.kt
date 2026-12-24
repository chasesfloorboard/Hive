package com.local.hive.mobile.discovery

import com.local.hive.mobile.art.ArtNet
import com.local.hive.mobile.art.longOf
import com.local.hive.mobile.art.string
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Album metadata from Apple's public, keyless iTunes Search/Lookup API — the same catalogue a user sees on
 * Apple Music, and the same source Hive already uses for cover search and the podcast directory. Chosen for
 * Auto-tag so a search returns the real album (not a stranger's MusicBrainz release with a "(2)" artist
 * disambiguation), its artwork loads instantly from Apple's CDN, and the tracklist carries clean track and
 * disc numbers, the year and the genre — matching what the album looks like on Apple Music.
 *
 * An album's [AlbumHit.id] / [AlbumMeta.id] is its iTunes collectionId. Covers are Apple's artwork template
 * upscaled to a crisp square; a release with none shows the row's placeholder.
 */
class ItunesMetadata(private val base: String = "https://itunes.apple.com") : MetadataProvider {

    override suspend fun searchAlbums(query: String): List<AlbumHit> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isBlank()) return@withContext emptyList()
        val url = "$base/search?media=music&entity=album&limit=25&term=" + ArtNet.enc(q)
        val results = ((ArtNet.limited { ArtNet.getJson(url) } as? JsonObject)?.get("results") as? JsonArray)
            .orEmpty().mapNotNull { it as? JsonObject }
        results.asSequence()
            .filterNot { isJunk(it.string("collectionName").orEmpty(), it.string("artistName").orEmpty()) }
            .mapNotNull { r ->
                val id = r.string("collectionId")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val title = r.string("collectionName")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                AlbumHit(
                    id = id,
                    title = title,
                    artist = r.string("artistName").orEmpty(),
                    year = r.string("releaseDate").orEmpty().take(4),
                    trackCount = r.string("trackCount")?.toIntOrNull() ?: 0,
                    coverUrl = artwork(r.string("artworkUrl100"), 600),
                )
            }
            .distinctBy { it.id }
            .toList()
    }

    override suspend fun album(id: String): AlbumMeta? = withContext(Dispatchers.IO) {
        if (id.isBlank()) return@withContext null
        val url = "$base/lookup?id=$id&entity=song&limit=200"
        val results = ((ArtNet.limited { ArtNet.getJson(url) } as? JsonObject)?.get("results") as? JsonArray)
            .orEmpty().mapNotNull { it as? JsonObject }
        val collection = results.firstOrNull { it.string("wrapperType") == "collection" } ?: return@withContext null
        val albumArtist = collection.string("artistName").orEmpty()
        val tracks = results.filter { it.string("wrapperType") == "track" }.mapNotNull { t ->
            val title = t.string("trackName")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            TrackMeta(
                title = title,
                artist = t.string("artistName").orEmpty().ifBlank { albumArtist },
                trackNumber = t.string("trackNumber")?.toIntOrNull() ?: 0,
                discNumber = t.string("discNumber")?.toIntOrNull() ?: 1,
                durationMs = t.longOf("trackTimeMillis"),
            )
        }.sortedWith(compareBy({ it.discNumber }, { it.trackNumber }))
        AlbumMeta(
            id = id,
            title = collection.string("collectionName").orEmpty(),
            artist = albumArtist,
            year = collection.string("releaseDate").orEmpty().take(4),
            coverUrl = artwork(collection.string("artworkUrl100"), 1200),
            tracks = tracks,
            genre = collection.string("primaryGenreName").orEmpty(),
        )
    }

    /** Apple artwork URLs end in `.../100x100bb.jpg`; swap the size segment for a crisp square from the CDN. */
    private fun artwork(url: String?, size: Int): String =
        url?.takeIf { it.startsWith("https://") }?.replace(Regex("""/\d+x\d+bb\."""), "/${size}x${size}bb.").orEmpty()

    private fun isJunk(album: String, artist: String): Boolean {
        val a = album.lowercase(); val ar = artist.lowercase()
        return JUNK.any { it in a || it in ar }
    }

    private companion object {
        private val JUNK = listOf("karaoke", "tribute", "in the style of", "originally performed by", "instrumental version")
    }
}
