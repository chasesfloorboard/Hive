package com.local.hive.mobile.data

/**
 * The 3.0.152 "download songs not on this device" bug: it downloaded the streamed songs of EVERY playlist,
 * not just the liked songs in Favorites (fixed in 3.0.166, which scopes the download to the page you're on).
 * Nothing on the files says where they came from, but the batch has a clear fingerprint, and this picks it
 * out so the user can review and delete it:
 *  - added while that version was out (from Dec 11 2026, 17:30 Pacific, through Dec 14, so downloads that
 *    were still queued when the fix arrived count too);
 *  - in one of the user's playlists (not Favorites) -- that's how it got pulled in;
 *  - not liked;
 *  - not part of a whole album downloaded then: the user downloads albums and singles, which arrive as a
 *    folder of songs together, while the bug brought single songs from scattered albums.
 * A single the user downloaded on purpose in that window and also keeps in a playlist would match too, which
 * is why it's a list to review (everything starts ticked; untick to keep), never an automatic delete.
 */
object PlaylistMixUp {
    const val FROM_MS = 1797039000000L   // 2026-12-11 17:30 Pacific: 3.0.152 went out at 18:01
    const val UNTIL_MS = 1797321600000L  // 2026-12-15 00:00 Pacific: queued downloads had long finished
    /** This many songs or more added together into one album folder is an album the user downloaded. */
    const val ALBUM_DOWNLOAD = 3

    fun candidates(
        library: List<Track>,
        loved: Set<Long>,
        inPlaylists: Set<Long>,
        from: Long = FROM_MS,
        until: Long = UNTIL_MS,
    ): List<Track> {
        val added = library.filter { it.dateAdded in from until until }
        val perFolder = added.groupingBy { it.folder.trim().lowercase() }.eachCount()
        return added.filter { t ->
            t.id !in loved && t.id in inPlaylists && (perFolder[t.folder.trim().lowercase()] ?: 0) < ALBUM_DOWNLOAD
        }.sortedByDescending { it.dateAdded }
    }
}
