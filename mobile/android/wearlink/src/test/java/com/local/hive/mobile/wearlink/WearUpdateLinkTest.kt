package com.local.hive.mobile.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearUpdateLinkTest {
    private val sha = "a".repeat(64)

    @Test fun `the apk channel path carries version, size and checksum and reads back`() {
        val apk = WearUpdateLink.Apk(339, 28_967_656, sha)
        assertEquals(apk, WearUpdateLink.parseApkPath(WearUpdateLink.apkPath(apk)))
        assertNull(WearUpdateLink.parseApkPath("/hive/wear/apk/339/0/$sha"))
        assertNull(WearUpdateLink.parseApkPath("/hive/wear/apk/339/10/not-a-sha"))
        assertNull(WearUpdateLink.parseApkPath("/hive/command"))
    }

    @Test fun `a newer build is sent once, then again only after a while`() {
        assertTrue(WearUpdateLink.shouldSend(watchCode = 334, latest = 339, lastSent = 0, lastSentAt = 0, now = 1_000))
        assertFalse(WearUpdateLink.shouldSend(334, 339, lastSent = 339, lastSentAt = 1_000, now = 2_000))
        assertTrue(WearUpdateLink.shouldSend(334, 339, lastSent = 339, lastSentAt = 1_000, now = 1_000 + WearUpdateLink.RETRY_MS))
        assertFalse(WearUpdateLink.shouldSend(watchCode = 339, latest = 339, lastSent = 0, lastSentAt = 0, now = 1_000))
    }
}
