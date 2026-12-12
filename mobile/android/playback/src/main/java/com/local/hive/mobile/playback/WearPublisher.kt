package com.local.hive.mobile.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Player
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.local.hive.mobile.wearlink.WearLink
import com.local.hive.mobile.wearlink.WearSong
import com.local.hive.mobile.wearlink.WearState

/**
 * Publishes what Hive is playing on the phone — the current song and the queue after it — to the Wearable
 * Data Layer, so Hive on the watch shows it directly (in step, with "up next") instead of relying on Wear
 * OS's generic media mirror. The DataItem persists, so a watch opening later reads the last state even if
 * the phone app isn't foreground. [PlaybackService] drives this on every meaningful playback change.
 */
class WearPublisher(context: Context) {
    private val dataClient = Wearable.getDataClient(context.applicationContext)

    fun publishFrom(player: Player) = publish(stateOf(player))

    private fun publish(state: WearState) {
        val request = PutDataMapRequest.create(WearLink.STATE_PATH).apply {
            dataMap.putString(WearLink.STATE_KEY, WearLink.encode(state))
        }.asPutDataRequest().setUrgent()
        // Never let a Data Layer hiccup touch playback.
        runCatching { dataClient.putDataItem(request) }
    }

    companion object {
        /** How many upcoming songs to send — enough for a glance on the wrist, not the whole queue. */
        private const val UP_NEXT_MAX = 15

        /** Reads the player into a [WearState], walking the queue in play order (shuffle/repeat aware). */
        fun stateOf(player: Player): WearState {
            val item = player.currentMediaItem ?: return WearState.NONE
            val meta = item.mediaMetadata
            val timeline = player.currentTimeline
            val upNext = ArrayList<WearSong>(UP_NEXT_MAX)
            if (!timeline.isEmpty) {
                var index = player.currentMediaItemIndex
                val start = index
                var guard = 0
                while (guard++ < UP_NEXT_MAX) {
                    val next = timeline.getNextWindowIndex(index, player.repeatMode, player.shuffleModeEnabled)
                    if (next == C.INDEX_UNSET || next == start) break // end of queue, or looped back under repeat-all
                    val m = player.getMediaItemAt(next).mediaMetadata
                    upNext += WearSong(m.title?.toString().orEmpty(), m.artist?.toString().orEmpty())
                    index = next
                }
            }
            return WearState(
                hasSong = true,
                title = meta.title?.toString().orEmpty(),
                artist = meta.artist?.toString().orEmpty(),
                isPlaying = player.isPlaying,
                positionMs = player.currentPosition.coerceAtLeast(0),
                durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0,
                upNext = upNext,
            )
        }
    }
}
