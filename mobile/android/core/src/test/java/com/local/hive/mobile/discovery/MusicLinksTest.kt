package com.local.hive.mobile.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicLinksTest {
    private val songs = """
        {"resultCount":3,"results":[
          {"wrapperType":"track","kind":"song","artistName":"Tyler, The Creator","trackName":"BOYFRIEND (Remix)","collectionName":"Singles","trackTimeMillis":200000,"trackViewUrl":"https://music.apple.com/us/album/x/1?i=9&uo=4"},
          {"wrapperType":"track","kind":"song","artistName":"Tyler, The Creator","trackName":"COWBOY","collectionName":"CHROMAKOPIA","trackTimeMillis":152000,"trackViewUrl":"https://music.apple.com/us/album/cowboy/1772364192?i=1772364201&uo=4"},
          {"wrapperType":"track","kind":"song","artistName":"Somebody Else","trackName":"Cowboy","collectionName":"Other","trackTimeMillis":152000,"trackViewUrl":"https://music.apple.com/us/album/other/2?i=3&uo=4"}
        ]}
    """.trimIndent()

    @Test
    fun findsTheSongItselfByTitleAndArtistAndDropsAppleTracking() {
        val hit = MusicLinkParse.pickSong(MusicLinkParse.itunes(songs, album = false), "Tyler, The Creator", "Cowboy", "CHROMAKOPIA", 151_500)
        assertEquals("https://music.apple.com/us/album/cowboy/1772364192?i=1772364201", hit?.url)
    }

    @Test
    fun noLinkRatherThanTheWrongSong() {
        assertNull(MusicLinkParse.pickSong(MusicLinkParse.itunes(songs, album = false), "Tyler, The Creator", "SORRY NOT SORRY", "", 0))
        assertNull(MusicLinkParse.pickSong(MusicLinkParse.itunes("not json", album = false), "A", "B", "", 0))
    }

    @Test
    fun findsTheAlbumPage() {
        val albums = """{"results":[
            {"wrapperType":"collection","artistName":"Tyler, The Creator","collectionName":"CHROMAKOPIA","collectionViewUrl":"https://music.apple.com/us/album/chromakopia/1772364192?uo=4"},
            {"wrapperType":"collection","artistName":"Tyler, The Creator","collectionName":"IGOR","collectionViewUrl":"https://music.apple.com/us/album/igor/1463409338?uo=4"}]}"""
        val hit = MusicLinkParse.pickAlbum(MusicLinkParse.itunes(albums, album = true), "Tyler, The Creator", "Chromakopia")
        assertEquals("https://music.apple.com/us/album/chromakopia/1772364192", hit?.url)
    }

    @Test
    fun readsTheSpotifyPageFromOdesli() {
        val body = """{"pageUrl":"https://song.link/i/1772364201","linksByPlatform":{
            "spotify":{"url":"https://open.spotify.com/track/abc"},
            "appleMusic":{"url":"https://geo.music.apple.com/us/album/_/1772364192?i=1772364201&uo=4"}}}"""
        val links = MusicLinkParse.odesli(body)
        assertEquals("https://open.spotify.com/track/abc", links.spotify)
        assertEquals("https://geo.music.apple.com/us/album/_/1772364192?i=1772364201", links.apple)
        assertEquals("https://song.link/i/1772364201", links.anyService)
        assertEquals(MusicLinks(), MusicLinkParse.odesli("{}"))
    }
}
