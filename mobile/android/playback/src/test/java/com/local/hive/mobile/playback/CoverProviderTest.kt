package com.local.hive.mobile.playback

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the Wear companion package list: these are the apps that resolve Hive's private cover URI and
 * bridge the art to the watch's media card. A typo here silently brings back "song shows, art is blank",
 * which can't be caught at compile time, so pin the known companions.
 */
class CoverProviderTest {
    @Test fun wearCompanions_includeTheKnownWearAndPixelWatchApps() {
        val companions = CoverProvider.WEAR_COMPANIONS
        // The generic Wear OS app (newer + legacy ids) and the Google Pixel Watch companion.
        assertTrue("missing Wear OS companion", "com.google.android.apps.wear.companion" in companions)
        assertTrue("missing legacy Wear OS app", "com.google.android.wearable.app" in companions)
        assertTrue("missing Pixel Watch companion", "com.google.android.apps.wearables.maestro.companion" in companions)
    }

    @Test fun wearCompanions_hasNoBlankOrDuplicateEntries() {
        val companions = CoverProvider.WEAR_COMPANIONS
        assertTrue("blank package name present", companions.none { it.isBlank() })
        assertTrue("duplicate package names", companions.size == companions.distinct().size)
    }
}
