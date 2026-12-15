package com.local.hive.mobile.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaStorePendingTest {
    private val me = "com.local.hive.mobile"

    @Test fun `heals our own finished file`() {
        assertTrue(MediaStorePending.shouldRecover(owner = me, myPackage = me, fileExists = true, length = 7_563_352L))
    }

    @Test fun `heals a row with unknown owner (api 29) when the file is real`() {
        assertTrue(MediaStorePending.shouldRecover(owner = null, myPackage = me, fileExists = true, length = 1L))
    }

    @Test fun `leaves another app's pending file alone`() {
        assertFalse(MediaStorePending.shouldRecover(owner = "com.other.app", myPackage = me, fileExists = true, length = 10L))
    }

    @Test fun `never finalizes a missing or empty file into the library`() {
        assertFalse(MediaStorePending.shouldRecover(owner = me, myPackage = me, fileExists = false, length = 0L))
        assertFalse(MediaStorePending.shouldRecover(owner = me, myPackage = me, fileExists = true, length = 0L))
    }
}
