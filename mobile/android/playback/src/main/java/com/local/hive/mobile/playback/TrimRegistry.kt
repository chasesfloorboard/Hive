package com.local.hive.mobile.playback

import com.local.hive.mobile.data.SongTrim

/**
 * The live set of per-song start/stop trims ([SongTrim.Trim]) by track id, so that every way a library
 * song becomes a player item — [Track.toMediaItem], the voice/Android-Auto resolve, queue restore — clips
 * to its slice without threading the trim through each call site.
 *
 * The app layer keeps [trims] in step with the Room `track_trim` table (one collector). Writes replace the
 * whole map (a plain `@Volatile` reference swap); reads happen on the main thread while building items.
 */
object TrimRegistry {
    @Volatile var trims: Map<Long, SongTrim.Trim> = emptyMap()

    fun trimFor(trackId: Long): SongTrim.Trim? = trims[trackId]
}
