package com.local.hive.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NowArtworkResolverTest {

    @Test
    fun realAlbumTrackUsesLiveAlbumIdOverStalePlayerUri() {
        val staleSongUri = "content://media/external/audio/media/42/albumart"
        assertEquals(
            "content://media/external/audio/albumart/900",
            NowArtworkResolver.resolve(
                nowArtworkUri = staleSongUri,
                trackId = 42L,
                trackAlbum = "Example EP",
                trackAlbumId = 900L,
            ),
        )
    }

    @Test
    fun looseCollectionTrackUsesOwnSongArtUri() {
        assertEquals(
            "content://media/external/audio/media/42/albumart",
            NowArtworkResolver.resolve(
                nowArtworkUri = "content://media/external/audio/albumart/900",
                trackId = 42L,
                trackAlbum = "",
                trackAlbumId = 900L,
            ),
        )
        assertEquals(
            "content://media/external/audio/media/42/albumart",
            NowArtworkResolver.resolve(
                nowArtworkUri = "content://media/external/audio/albumart/900",
                trackId = 42L,
                trackAlbum = "<unknown>",
                trackAlbumId = 900L,
            ),
        )
    }

    @Test
    fun folderNamedPseudoAlbumUsesOwnSongArtUri() {
        // An untagged song MediaStore filed under its folder name (album == folder leaf, no
        // album-artist) resolves to its own per-song art, not the shared folder-album cover.
        assertEquals(
            "content://media/external/audio/media/42/albumart",
            NowArtworkResolver.resolve(
                nowArtworkUri = "content://media/external/audio/albumart/900",
                trackId = 42L,
                trackAlbum = "some mixes folder",
                trackAlbumId = 900L,
                trackFolder = "Music/some mixes folder",
                trackAlbumArtist = "",
            ),
        )
        // A real album-artist tag keeps the shared album cover even when the folder matches.
        assertEquals(
            "content://media/external/audio/albumart/900",
            NowArtworkResolver.resolve(
                nowArtworkUri = "content://media/external/audio/albumart/900",
                trackId = 42L,
                trackAlbum = "Night Drive",
                trackAlbumId = 900L,
                trackFolder = "Music/Aurora Band/Night Drive",
                trackAlbumArtist = "Aurora Band",
            ),
        )
    }

    @Test
    fun hiddenAlbumCoverReturnsNullForLocalAlbumTrack() {
        assertNull(
            NowArtworkResolver.resolve(
                nowArtworkUri = "content://media/external/audio/albumart/900",
                trackId = 42L,
                trackAlbum = "Example EP",
                trackAlbumId = 900L,
                hiddenAlbumCovers = setOf(900L),
            ),
        )
    }

    @Test
    fun nonLibraryTrackFallsBackToPlayerArtworkUri() {
        val streamCover = "https://example.com/cover.jpg"
        assertEquals(
            streamCover,
            NowArtworkResolver.resolve(
                nowArtworkUri = streamCover,
                trackId = null,
                trackAlbum = null,
                trackAlbumId = null,
            ),
        )
    }

    @Test
    fun negativeWavAlbumIdPreservedForLocalTrack() {
        assertEquals(
            "content://media/external/audio/albumart/-42",
            NowArtworkResolver.resolve(
                nowArtworkUri = null,
                trackId = 42L,
                trackAlbum = "Studio Masters",
                trackAlbumId = -42L,
            ),
        )
    }
}
