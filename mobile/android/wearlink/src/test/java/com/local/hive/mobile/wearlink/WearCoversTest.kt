package com.local.hive.mobile.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WearCoversTest {
    @Test fun `a song's cover key ignores case and spacing, and differs between songs`() {
        assertEquals(WearCovers.key("COWBOY", "Tyler, The Creator"), WearCovers.key(" cowboy", "tyler, the creator "))
        assertNotEquals(WearCovers.key("COWBOY", "Tyler, The Creator"), WearCovers.key("STICKY", "Tyler, The Creator"))
    }

    @Test fun `the key reads back from a cover path only`() {
        val k = WearCovers.key("A", "B")
        assertEquals(k, WearCovers.keyOf(WearCovers.path(k)))
        assertNull(WearCovers.keyOf("/hive/now_playing"))
    }
}
