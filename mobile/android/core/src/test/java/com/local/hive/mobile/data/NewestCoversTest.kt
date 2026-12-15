package com.local.hive.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Test

class NewestCoversTest {
    private fun c(at: Long, album: String, cover: String?) = CoverCandidate(at, album, cover)

    @Test
    fun aNewlyLikedStreamedSongShowsEvenWithFourOlderLocalFavorites() {
        val local = (1..5).map { c(it.toLong(), "local$it", "local$it.jpg") }
        val streamed = c(100, "streamed", "https://art/streamed.jpg")
        assertEquals(listOf("https://art/streamed.jpg", "local5.jpg", "local4.jpg", "local3.jpg"), newestCovers(local + streamed))
    }

    @Test
    fun oneCoverPerAlbumAndSongsWithoutAPictureAreSkipped() {
        val songs = listOf(c(9, "a", "a1"), c(8, "a", "a2"), c(7, "b", null), c(6, "c", "c1"))
        assertEquals(listOf("a1", "c1"), newestCovers(songs))
    }

    @Test
    fun theSameAlbumLocalOrStreamedIsOneAlbum() {
        assertEquals(coverAlbumKey("Artist", "Album", "x"), coverAlbumKey(" artist", "ALBUM ", "y"))
        // No album name: each song stands alone.
        assertEquals(false, coverAlbumKey("Artist", "", "x") == coverAlbumKey("Artist", "", "y"))
    }
}
