package com.local.hive.mobile.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The account-less Spotify artist page: reading the id from a link, and the top tracks from the embed JSON. */
class SpotifyArtistTest {
    @Test fun artistIdFromLinkOrUri() {
        assertEquals("6fWVd57NKTalqvmjRd2t8Z", Spotify.artistId("https://open.spotify.com/artist/6fWVd57NKTalqvmjRd2t8Z"))
        assertEquals("6fWVd57NKTalqvmjRd2t8Z", Spotify.artistId("https://open.spotify.com/intl-de/artist/6fWVd57NKTalqvmjRd2t8Z?si=abc"))
        assertEquals("6fWVd57NKTalqvmjRd2t8Z", Spotify.artistId("spotify:artist:6fWVd57NKTalqvmjRd2t8Z"))
    }

    @Test fun artistIdRejectsOtherLinks() {
        assertNull(Spotify.artistId("https://open.spotify.com/album/6fWVd57NKTalqvmjRd2t8Z"))
        assertNull(Spotify.artistId("https://open.spotify.com/track/6fWVd57NKTalqvmjRd2t8Z"))
        assertNull(Spotify.artistId("not a link"))
    }

    @Test fun parsesNameImageAndTopTracks() {
        val html = """<script id="__NEXT_DATA__" type="application/json">""" +
            """{"props":{"pageProps":{"state":{"data":{"entity":{"type":"artist","name":"Test Artist",""" +
            """"trackList":[{"uri":"spotify:track:abc123","title":"Song One","subtitle":"Test Artist","duration":200000,"audioPreview":{"url":"https://p.scdn.co/mp3-preview/x"}},""" +
            """{"uri":"spotify:track:def456","title":"Song Two","subtitle":"Test Artist, Guest","duration":180000}],""" +
            """"visualIdentity":{"image":[{"maxWidth":160,"url":"https://i.scdn.co/image/small"},{"maxWidth":640,"url":"https://i.scdn.co/image/big"}]}}}}}}}</script>"""
        val a = Spotify.parseArtist(html, "artist1")!!
        assertEquals("Test Artist", a.name)
        assertEquals("https://i.scdn.co/image/big", a.artwork) // the largest image wins
        assertEquals(2, a.songs.size)
        assertEquals("abc123", a.songs[0].id)
        assertEquals("Song One", a.songs[0].title)
        assertTrue("preview carried through", a.songs[0].previewUrl.startsWith("https://"))
        assertEquals(200000L, a.songs[0].durationMs)
    }

    @Test fun rejectsAnEntityThatIsNotAnArtist() {
        val html = """<script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"data":{"entity":{"type":"album","name":"Some Album"}}}}}}</script>"""
        assertNull(Spotify.parseArtist(html, "x"))
    }

    @Test fun returnsNullWhenThereIsNoEmbedJson() {
        assertNull(Spotify.parseArtist("<html>no next data here</html>", "x"))
    }
}
