package com.local.hive.mobile.data

/** One liked song offered for a mosaic: when it was liked, which album it's from, and its picture (null: none). */
data class CoverCandidate(val likedAt: Long, val albumKey: String, val cover: Any?)

/**
 * The covers of the most recently liked songs, one per album, local and streamed songs alike: the Favorites
 * picture. (It used to fill up with local songs first, so a liked streamed song never showed once there were
 * four local favorites.) Songs without a picture are skipped.
 */
fun newestCovers(candidates: List<CoverCandidate>, count: Int = 4): List<Any> =
    candidates.filter { it.cover != null }
        .sortedByDescending { it.likedAt }
        .distinctBy { it.albumKey }
        .take(count)
        .map { it.cover!! }

/** The album a song belongs to, for [CoverCandidate.albumKey]: the same album local or streamed gives the same key. */
fun coverAlbumKey(albumArtist: String, album: String, songKey: String): String =
    if (album.isBlank()) "song:$songKey" else "${albumArtist.trim().lowercase()}\u0000${album.trim().lowercase()}"
