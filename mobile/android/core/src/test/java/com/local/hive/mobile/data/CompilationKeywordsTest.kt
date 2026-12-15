package com.local.hive.mobile.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the "a song keeps its release" rule: compilations are recognised, real albums are not. */
class CompilationKeywordsTest {
    @Test fun recognisesCompilationsBestOfsAndChartLists() {
        for (name in listOf(
            "Greatest Hits",
            "2Pac - Greatest Hits",
            "The Very Best of Fleetwood Mac",
            "Best Of Bowie",
            "Various Artists - 90s R&B Jams",
            "VA - Ultimate 80s",
            "V.A. - Now Dance",
            "The Essential Michael Jackson",
            "Toto Essentials",
            "Now That's What I Call Music! 50",
            "Number Ones",
            "The Immaculate Collection",
            "Singles Collection",
            "Anthology",
            "ABBA Gold: Greatest Hits",
            "100 Hits of the 80s",
        )) assertTrue("should read as a compilation: $name", hasCompilationKeywords(name))
    }

    @Test fun leavesRealAlbumsAlone() {
        for (name in listOf(
            "All Eyez on Me",
            "Confessions",
            "CLPPNG",
            "Ambient 1: Music for Airports",
            "Illmatic",
            "good kid, m.A.A.d city",
            "The Blueprint",
            "Channel Orange",
            "Toto IV",
            "The Greatest",            // Cat Power's album — "greatest" alone, no "hits"
            "Songs in the Key of Life",
            "Hounds of Love",
        )) assertFalse("should NOT read as a compilation: $name", hasCompilationKeywords(name))
    }
}
