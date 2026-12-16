package com.local.hive.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistMixUpTest {
    private val inWindow = PlaylistMixUp.FROM_MS + 3_600_000
    // The album is the folder's last part, as Soulseek's Artist/Album folders name it.
    private fun t(id: Long, folder: String, at: Long = inWindow, album: String = folder.substringAfterLast('/'), artist: String = "Artist") =
        Track(id, "Song $id", artist, album, artist, 0, 200_000, 0, 0, 0, "", folder, "$id.flac", at, 0)

    @Test
    fun unlikedSinglesAddedSinceTheBugAreRemoved() {
        val library = listOf(t(1, "Music/Dom Dolla/Saving Up - Single"), t(2, "Music/Peggy Gou/1+1=11 - Single"))
        assertEquals(setOf(1L, 2L), PlaylistMixUp.candidates(library, loved = emptySet()).map { it.id }.toSet())
    }

    @Test
    fun wholeAlbumsAlbumsWithALikedSongLikedSongsAndPcSongsAreKept() {
        val wholeAlbum = (10L..13L).map { t(it, "Music/Calvin Harris/18 Months") }
        val likedAlbum = listOf(t(20, "Music/Corbin/Mourn"), t(21, "Music/Corbin/Mourn"))
        val library = wholeAlbum + likedAlbum + listOf(t(30, "Music/X/Liked - Single"), t(31, "Music/Y/From PC"))
        val found = PlaylistMixUp.candidates(library, loved = setOf(20, 30), fromPc = setOf(31))
        assertEquals(emptyList<Long>(), found.map { it.id })
    }

    @Test
    fun itIsOneTimeOnlySongsAddedInTheBugWindowCount() {
        val library = listOf(
            t(1, "Music/A/Before", at = PlaylistMixUp.FROM_MS - 1),
            t(2, "Music/B/Later playlist download", at = PlaylistMixUp.UNTIL_MS + 1),
        )
        assertEquals(emptyList<Long>(), PlaylistMixUp.candidates(library, loved = emptySet()).map { it.id })
    }

    @Test
    fun anArtistsDownloadedSinglesShareAFolderButAreStillSingles() {
        // Soulseek puts every single of an artist in Artist/Singles: three of them are not a whole album.
        val singles = listOf("Losing It - Single", "Atmosphere - Single", "Take It Off - Single")
            .mapIndexed { i, a -> t(40L + i, "Music/Fisher/Singles", album = a, artist = "Fisher") }
        val wholeAlbum = (50L..53L).map { t(it, "Music/Calvin Harris/18 Months", artist = "Calvin Harris") }
        val found = PlaylistMixUp.candidates(singles + wholeAlbum, loved = emptySet())
        assertEquals(setOf(40L, 41L, 42L), found.map { it.id }.toSet())
    }
}
