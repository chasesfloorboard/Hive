package com.local.hive.mobile.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Player
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.local.hive.mobile.wearlink.WearLink
import com.local.hive.mobile.wearlink.WearSong
import com.local.hive.mobile.wearlink.WearState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

/**
 * Publishes what Hive is playing on the phone — the current song, its cover art, and the queue after it —
 * to the Wearable Data Layer, so Hive on the watch renders a real now-playing screen (art, progress, queue)
 * in step, instead of relying on Wear OS's generic media mirror. The DataItem persists, so a watch opening
 * later reads the last state even if the phone app isn't foreground. [PlaybackService] drives this on every
 * meaningful playback change.
 */
class WearPublisher(context: Context) {
    private val app = context.applicationContext
    private val dataClient = Wearable.getDataClient(app)
    private val messageClient = Wearable.getMessageClient(app)
    private val nodeClient = Wearable.getNodeClient(app)
    // Art I/O (decode, downscale, content-resolver reads) stays off the player's main thread.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // The last song's art, so a play/pause or position change doesn't reload+recompress the same cover.
    @Volatile private var artKey: String? = null
    @Volatile private var artBytes: ByteArray? = null

    /** Reads the player on the caller's (main) thread, then publishes with art off-thread. */
    fun publishFrom(player: Player) {
        val state = stateOf(player)
        val item = player.currentMediaItem
        val key = item?.mediaId
        val artData = item?.mediaMetadata?.artworkData
        val artUri = item?.mediaMetadata?.artworkUri
        scope.launch {
            val art = if (state.hasSong) artFor(key, artData, artUri) else null
            pushMessage(state, art) // fast path: the open watch app updates near-instantly
            publish(state, art)     // DataItem: the Tile, and a watch that opens cold
        }
    }

    /** Low-latency push of state + art to the open watch app; the DataItem is the slower fallback. */
    private fun pushMessage(state: WearState, art: ByteArray?) {
        val packed = WearLink.pack(state, art)
        // Message payloads are capped (~100 KB); if a cover pushes it over, send state-only and let the
        // DataItem carry the art for this song.
        val payload = if (packed.size > 95_000) WearLink.pack(state, null) else packed
        val nodes = runCatching { Tasks.await(nodeClient.connectedNodes) }.getOrNull() ?: return
        for (node in nodes) runCatching { messageClient.sendMessage(node.id, WearLink.PUSH_PATH, payload) }
    }

    private fun publish(state: WearState, art: ByteArray?) {
        val request = PutDataMapRequest.create(WearLink.STATE_PATH)
        request.dataMap.putString(WearLink.STATE_KEY, WearLink.encode(state))
        if (art != null) request.dataMap.putAsset(WearLink.ART_KEY, Asset.createFromBytes(art))
        // Never let a Data Layer hiccup touch playback.
        runCatching { dataClient.putDataItem(request.asPutDataRequest().setUrgent()) }
    }

    /** Cover art for the current song as a small JPEG, cached by media id; null if the song has none. */
    private fun artFor(key: String?, artData: ByteArray?, artUri: Uri?): ByteArray? {
        if (key != null && key == artKey) return artBytes
        val raw = artData ?: artUri?.let {
            runCatching { app.contentResolver.openInputStream(it)?.use { s -> s.readBytes() } }.getOrNull()
        }
        val scaled = raw?.let { downscale(it) }
        artKey = key
        artBytes = scaled
        return scaled
    }

    /** Decodes, shrinks to [ART_MAX] px on the long edge, and re-encodes as JPEG to keep the Asset light. */
    private fun downscale(bytes: ByteArray): ByteArray? {
        val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() ?: return null
        val scale = min(1f, ART_MAX.toFloat() / max(bmp.width, bmp.height))
        val out = if (scale < 1f) {
            Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
        } else {
            bmp
        }
        return ByteArrayOutputStream().use { baos ->
            out.compress(Bitmap.CompressFormat.JPEG, 85, baos)
            baos.toByteArray()
        }
    }

    companion object {
        /** How many upcoming songs to send — enough for a glance on the wrist, not the whole queue. */
        private const val UP_NEXT_MAX = 15

        /** Cover art is scaled to this many px on its long edge before going over the Data Layer. */
        private const val ART_MAX = 240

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
                    upNext += WearSong(m.title?.toString().orEmpty(), m.artist?.toString().orEmpty(), next)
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
                accentArgb = WearAccentBus.accent.value,
                upNext = upNext,
            )
        }
    }
}
