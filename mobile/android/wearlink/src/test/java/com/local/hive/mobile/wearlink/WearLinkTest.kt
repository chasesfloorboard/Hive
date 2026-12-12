package com.local.hive.mobile.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WearLinkTest {
    @Test fun `state round-trips through encode and decode`() {
        val state = WearState(
            hasSong = true,
            title = "Boris",
            artist = "Flood",
            isPlaying = true,
            positionMs = 12_000,
            durationMs = 354_000,
            upNext = listOf(WearSong("Billie Jean", "Michael Jackson"), WearSong("Teen Spirit", "Nirvana")),
        )
        val back = WearLink.decode(WearLink.encode(state))
        assertEquals(state, back)
        assertEquals(2, back.upNext.size)
        assertEquals("Billie Jean", back.upNext[0].title)
    }

    @Test fun `the phone's accent colour round-trips so the watch can match it exactly`() {
        val state = WearState(hasSong = true, title = "A", artist = "B", accentArgb = 0xFFA5D86E.toInt())
        assertEquals(0xFFA5D86E.toInt(), WearLink.decode(WearLink.encode(state)).accentArgb)
    }

    @Test fun `an older phone without an accent decodes to 0, the watch's fall-back-to-own signal`() {
        val legacy = """{"hasSong":true,"title":"A","artist":"B"}"""
        assertEquals(0, WearLink.decode(legacy).accentArgb)
    }

    @Test fun `empty or garbage decodes to NONE, never throws`() {
        assertSame(WearState.NONE, WearLink.decode(null))
        assertSame(WearState.NONE, WearLink.decode(""))
        assertSame(WearState.NONE, WearLink.decode("{not valid json"))
        assertFalse(WearLink.decode(null).hasSong)
    }

    @Test fun `a queue song carries its player index so a tap can jump to it`() {
        val state = WearState(
            hasSong = true,
            title = "Now",
            artist = "A",
            upNext = listOf(WearSong("Next", "B", index = 7), WearSong("After", "C", index = 12)),
        )
        val back = WearLink.decode(WearLink.encode(state))
        assertEquals(7, back.upNext[0].index)
        assertEquals(12, back.upNext[1].index)
    }

    @Test fun `a queue song from an older phone without an index defaults to -1, not a wrong jump`() {
        // An older phone's payload has no "index" on its queue songs; it must not look like index 0.
        val legacy = """{"hasSong":true,"title":"X","artist":"Y","upNext":[{"title":"Q","artist":"R"}]}"""
        val back = WearLink.decode(legacy)
        assertEquals(-1, back.upNext[0].index)
    }

    @Test fun `unknown fields are ignored so an older watch survives a newer phone payload`() {
        val forwardCompatible = """{"hasSong":true,"title":"X","artist":"Y","futureField":42,"isPlaying":false}"""
        val back = WearLink.decode(forwardCompatible)
        assertTrue(back.hasSong)
        assertEquals("X", back.title)
    }
}
