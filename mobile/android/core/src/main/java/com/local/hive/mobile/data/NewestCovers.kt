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

/**
 * The album a song belongs to, for [CoverCandidate.albumKey]: the same album, local or streamed, gives the
 * same key, so its cover shows once. A streamed song carries its TRACK artist, which lists the featured
 * guests ("Headliner, Guest"), while the local copy carries the ALBUM artist ("Headliner") — so the key
 * uses the primary artist (before the first comma / "feat."), folding the two together. The album text
 * itself still distinguishes releases (a single stays a single), so two different releases that merely
 * share a title by different artists (one artist's single vs another's, same title) stay apart.
 */
fun coverAlbumKey(albumArtist: String, album: String, songKey: String): String {
    if (album.isBlank()) return "song:$songKey"
    val artist = albumArtist.lowercase()
        .substringBefore(',')
        .substringBefore(" feat.").substringBefore(" feat ")
        .substringBefore(" ft.").substringBefore(" featuring ")
        .trim()
    val name = album.trim().lowercase().replace('\u2019', '\'').replace('\u2018', '\'')
    return "$artist\u0000$name"
}
