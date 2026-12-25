package com.local.hive.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLogTest {
    private val aa = CarLog.ANDROID_AUTO

    @Test fun `anyAndroidAuto is false for an empty or non-car controller set`() {
        assertFalse(CarLog.anyAndroidAuto(emptyList()))
        assertFalse(CarLog.anyAndroidAuto(listOf("com.local.hive.mobile", "com.google.android.apps.wear.companion")))
    }

    @Test fun `anyAndroidAuto is true whenever Android Auto is present`() {
        assertTrue(CarLog.anyAndroidAuto(listOf(aa)))
        assertTrue(CarLog.anyAndroidAuto(listOf("com.local.hive.mobile", aa)))
        assertTrue(CarLog.anyAndroidAuto(listOf(aa, aa))) // several Android Auto controllers at once
    }

    @Test fun `connecting while already connected stays connected and is not a disconnect`() {
        val t = CarLog.carTransition(wasConnected = true, androidAutoNow = true)
        assertTrue(t.connected)
        assertFalse(t.becameDisconnected)
    }

    @Test fun `the last Android Auto controller leaving is the one disconnect moment`() {
        val t = CarLog.carTransition(wasConnected = true, androidAutoNow = false)
        assertFalse(t.connected)
        assertTrue(t.becameDisconnected)
    }

    @Test fun `staying disconnected never re-reports a disconnect`() {
        val t = CarLog.carTransition(wasConnected = false, androidAutoNow = false)
        assertFalse(t.connected)
        assertFalse(t.becameDisconnected)
    }

    @Test fun `first connect flips to connected without a disconnect`() {
        val t = CarLog.carTransition(wasConnected = false, androidAutoNow = true)
        assertTrue(t.connected)
        assertFalse(t.becameDisconnected)
    }

    @Test fun `many connects with no disconnects cannot latch (self-healing) once controllers clear`() {
        // Simulate the real log: lots of connects (each recomputed from the live set => still connected),
        // then the controllers actually clear => exactly one becameDisconnected, no drift.
        var connected = false
        var disconnects = 0
        repeat(20) {
            val t = CarLog.carTransition(connected, androidAutoNow = true)
            connected = t.connected
            if (t.becameDisconnected) disconnects++
        }
        assertTrue(connected)
        // Controllers all gone now (live set empty):
        val gone = CarLog.carTransition(connected, androidAutoNow = false)
        connected = gone.connected
        if (gone.becameDisconnected) disconnects++
        assertFalse(connected)
        assertEquals(1, disconnects)
    }
}
