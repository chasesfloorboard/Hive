package com.local.hive.mobile

import com.local.hive.mobile.data.NoStreamingGateway
import com.local.hive.mobile.data.NoYouTubeMusic
import com.local.hive.mobile.data.StreamingGateway
import com.local.hive.mobile.data.YouTubeMusicPort

/**
 * Hive Clean — the Google Play edition: everything in Hive Mobile except Apple Music and Spotify importing
 * (and YouTube Music, Soulseek and self-updating, which Play doesn't allow). :streaming and :soulseek are
 * absent from this build; Last.fm/ListenBrainz scrobbling and LRCLIB + Genius lyrics come from the shared
 * base like the rest.
 */
class HiveApp : HiveAppBase() {
    override val youTubeMusic: YouTubeMusicPort get() = NoYouTubeMusic
    override val streamingGateway: StreamingGateway get() = NoStreamingGateway
    /** Google Play forbids an app installing APKs itself, so Clean never self-updates. */
    override val selfUpdates: Boolean get() = false
}
