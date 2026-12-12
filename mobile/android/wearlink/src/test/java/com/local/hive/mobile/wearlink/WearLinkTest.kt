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

    @Test fun `empty or garbage decodes to NONE, never throws`() {
        assertSame(WearState.NONE, WearLink.decode(null))
        assertSame(WearState.NONE, WearLink.decode(""))
        assertSame(WearState.NONE, WearLink.decode("{not valid json"))
        assertFalse(WearLink.decode(null).hasSong)
    }

    @Test fun `unknown fields are ignored so an older watch survives a newer phone payload`() {
        val forwardCompatible = """{"hasSong":true,"title":"X","artist":"Y","futureField":42,"isPlaying":false}"""
        val back = WearLink.decode(forwardCompatible)
        assertTrue(back.hasSong)
        assertEquals("X", back.title)
    }
}
