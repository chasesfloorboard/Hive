package com.local.hive.mobile.stream

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How YouTube Music candidates are scored and accepted for a wanted song. The spoken-request cases are the
 * regression guard for the "Hey Google, play …" bug: Google hands over the whole phrase in the title with a
 * blank artist (it drops the "by"), and with no known duration — which used to force artistScore to 0 so
 * nothing was ever acceptable, and the stream failed at 0ms on every try.
 */
class YouTubeMusicMatchTest {
    @Test fun aSpokenPhraseWithTheArtistInTheWordsMatchesTheRealSong() {
        val s = YouTubeMusic.score(
            wantTitle = "Can't Get You Out of My Head Kylie Minogue", wantArtist = "", wantSec = 0,
            title = "Can't Get You Out of My Head", artists = "Kylie Minogue", sec = 223,
        )
        assertTrue("the artist is credited from the spoken words", s.artistScore >= 0.5)
        assertTrue("the real song is acceptable", YouTubeMusic.acceptable(s))
    }

    @Test fun aSpokenPhraseDoesNotMatchAnUnrelatedShortTitle() {
        // "Head" appears in the phrase, but the candidate's title+artist explain almost none of the words,
        // so it must not be accepted on a spurious containment hit.
        val s = YouTubeMusic.score(
            wantTitle = "Can't Get You Out of My Head Kylie Minogue", wantArtist = "", wantSec = 0,
            title = "Head", artists = "Some Other Band", sec = 200,
        )
        assertFalse("an unrelated short title is rejected", YouTubeMusic.acceptable(s))
    }

    @Test fun aKnownArtistAndTitleStillMatchesAsBefore() {
        // The main streaming path (imports with a real artist, title and duration) is unchanged.
        val s = YouTubeMusic.score(
            wantTitle = "Smooth", wantArtist = "Santana", wantSec = 240,
            title = "Smooth (feat. Rob Thomas)", artists = "Santana, Rob Thomas", sec = 239,
        )
        assertTrue("a known artist+title match is still acceptable", YouTubeMusic.acceptable(s))
    }

    @Test fun aWrongArtistForAKnownRequestIsStillRejected() {
        val s = YouTubeMusic.score(
            wantTitle = "Smooth", wantArtist = "Santana", wantSec = 240,
            title = "Smooth", artists = "Completely Different Artist", sec = 240,
        )
        assertFalse("a known request won't accept the wrong artist", YouTubeMusic.acceptable(s))
    }
}
