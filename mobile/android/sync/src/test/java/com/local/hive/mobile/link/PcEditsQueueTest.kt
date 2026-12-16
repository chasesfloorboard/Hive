package com.local.hive.mobile.link

import org.junit.Assert.assertEquals
import org.junit.Test

class PcEditsQueueTest {
    @Test
    fun aNewerCoverReplacesAnOlderWaitingOneForTheSameSongs() {
        val first = PcEdits.Cover(listOf("a", "b", "c"), "old.img")
        val back = PcEdits.Cover(listOf("a"), "back.img", back = 0)
        val queue = PcEdits.supersede(listOf(first, back), PcEdits.Cover(listOf("a", "b"), "new.img"))
        // The old front cover now only waits for "c"; the back cover (another slot) is untouched; the new one is last.
        assertEquals(listOf(listOf("c"), listOf("a"), listOf("a", "b")), queue.map { it.pcIds })
        assertEquals(listOf("old.img", "back.img", "new.img"), queue.map { it.file })
    }

    @Test
    fun anOlderCoverWithNoSongsLeftIsDropped() {
        val queue = PcEdits.supersede(listOf(PcEdits.Cover(listOf("a"), "old.img")), PcEdits.Cover(listOf("a"), "new.img"))
        assertEquals(listOf("new.img"), queue.map { it.file })
    }
}
