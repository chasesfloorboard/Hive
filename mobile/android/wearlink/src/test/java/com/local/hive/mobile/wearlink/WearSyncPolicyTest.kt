package com.local.hive.mobile.wearlink

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the gentle Wear-sync policy so Hive never goes back to flooding a fragile Bluetooth link.
 * These bounds are the behaviour (how much Hive is allowed to send), not an implementation detail —
 * re-enabling any of them should be a deliberate change that trips these tests.
 */
class WearSyncPolicyTest {
    @Test fun `only a small run-up of covers is kept ahead on the watch`() {
        // One or two at most: enough for the next skip to look sharp, few enough that a reconnect never
        // flushes a pile of large cover assets in one burst.
        assertTrue("covers-ahead must stay light", WearSyncPolicy.COVERS_AHEAD in 0..2)
    }

    @Test fun `asset puts are not marked urgent`() {
        // Urgent jumps the Bluetooth queue and competes with the connection itself.
        assertFalse(WearSyncPolicy.URGENT_ASSETS)
    }

    @Test fun `the watch-app APK is not streamed over the link automatically`() {
        // A multi-MB transfer over a shaky link can knock it out; updates go out of band instead.
        assertFalse(WearSyncPolicy.AUTO_PUSH_WATCH_APK)
    }
}
