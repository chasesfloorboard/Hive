package com.local.hive.mobile.link

import com.local.hive.mobile.data.heartFor
import com.local.hive.mobile.data.StreamLove
import com.local.hive.mobile.data.sameAlbum
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamLovesTest {
    @Test fun keysMatchWhatHiveOnThePcStores() {
        // Keys as Hive's streamLoveKey made them for real liked songs.
        val pc = mapOf(
            ("Calvin Harris, Ellie Goulding" to "Free") to "calvinharris|free",
            ("Skrillex, Varg2™, Eurohead, Whitearmor, swedm®" to "Someone Said") to "skrillex|someonesaid",
            ("Brent Faiyaz" to "four seasons.") to "brentfaiyaz|fourseasons",
            ("Peggy Gou" to "(It Goes Like) Nanana (Edit)") to "peggygou|itgoeslikenananaedit",
            ("Calvin Harris" to "I Need Your Love (feat. Ellie Goulding)") to "calvinharris|ineedyourlove",
            ("KETTAMA" to "It Gets Better (Forever Mix)") to "kettama|itgetsbetterforevermix",
            ("Caribou" to "Melody Day (Four Tet Remix) [feat. Luke Lalonde, Adem & One Little Plane] [Mixed]") to "caribou|melodydayfourtetremixmixed",
            ("Beyoncé & Jay-Z" to "Déjà Vu") to "beyonce|dejavu",
            ("Kanye West feat. Rihanna" to "All of the Lights") to "kanyewest|allofthelights",
            ("Røyksopp" to "Eple") to "ryksopp|eple",
            ("Кино" to "Группа крови") to "кино|группакрови",
        )
        for ((song, key) in pc) assertEquals(key, StreamLoves.key(song.first, song.second))
    }

    @Test fun aMusicBrainzArtistDisambiguationDoesNotBreakTheMatch() {
        // A Soulseek upload tagged from MusicBrainz carries a "(2)"-style disambiguation on the artist; the
        // streaming service (and so the Like) does not. The download must still match the Like it was
        // downloaded to inherit, so both sides have to key the same.
        assertEquals("portishead|roads", StreamLoves.key("Portishead (2)", "Roads"))
        assertEquals("portishead|roads", StreamLoves.key("Portishead", "ROADS"))
        // With features on both sides, keyed on the primary artist + title (features dropped) all the same.
        assertEquals(
            StreamLoves.key("Artist, Guest", "The Song (feat. Other)"),
            StreamLoves.key("Artist (10) & Guest feat. Other", "The Song"),
        )
        // The disambiguation is only stripped as a trailing parenthesised number, not digits inside a name.
        assertEquals("nirvana|something", StreamLoves.key("Nirvana (2)", "Something"))
        assertEquals("blink182|dammit", StreamLoves.key("blink-182", "Dammit"))
    }

    @Test fun aLikeIsOnlyAutoCarriedOntoTheSameRelease() {
        // Same release, written differently: case, punctuation and diacritics folded.
        assertTrue(sameAlbum("King of the Mischievous South, Vol. 2", "KING OF THE MISCHIEVOUS SOUTH VOL. 2"))
        assertTrue(sameAlbum("Café Bleu", "Cafe Bleu"))
        // Different releases must NOT match — the whole point of the fix.
        assertFalse("a later volume is a different album", sameAlbum("King of the Mischievous South, Vol. 1", "King of the Mischievous South, Vol. 2"))
        assertFalse("a deluxe edition is a different album", sameAlbum("Abbey Road", "Abbey Road (Deluxe Edition)"))
        assertFalse("OK Computer vs OKNOTOK", sameAlbum("OK Computer", "OKNOTOK 1997 2017"))
        // A song with no recorded album is never auto-liked (it can still be liked by hand).
        assertFalse(sameAlbum("", "Some Album"))
        assertFalse(sameAlbum("Some Album", ""))
        assertFalse(sameAlbum("", ""))
    }

    @Test fun streamedSongsPlayOnThePcThroughYouTubeMusic() {
        assertEquals("ytm:apple:1689088958", StreamLoves.pathFor("am:1689088958"))
        assertEquals("ytm:spotify:4nb7", StreamLoves.pathFor("sp:4nb7"))
        assertEquals("", StreamLoves.pathFor("pc:abc"))
    }

    @Test fun theHeartFollowsLoveForLibrarySongsAndLikesForStreamedOnes() {
        val likes = mapOf("peggygou|nanana" to StreamLove(loved = true, at = 5), "boris|huge" to StreamLove(loved = false, at = 9))
        assertEquals(true, heartFor("12", "x", "y", setOf(12L), likes, emptySet()))
        assertEquals(false, heartFor("artist:Boris|13", "x", "y", setOf(12L), likes, emptySet()))
        assertEquals(true, heartFor("am:1", "Nanana", "Peggy Gou", emptySet(), likes, emptySet()))
        assertEquals(false, heartFor("sp:2", "Other", "Peggy Gou", emptySet(), likes, emptySet()))
        // A PC song: liked or unliked here wins, else Hive's own Love.
        assertEquals(true, heartFor("pc:p1", "Black", "Pearl Jam", emptySet(), likes, setOf("p1")))
        assertEquals(false, heartFor("pc:p1", "Huge", "Boris", emptySet(), likes, setOf("p1")))
        assertNull(heartFor("radio:x", "Live", "Station", emptySet(), likes, emptySet()))
        assertNull(heartFor("pod:abc", "Episode", "Show", emptySet(), likes, emptySet()))
        assertNull(heartFor(null, "", "", emptySet(), likes, emptySet()))
    }
}
