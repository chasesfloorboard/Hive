package com.local.hive.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class ArtworkDataCacheTest {
    @Test fun localCoverSchemesAreLoadable() {
        // A phone-library cover (MediaStore content URI) and a file path both have bytes to read.
        assertEquals(true, ArtworkDataCache.loadable("content"))
        assertEquals(true, ArtworkDataCache.loadable("file"))
    }

    @Test fun streamedCoverUrlsAreLoadable() {
        // A streamed song's cover is an http(s) URL; Coil's network stack can fetch it for the watch too.
        assertEquals(true, ArtworkDataCache.loadable("http"))
        assertEquals(true, ArtworkDataCache.loadable("https"))
    }

    @Test fun unknownOrMissingSchemesAreNotLoadable() {
        assertEquals(false, ArtworkDataCache.loadable(null))
        assertEquals(false, ArtworkDataCache.loadable("android.resource"))
        assertEquals(false, ArtworkDataCache.loadable(""))
    }
}
