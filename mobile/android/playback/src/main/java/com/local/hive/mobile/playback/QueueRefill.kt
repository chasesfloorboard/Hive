package com.local.hive.mobile.playback

import androidx.media3.common.Player
import com.local.hive.mobile.data.Track

/**
 * What to keep the music going with when the queue reaches its last local song with nothing after it.
 *
 * The similar songs grown from that song (an [AutoDj] mix) play first; when nothing in the library is
 * close enough, the listener's Favorites carry on instead — so a single song (say the one result of a
 * search) never just stops. Both drop the seed itself and anything already in the queue, and the whole
 * batch is capped so a refill is always a small, cheap insert.
 */
object QueueRefill {
    /** A refill is never larger than this, so appending it can't flood the media session. */
    const val MAX = AutoDj.SIZE

    /**
     * A dry queue this small or smaller is a sparse result — a search that turned up only one or two songs,
     * or a single song played on its own — which should fill out so it doesn't just stop. A larger queue is
     * something the listener chose to play in full (an album, a playlist), and is left exactly as set.
     */
    const val SMALL_QUEUE_MAX = 2

    /**
     * Whether to grow the queue now, given the player's [repeatMode], its [itemCount], and media3's own
     * [hasNext] (which already accounts for repeat and shuffle). The music grows ONLY to carry on a sparse
     * result (a search that came up with one or two songs, a lone song) — never a chosen album or playlist:
     *  - repeat off: only when there is no next song AND the whole queue is sparse ([SMALL_QUEUE_MAX] or
     *    fewer). A chosen album or playlist played to its end just stops, as the listener set it to.
     *  - repeat all: only when a lone song would otherwise just loop itself — a real multi-song queue (an
     *    album or playlist on repeat) is left to loop, never filled with other songs.
     *  - repeat one: never — that one song is meant to repeat.
     * Under repeat-all a lone song reports hasNext = true (it wraps to itself), so [hasNext] alone can't
     * be trusted; the item count is what tells a one-song "loop" apart from a built queue.
     */
    fun shouldGrow(repeatMode: Int, itemCount: Int, hasNext: Boolean, fromSearch: Boolean): Boolean = when {
        !fromSearch -> false
        repeatMode == Player.REPEAT_MODE_ONE -> false
        repeatMode == Player.REPEAT_MODE_ALL -> itemCount <= 1
        else -> !hasNext
    }

    fun next(seedId: Long, mix: List<Track>, favorites: List<Track>, inQueue: Set<Long>, max: Int = MAX): List<Track> {
        fun clean(list: List<Track>) = list.asSequence()
            .filter { it.id != seedId && it.id !in inQueue }
            .distinctBy { it.id }
            .take(max)
            .toList()
        // Relevant songs when there are any; Favorites only once nothing is close enough.
        return clean(mix).ifEmpty { clean(favorites) }
    }
}
