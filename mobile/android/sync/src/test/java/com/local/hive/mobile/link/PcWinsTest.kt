package com.local.hive.mobile.link

import org.junit.Assert.assertEquals
import org.junit.Test

class PcWinsTest {
    private val before = PcTrack("1", title = "Window", album = "The Glow Pt. 2", year = "2001")

    @Test
    fun aFieldEditedOnBothSidesGoesToThePc() {
        val phone = mapOf("album" to "The Glow, Pt. 2", "title" to "Window (Demo)")
        val base = mapOf("album" to "The Glow Pt. 2", "title" to "Window")
        // The PC renamed the album too (but not the title) since the phone's edit was queued.
        val now = before.copy(album = "The Glow 2")
        assertEquals(mapOf("title" to "Window (Demo)"), PcWins.keep(phone, base, now))
    }

    @Test
    fun differentFieldsOnEachSideBothStick() {
        val phone = mapOf("title" to "Window (Demo)")
        val now = before.copy(album = "The Glow 2") // the PC changed only the album
        assertEquals(phone, PcWins.keep(phone, mapOf("title" to "Window"), now))
    }

    @Test
    fun withoutAKnownBaseOrPcSongThePhonesEditStands() {
        val phone = mapOf("title" to "X", "lyrics" to "la la")
        assertEquals(phone, PcWins.keep(phone, emptyMap(), before.copy(title = "Y")))
        assertEquals(phone, PcWins.keep(phone, mapOf("title" to "Window"), null))
    }
}
