package com.local.hive.mobile.playback

import androidx.media3.common.Player
import com.local.hive.mobile.data.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the queue carries on after its last local song: similar songs first, Favorites when none fit. */
class QueueRefillTest {
    private var nextId = 1L
    private fun song(title: String) = Track(nextId++, title, "Artist", "Album", "", 1L, 200_000, 1, 1, 2010, "", "/m", "$title.mp3", 0, 0)

    private val seed = song("seed")
    private val similar = (1..3).map { song("similar $it") }
    private val favorites = (1..3).map { song("fav $it") }

    @Test fun similarSongsPlayFirstWhenThereAreAny() {
        val out = QueueRefill.next(seed.id, mix = similar, favorites = favorites, inQueue = setOf(seed.id))
        assertEquals(similar.map { it.id }, out.map { it.id })
    }

    @Test fun favoritesCarryOnWhenNothingIsCloseEnough() {
        val out = QueueRefill.next(seed.id, mix = emptyList(), favorites = favorites, inQueue = setOf(seed.id))
        assertEquals(favorites.map { it.id }, out.map { it.id })
    }

    @Test fun theSeedAndWhatIsAlreadyQueuedAreNeverRepeated() {
        val queued = setOf(seed.id, similar[0].id)
        val out = QueueRefill.next(seed.id, mix = similar, favorites = favorites, inQueue = queued)
        assertEquals(listOf(similar[1].id, similar[2].id), out.map { it.id })
        assertTrue("seed excluded", out.none { it.id == seed.id })
    }

    @Test fun aRefillIsCappedSoItStaysASmallInsert() {
        val many = (1..500).map { song("m$it") }
        val out = QueueRefill.next(seed.id, mix = many, favorites = emptyList(), inQueue = emptySet(), max = 50)
        assertEquals(50, out.size)
    }

    @Test fun nothingToPlayGivesAnEmptyRefill() {
        assertTrue(QueueRefill.next(seed.id, mix = emptyList(), favorites = emptyList(), inQueue = emptySet()).isEmpty())
    }

    @Test fun onlyASearchStartedQueueEverGrowsNeverAChosenAlbumEpPlaylistOrSong() {
        // A chosen album, EP, playlist or single song is left exactly as set, whatever its size or where
        // it ends -- it never fills with other songs.
        assertFalse("a 12-song album at its end", QueueRefill.shouldGrow(Player.REPEAT_MODE_OFF, itemCount = 12, hasNext = false, fromSearch = false))
        assertFalse("a 3-song EP at its end", QueueRefill.shouldGrow(Player.REPEAT_MODE_OFF, itemCount = 3, hasNext = false, fromSearch = false))
        assertFalse("a 2-song EP at its end", QueueRefill.shouldGrow(Player.REPEAT_MODE_OFF, itemCount = 2, hasNext = false, fromSearch = false))
        assertFalse("a single chosen song at its end", QueueRefill.shouldGrow(Player.REPEAT_MODE_OFF, itemCount = 1, hasNext = false, fromSearch = false))
        assertFalse("a chosen song on repeat-all loops itself", QueueRefill.shouldGrow(Player.REPEAT_MODE_ALL, itemCount = 1, hasNext = true, fromSearch = false))
    }

    @Test fun repeatOffGrowsASearchResultOnlyAtItsEnd() {
        assertFalse("more results still to come", QueueRefill.shouldGrow(Player.REPEAT_MODE_OFF, itemCount = 5, hasNext = true, fromSearch = true))
        assertTrue("a lone search result with nothing after it", QueueRefill.shouldGrow(Player.REPEAT_MODE_OFF, itemCount = 1, hasNext = false, fromSearch = true))
        assertTrue("a search result reached its end", QueueRefill.shouldGrow(Player.REPEAT_MODE_OFF, itemCount = 5, hasNext = false, fromSearch = true))
    }

    @Test fun repeatAllGrowsALoneSearchResultButLeavesABuiltQueueLooping() {
        // A single searched song on repeat-all reports hasNext = true (it wraps to itself) yet should still
        // grow instead of looping one song forever; a real multi-song search result is left to loop.
        assertTrue("a lone search result would only loop itself", QueueRefill.shouldGrow(Player.REPEAT_MODE_ALL, itemCount = 1, hasNext = true, fromSearch = true))
        assertFalse("a real search queue is left to loop", QueueRefill.shouldGrow(Player.REPEAT_MODE_ALL, itemCount = 12, hasNext = true, fromSearch = true))
    }

    @Test fun repeatOneNeverGrows() {
        assertFalse(QueueRefill.shouldGrow(Player.REPEAT_MODE_ONE, itemCount = 1, hasNext = true, fromSearch = true))
        assertFalse(QueueRefill.shouldGrow(Player.REPEAT_MODE_ONE, itemCount = 8, hasNext = false, fromSearch = true))
    }
}
