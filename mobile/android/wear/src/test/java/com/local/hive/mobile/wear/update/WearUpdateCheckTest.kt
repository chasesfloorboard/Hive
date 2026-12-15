package com.local.hive.mobile.wear.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The watch updater's decision logic: parse HiveWear.json, and decide whether it's newer than installed. */
class WearUpdateCheckTest {
    @Test fun parsesAWellFormedRelease() {
        val u = WearUpdateCheck.parse(
            """{"versionCode":332,"versionName":"3.0.170","size":29360128,"sha256":"abc123"}""",
        )
        assertEquals(332L, u!!.versionCode)
        assertEquals("3.0.170", u.versionName)
        assertEquals(29360128L, u.size)
        assertEquals("abc123", u.sha256)
    }

    @Test fun rejectsGarbageSoA404PageCantCrashTheCheck() {
        assertNull(WearUpdateCheck.parse("<!DOCTYPE html><html>Not Found</html>"))
        assertNull(WearUpdateCheck.parse(""))
        assertNull(WearUpdateCheck.parse("{}"))
    }

    @Test fun rejectsAReleaseMissingTheIntegrityFields() {
        // No size/sha256 means we can't verify the download, so it isn't a usable update.
        assertNull(WearUpdateCheck.parse("""{"versionCode":332,"versionName":"3.0.170"}"""))
        assertNull(WearUpdateCheck.parse("""{"versionCode":0,"size":1,"sha256":"x"}"""))
    }

    @Test fun onlyAStrictlyHigherVersionCodeIsNewer() {
        assertTrue(WearUpdateCheck.isNewer(installed = 331, remote = 332))
        assertFalse(WearUpdateCheck.isNewer(installed = 332, remote = 332)) // same build, no reinstall loop
        assertFalse(WearUpdateCheck.isNewer(installed = 333, remote = 332)) // never downgrade
    }
}
