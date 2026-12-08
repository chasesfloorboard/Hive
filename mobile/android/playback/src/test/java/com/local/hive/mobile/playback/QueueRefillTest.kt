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

    @Test fun repeatOffGrowsOnlyASparseResultAtItsEndNeverAChosenAlbumOrPlaylist() {
        // A chosen album/playlist is left exactly as set: more to come, or ended — it never fills with others.
        assertFalse("more songs still to come", QueueRefill.shouldGrow(Player.REPEAT_MODE_OFF, itemCount = 5, hasNext = true))
        assertFalse("a chosen album played to its end just stops", QueueRefill.shouldGrow(Player.REPEAT_MODE_OFF, itemCount = 5, hasNext = false))
        assertFalse("a full playlist played to its end just stops", QueueRefill.shouldGrow(Player.REPEAT_MODE_OFF, itemCount = 30, hasNext = false))
        // A sparse result (a search that came up with one or two songs, a lone song) carries on.
        assertTrue("a lone song with nothing after it", QueueRefill.shouldGrow(Player.REPEAT_MODE_OFF, itemCount = 1, hasNext = false))
        assertTrue("a two-result search with nothing after it", QueueRefill.shouldGrow(Player.REPEAT_MODE_OFF, itemCount = 2, hasNext = false))
    }

    @Test fun repeatAllGrowsALoneSongButLeavesABuiltQueueLooping() {
        // The bug: a single searched song on repeat-all reports hasNext = true (it wraps to itself) yet
        // should still grow instead of looping one song forever.
        assertTrue("a lone song would only loop itself", QueueRefill.shouldGrow(Player.REPEAT_MODE_ALL, itemCount = 1, hasNext = true))
        assertFalse("a real queue is left to loop", QueueRefill.shouldGrow(Player.REPEAT_MODE_ALL, itemCount = 12, hasNext = true))
    }

    @Test fun repeatOneNeverGrows() {
        assertFalse(QueueRefill.shouldGrow(Player.REPEAT_MODE_ONE, itemCount = 1, hasNext = true))
        assertFalse(QueueRefill.shouldGrow(Player.REPEAT_MODE_ONE, itemCount = 8, hasNext = false))
    }
}
