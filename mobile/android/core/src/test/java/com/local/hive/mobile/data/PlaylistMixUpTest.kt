package com.local.hive.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistMixUpTest {
    private val inWindow = PlaylistMixUp.FROM_MS + 3_600_000
    private fun t(id: Long, folder: String, at: Long = inWindow) =
        Track(id, "Song $id", "Artist", "Album", "", 0, 200_000, 0, 0, 0, "", folder, "$id.flac", at, 0)

    @Test
    fun unlikedPlaylistSongsTheBugBroughtInAreFound() {
        val library = listOf(t(1, "Music/A/Saving Up"), t(2, "Music/B/girl$"), t(3, "Music/C/Mourn"))
        val found = PlaylistMixUp.candidates(library, loved = setOf(3), inPlaylists = setOf(1, 2, 3))
        assertEquals(setOf(1L, 2L), found.map { it.id }.toSet())
    }

    @Test
    fun likedSongsAlbumDownloadsSongsOutsidePlaylistsAndOtherDaysAreKept() {
        val album = (10L..13L).map { t(it, "Music/Corbin/Mourn") } // a whole album downloaded then
        val library = album + listOf(
            t(20, "Music/D/Single"),                                  // not in any playlist
            t(21, "Music/E/Old", at = PlaylistMixUp.FROM_MS - 1),     // before the bug
            t(22, "Music/F/New", at = PlaylistMixUp.UNTIL_MS + 1),    // after
            t(23, "Music/G/Liked"),                                   // liked
        )
        val found = PlaylistMixUp.candidates(library, loved = setOf(23), inPlaylists = library.map { it.id }.toSet() - 20)
        assertEquals(emptyList<Long>(), found.map { it.id })
    }
}
