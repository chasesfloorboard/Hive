package com.local.hive.mobile.data

/**
 * Finding the LOCAL album a streamed album is, so a song or album you reach through a service opens the
 * copy the phone already has instead of the service's own page. "If I have an album downloaded, always
 * take me to the local one."
 *
 * Matches on album name + artist after a light fold (a trailing "(Deluxe)"/"(Remaster)"/"(Expanded)" and
 * the like are ignored, casing/padding too). The single-vs-album distinction is kept by the names
 * themselves — "X" and "X - Single" don't fold together — honouring "a song keeps its exact release".
 */
object LocalAlbumMatch {
    private val FOLD = Regex("""\s*[(\[].*?(deluxe|edition|remaster|version|expanded).*?[)\]]""")
    fun norm(x: String) = x.lowercase().replace(FOLD, "").trim()

    /**
     * The albumId of the local album that is [album] by [artist], or null when the phone doesn't have it.
     * When several local albums share the name, the one whose artist matches wins; a lone same-named album
     * is taken even if the artist text differs (tags vs service metadata), but never an ambiguous several.
     */
    fun idFor(album: String, artist: String, albums: List<AlbumSummary>): Long? {
        if (album.isBlank()) return null
        val here = albums.filter { norm(it.album) == norm(album) }
        return (here.firstOrNull { norm(it.artist) == norm(artist) || norm(artist).startsWith(norm(it.artist)) }
            ?: here.singleOrNull())?.albumId
    }

    /**
     * The local albumId a STREAMED album is, judged by how many of its songs the phone already has.
     * [songAlbumIds] is, in the streamed album's track order, the local albumId each song matched to
     * (null where the phone doesn't have that song). Returns the one local album that at least TWO-THIRDS
     * of the streamed album's songs belong to, so a fully- or mostly-downloaded album resolves to the
     * local copy, while a half-downloaded one keeps the service page (you may still want to download the
     * rest there) and a streamed album that merely shares a song or two with some big local album does
     * not hijack to it. Null when no local album clears that bar.
     */
    fun ownedLocalAlbum(songAlbumIds: List<Long?>): Long? {
        val total = songAlbumIds.size
        if (total == 0) return null
        val (id, n) = songAlbumIds.filterNotNull().groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return null
        return if (n * 3 >= total * 2) id else null
    }
}
