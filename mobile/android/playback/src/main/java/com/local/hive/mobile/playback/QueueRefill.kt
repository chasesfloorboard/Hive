package com.local.hive.mobile.playback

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
