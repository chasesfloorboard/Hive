package com.local.hive.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamAudioSourceTest {
    @Test fun appleAndSpotifyAndDiscoveryAlwaysStreamFromYouTubeMusicEvenWithThePcOn() {
        // The reported case: searching Apple Music / Spotify in Browse with the PC on must still play
        // audio from YouTube Music, never the PC and never Apple/Spotify themselves.
        assertEquals(StreamAudioSource.YouTubeMusic, streamAudioSource("am:123", youTubeMusicEnabled = true, pcCanStream = true))
        assertEquals(StreamAudioSource.YouTubeMusic, streamAudioSource("sp:abc", youTubeMusicEnabled = true, pcCanStream = true))
        assertEquals(StreamAudioSource.YouTubeMusic, streamAudioSource("ytmq:hit em up", youTubeMusicEnabled = true, pcCanStream = false))
    }

    @Test fun aSongThatLivesOnlyOnThePcStreamsAsThatPcTrack() {
        assertEquals(StreamAudioSource.PcTrack, streamAudioSource("pc:42", youTubeMusicEnabled = true, pcCanStream = true))
        assertEquals(StreamAudioSource.PcTrack, streamAudioSource("pc:42", youTubeMusicEnabled = true, pcCanStream = false))
    }

    @Test fun thePcResolverIsUsedOnlyWhenYouTubeMusicIsUnavailable() {
        // Hive Clean (no YouTube Music): the PC is the only way to stream a non-owned Apple/Spotify song.
        assertEquals(StreamAudioSource.PcResolve, streamAudioSource("am:1", youTubeMusicEnabled = false, pcCanStream = true))
        assertEquals(StreamAudioSource.None, streamAudioSource("am:1", youTubeMusicEnabled = false, pcCanStream = false))
    }
}
