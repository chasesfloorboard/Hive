package com.local.hive.mobile.playback

import com.local.hive.mobile.data.Track
import org.junit.Assert.assertEquals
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
}
