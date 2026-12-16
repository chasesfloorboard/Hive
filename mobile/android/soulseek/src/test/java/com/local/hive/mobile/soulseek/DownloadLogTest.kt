package com.local.hive.mobile.soulseek

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadLogTest {
    private fun e(batch: String, title: String, at: Long) =
        DownloadLog.Entry(batch, "Label $batch", "track", "Artist", "Album", title, "content://media/$title", "Music/Artist/Singles", at)

    @Test
    fun eachTapOfDownloadIsOneBatchNewestFirst() {
        val batches = DownloadLog.group(listOf(e("a", "One", 1), e("b", "Two", 5), e("a", "Three", 3)))
        assertEquals(listOf("b", "a"), batches.map { it.id })
        assertEquals(listOf("One", "Three"), batches[1].entries.map { it.title })
        assertEquals("Label a", batches[1].label)
    }
}
