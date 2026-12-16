package com.local.hive.mobile.data

/**
 * A ONE-TIME cleanup of the 3.0.152 "download songs not on this device" bug: it downloaded (through Soulseek)
 * the streamed songs of every playlist, not just the liked songs in Favorites (scoped in 3.0.166). Nothing on
 * the files records where they came from, so the user's own rule picks them out:
 *  1. not liked, and added to the phone between the bug (Dec 11 2026, 17:30 Pacific) and this cleanup's
 *     cut-off -- downloads after the cut-off are never touched, so downloading a whole playlist later is fine;
 *  2. except a whole album that was downloaded (3+ songs with its album tag and album artist) -- kept;
 *  3. except an album with a liked song in the library -- all of that album's songs are kept.
 * Where a file came from isn't recorded (song sync's ledger lists every file on both sides, the bad downloads
 * included, once they reached the PC), so the list is shown for review before anything is deleted.
 */
object PlaylistMixUp {
    const val FROM_MS = 1797039000000L   // 2026-12-11 17:30 Pacific: 3.0.152 went out at 18:01
    const val UNTIL_MS = 1797408000000L  // 2026-12-16 00:00 Pacific: the cut-off; nothing added later is touched
    /** This many songs or more of one album (by its tags) is a whole album: kept. */
    const val WHOLE_ALBUM = 3

    /**
     * The album a song belongs to, by its tags -- not its folder: Soulseek saves every single-song download of
     * an artist into one "Artist/Singles" folder, so grouping by folder made an artist's downloaded singles
     * look like a whole album and kept them all (3.0.187 deleted only 33).
     */
    private fun albumOf(t: Track): String {
        val album = normalise(t.album)
        if (album.isBlank()) return "song:${t.id}"
        return normalise(t.albumArtist.ifBlank { t.artist }) + "\u0000" + album
    }

    fun candidates(
        library: List<Track>,
        loved: Set<Long>,
        fromPc: Set<Long> = emptySet(),
        from: Long = FROM_MS,
        until: Long = UNTIL_MS,
    ): List<Track> {
        val byAlbum = library.groupBy(::albumOf)
        val keptAlbums = byAlbum.filter { (_, songs) -> songs.size >= WHOLE_ALBUM || songs.any { it.id in loved } }.keys
        return library.filter { t ->
            t.dateAdded in from until until && t.id !in loved && t.id !in fromPc && albumOf(t) !in keptAlbums
        }.sortedByDescending { it.dateAdded }
    }
}
