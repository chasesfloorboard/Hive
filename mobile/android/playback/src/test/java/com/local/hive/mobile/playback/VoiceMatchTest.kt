package com.local.hive.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceMatchTest {
    @Test fun tokensSplitOnSeparatorsFoldDiacriticsAndDropConnectors() {
        assertEquals(listOf("either", "or"), VoiceMatch.tokens("Either/Or"))
        assertEquals(listOf("dc"), VoiceMatch.tokens("D.C.")) // a dot inside a word is not a boundary
        assertEquals(listOf("love", "below"), VoiceMatch.tokens("The Love Below")) // "the" dropped
        assertEquals(listOf("bjork"), VoiceMatch.tokens("Björk")) // diacritics folded
        assertEquals(listOf("simon", "garfunkel"), VoiceMatch.tokens("Simon & Garfunkel"))
        assertEquals(listOf("ms", "jackson", "outkast"), VoiceMatch.tokens("ms jackson by outkast")) // "by" dropped
        assertEquals(listOf("the"), VoiceMatch.tokens("The")) // never drop every token
    }

    @Test fun tokenMatchToleratesMishearingsButNotShortCollisions() {
        assertTrue(VoiceMatch.tokenMatch("elliot", "elliott")) // a dropped letter
        assertTrue(VoiceMatch.tokenMatch("fontaine", "fontaines")) // a prefix
        assertTrue(VoiceMatch.tokenMatch("stankonya", "stankonia")) // a near homophone
        assertFalse(VoiceMatch.tokenMatch("governor", "government")) // a real different word
        assertFalse(VoiceMatch.tokenMatch("or", "of")) // short words must be exact
        assertFalse(VoiceMatch.tokenMatch("go", "to"))
    }

    @Test fun editDistanceIsCapped() {
        assertEquals(0, VoiceMatch.editDistance("abc", "abc", 2))
        assertEquals(1, VoiceMatch.editDistance("abc", "abd", 2))
        assertEquals(3, VoiceMatch.editDistance("abc", "xyz", 2)) // cap + 1 when it blows past the cap
    }

    @Test fun scoreRewardsCoverageOfWhatWasSaid() {
        val album = listOf("elliott", "smith", "either", "or")
        // The whole request is accounted for and the album is fully named → the top of the range.
        assertTrue(VoiceMatch.score(listOf("elliot", "smith", "either", "or"), album) >= 1.2)
        // Only part of the request lines up → a middling score.
        val partial = VoiceMatch.score(listOf("elliot", "smith", "governor", "plates"), album)
        assertTrue(partial in 0.4..0.9)
        // Nothing lines up → zero.
        assertEquals(0.0, VoiceMatch.score(listOf("metallica"), album), 0.0)
        assertEquals(0.0, VoiceMatch.score(emptyList(), album), 0.0)
    }

    @Test fun anExactTokenOutranksAFuzzyPrefixCollision() {
        // "war" said → the album literally named "War" beats one merely containing "Warning".
        val exact = VoiceMatch.score(listOf("war"), listOf("u2", "war"))
        val fuzzy = VoiceMatch.score(listOf("war"), listOf("greenday", "warning"))
        assertTrue("exact ($exact) should beat fuzzy ($fuzzy)", exact > fuzzy)
    }

    @Test fun coverageIsTheShareOfSpokenTokensMatched() {
        assertEquals(1.0, VoiceMatch.coverage(listOf("either", "or"), listOf("either", "or", "elliott")), 0.0)
        assertEquals(0.5, VoiceMatch.coverage(listOf("either", "zebra"), listOf("either", "or")), 0.0)
    }
}
