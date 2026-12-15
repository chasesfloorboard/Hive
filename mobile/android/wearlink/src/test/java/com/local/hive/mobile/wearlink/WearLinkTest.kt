package com.local.hive.mobile.wearlink

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test fun `the fast push packs and unpacks the state, the current cover and the next cover together`() {
        val state = WearState(hasSong = true, title = "T", artist = "A", accentArgb = 0x11223344,
            upNext = listOf(WearSong("Q", "R", 3)))
        val cur = byteArrayOf(1, 2, 3, 4, 5, 6)
        val next = byteArrayOf(7, 8, 9)
        val (back, curBytes, nextBytes) = WearLink.unpack(WearLink.pack(state, cur, next))
        assertEquals(state, back)
        assertArrayEquals(cur, curBytes)
        assertArrayEquals(next, nextBytes)
    }

    @Test fun `a push with no covers unpacks to nulls, and a garbage payload is safe`() {
        val (back, cur, next) = WearLink.unpack(WearLink.pack(WearState(hasSong = true, title = "T", artist = "A"), null, null))
        assertEquals("T", back.title)
        assertNull(cur)
        assertNull(next)
        // A current cover but no next cover round-trips with next == null.
        val (_, c2, n2) = WearLink.unpack(WearLink.pack(WearState(hasSong = true, title = "T", artist = "A"), byteArrayOf(5), null))
        assertArrayEquals(byteArrayOf(5), c2)
        assertNull(n2)
        assertSame(WearState.NONE, WearLink.unpack(byteArrayOf(9, 9)).first) // too short → NONE, no throw
    }

    @Test fun `advanceToNext promotes the first queued song, drops it, and resets progress and accent`() {
        val state = WearState(hasSong = true, title = "Now", artist = "A", positionMs = 12_000, durationMs = 200_000,
            accentArgb = 0x11223344, upNext = listOf(WearSong("Next", "B", 4), WearSong("After", "C", 5)))
        val advanced = WearLink.advanceToNext(state)
        assertEquals("Next", advanced.title)
        assertEquals("B", advanced.artist)
        assertEquals(0L, advanced.positionMs)
        assertEquals(0, advanced.accentArgb)
        assertEquals(listOf(WearSong("After", "C", 5)), advanced.upNext)
    }

    @Test fun `advanceToNext with an empty queue returns the state unchanged`() {
        val state = WearState(hasSong = true, title = "Now", artist = "A", upNext = emptyList())
        assertSame(state, WearLink.advanceToNext(state))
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
