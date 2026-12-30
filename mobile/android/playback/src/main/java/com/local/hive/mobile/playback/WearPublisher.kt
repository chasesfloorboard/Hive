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
import com.google.android.gms.wearable.PutDataRequest
import com.local.hive.mobile.wearlink.WearCovers
import com.local.hive.mobile.wearlink.WearLink
import com.local.hive.mobile.wearlink.WearSyncPolicy
import com.local.hive.mobile.wearlink.WearSong
import com.local.hive.mobile.wearlink.WearState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import coil3.toBitmap
import coil3.request.allowHardware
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

    // Two one-slot caches so a play/pause or position change doesn't reload+recompress the same cover, and
    // so the prefetched next cover becomes the current one on a forward skip without re-decoding.
    @Volatile private var artKey: String? = null
    @Volatile private var artBytes: ByteArray? = null
    @Volatile private var nextKey: String? = null
    @Volatile private var nextBytes: ByteArray? = null

    // The covers the watch was last sent, so a play/pause doesn't send the same pictures again.
    @Volatile private var sentArt: String? = null
    @Volatile private var sentNext: String? = null

    /**
     * Reads the player on the caller's (main) thread, then publishes with art off-thread. [force]: send the
     * covers even if this watch was sent them already (the watch app opened and asked for everything).
     */
    fun publishFrom(player: Player, force: Boolean = false) {
        val state = stateOf(player)
        val item = player.currentMediaItem
        val key = item?.mediaId
        val artData = item?.mediaMetadata?.artworkData
        val artUri = item?.mediaMetadata?.artworkUri
        // Prefetch the next song's cover so the watch can show it the instant the user skips.
        val nextIndex = state.upNext.firstOrNull()?.index ?: -1
        val nextItem = if (nextIndex in 0 until player.mediaItemCount) player.getMediaItemAt(nextIndex) else null
        val nextItemKey = nextItem?.mediaId
        val nextItemData = nextItem?.mediaMetadata?.artworkData
        val nextItemUri = nextItem?.mediaMetadata?.artworkUri
        // The current song and the next few: their full-quality covers go to the watch's storage ahead of time.
        val window = buildList {
            if (state.hasSong) add(Triple(WearCovers.key(state.title, state.artist), artData, artUri))
            for (song in state.upNext.take(WearSyncPolicy.COVERS_AHEAD)) {
                val m = song.index.takeIf { it in 0 until player.mediaItemCount }?.let { player.getMediaItemAt(it).mediaMetadata } ?: continue
                add(Triple(WearCovers.key(song.title, song.artist), m.artworkData, m.artworkUri))
            }
        }
        scope.launch {
            // Over Bluetooth a picture takes a while, so the watch gets things in order of need, each as its own
            // small message: the song and play/pause at once (a few hundred bytes), then the cover, then the next
            // song's cover for the next skip. A cover the watch was already sent isn't sent again.
            pushMessage(state, null, null)
            val art = if (state.hasSong) artFor(key, artData, artUri) else null
            if (art != null && (force || key != sentArt)) { pushMessage(state, art, null); sentArt = key }
            val nextArt = if (nextItem != null) nextArtFor(nextItemKey, nextItemData, nextItemUri) else null
            if (nextArt != null && (force || nextItemKey != sentNext)) { pushMessage(state, null, nextArt); sentNext = nextItemKey }
            publish(state, art, nextArt)     // DataItem: the Tile, a watch that opens cold, and the next cover ready
            keepCoversAhead(window)
        }
    }

    // Covers on the watch's storage (by WearCovers key), oldest first.
    private val onWatch = LinkedHashSet<String>()
    private val coverLock = kotlinx.coroutines.sync.Mutex()

    /**
     * Keeps full-quality covers (480 px, up to ~140 KB, no rush: they go ahead of time) on the watch for [window]
     * -- the current song and the next few -- and takes off ones well out of it. Synced by the Data Layer in the
     * background, open or not; the watch keeps each with its fisheye done, so a skip shows a sharp cover at once.
     */
    private suspend fun keepCoversAhead(window: List<Triple<String, ByteArray?, Uri?>>) = coverLock.withLock {
        for ((key, data, uri) in window) {
            if (key in onWatch) continue
            val full = decodeArt(data, uri, FULL_MAX, FULL_BUDGET) ?: continue
            val request = PutDataMapRequest.create(WearCovers.path(key))
            request.dataMap.putAsset(WearCovers.ART_KEY, Asset.createFromBytes(full))
            if (runCatching { Tasks.await(dataClient.putDataItem(request.asPutDataRequest().urgentIf(WearSyncPolicy.URGENT_ASSETS))) }.isSuccess) onWatch += key
        }
        // Those played or skipped past stay a little (Previous), then go.
        val keep = window.mapTo(HashSet()) { it.first }
        val old = onWatch.filter { it !in keep }
        if (old.size > KEEP_PAST) old.take(old.size - KEEP_PAST).forEach { key ->
            runCatching { dataClient.deleteDataItems(android.net.Uri.Builder().scheme("wear").authority("*").path(WearCovers.path(key)).build()) }
            onWatch -= key
        }
    }

    /** Low-latency push of state + current + next cover to the open watch app; the DataItem is the fallback. */
    private fun pushMessage(state: WearState, art: ByteArray?, nextArt: ByteArray?) {
        // Message payloads are capped (~100 KB). Drop the prefetched next cover first, then the current one,
        // to stay under the limit — the DataItem still carries the current cover for this song.
        var payload = WearLink.pack(state, art, nextArt)
        if (payload.size > 95_000) payload = WearLink.pack(state, art, null)
        if (payload.size > 95_000) payload = WearLink.pack(state, null, null)
        val nodes = runCatching { Tasks.await(nodeClient.connectedNodes) }.getOrNull() ?: return
        for (node in nodes) runCatching { messageClient.sendMessage(node.id, WearLink.PUSH_PATH, payload) }
    }

    private fun publish(state: WearState, art: ByteArray?, nextArt: ByteArray? = null) {
        val request = PutDataMapRequest.create(WearLink.STATE_PATH)
        request.dataMap.putString(WearLink.STATE_KEY, WearLink.encode(state))
        if (art != null) request.dataMap.putAsset(WearLink.ART_KEY, Asset.createFromBytes(art))
        // The next song's cover too: the watch keeps it ready (fisheye done) while this song plays, open or not.
        if (nextArt != null) request.dataMap.putAsset(WearLink.NEXT_ART_KEY, Asset.createFromBytes(nextArt))
        // Never let a Data Layer hiccup touch playback.
        runCatching { dataClient.putDataItem(request.asPutDataRequest().urgentIf(WearSyncPolicy.URGENT_ASSETS)) }
    }

    /** Mark a put urgent only when [WearSyncPolicy] allows it; otherwise let it sync in the background so a
     *  large or back-to-back transfer never jumps the queue and competes with the Bluetooth connection. */
    private fun PutDataRequest.urgentIf(urgent: Boolean): PutDataRequest = if (urgent) setUrgent() else this

    /** Cover art for the current song as a small JPEG, cached by media id; null if the song has none. */
    private suspend fun artFor(key: String?, artData: ByteArray?, artUri: Uri?): ByteArray? {
        if (key != null && key == artKey) return artBytes
        // Forward skip: the song we just played as "next" is now current — reuse it, no re-decode.
        if (key != null && key == nextKey) { artKey = key; artBytes = nextBytes; return nextBytes }
        val scaled = decodeArt(artData, artUri)
        artKey = key
        artBytes = scaled
        return scaled
    }

    /** Cover art for the upcoming song, cached in its own slot; reuses the current slot if they coincide. */
    private suspend fun nextArtFor(key: String?, artData: ByteArray?, artUri: Uri?): ByteArray? {
        if (key != null && key == nextKey) return nextBytes
        if (key != null && key == artKey) { nextKey = key; nextBytes = artBytes; return artBytes }
        val scaled = decodeArt(artData, artUri)
        nextKey = key
        nextBytes = scaled
        return scaled
    }

    /**
     * Reads the raw cover and shrinks it to a small JPEG; null if none. From bytes, a content URI, or -- for a
     * streamed song, whose cover is a web address the content resolver can't open, so the watch used to get
     * none -- the web, through Hive's image loader (the same one that shows that cover on the phone).
     */
    private suspend fun decodeArt(artData: ByteArray?, artUri: Uri?, maxPx: Int = ART_MAX, budget: Int = ART_BYTE_BUDGET): ByteArray? {
        val raw = artData ?: artUri?.let { uri ->
            if (uri.scheme == "http" || uri.scheme == "https") webArt(uri, maxPx)
            else runCatching { app.contentResolver.openInputStream(uri)?.use { s -> s.readBytes() } }.getOrNull()
        }
        return raw?.let { downscale(it, maxPx, budget) }
    }

    private suspend fun webArt(uri: Uri, maxPx: Int = ART_MAX): ByteArray? = runCatching {
        val request = coil3.request.ImageRequest.Builder(app).data(uri.toString()).size(maxPx).allowHardware(false).build()
        val bitmap = (coil3.SingletonImageLoader.get(app).execute(request) as? coil3.request.SuccessResult)?.image?.toBitmap()
        bitmap?.let { b -> ByteArrayOutputStream().use { out -> b.compress(Bitmap.CompressFormat.JPEG, 95, out); out.toByteArray() } }
    }.getOrNull()

    /**
     * Decodes, shrinks to [ART_MAX] px on the long edge (the watch panel is 480 px and the cover fills it),
     * and JPEG-encodes at the highest quality whose bytes still fit [ART_BYTE_BUDGET] — so a full-resolution
     * cover rides the size-capped push at the best fidelity that fits, and is never dropped for being a few
     * KB over. At 480 px even a busy cover clears the budget well before the bottom of the quality ladder.
     */
    private fun downscale(bytes: ByteArray, maxPx: Int = ART_MAX, budget: Int = ART_BYTE_BUDGET): ByteArray? {
        val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() ?: return null
        val scale = min(1f, maxPx.toFloat() / max(bmp.width, bmp.height))
        val out = if (scale < 1f) {
            Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
        } else {
            bmp
        }
        // Encode once per tried quality, reusing the bytes of whichever quality we settle on.
        val encoded = HashMap<Int, ByteArray>()
        fun encode(quality: Int): ByteArray = encoded.getOrPut(quality) {
            ByteArrayOutputStream().use { baos -> out.compress(Bitmap.CompressFormat.JPEG, quality, baos); baos.toByteArray() }
        }
        return encode(chooseJpegQuality(budget) { encode(it).size })
    }

    companion object {
        /**
         * Full-quality covers sent ahead of time for the watch's storage (no rush — they're pre-sent per
         * upcoming song, so this is the cover shown during normal playback). 640 px, not the panel's 480:
         * the watch's fisheye (CoverBulge) magnifies the centre ~1.33x (SWELL), so a 480 px source is
         * upscaled at the centre and high-contrast art (text/logos) breaks up. 640 (=480·1.33, within the
         * warp's 720 px ceiling) keeps the magnified centre at full detail. Little compression.
         */
        private const val FULL_MAX = 640
        private const val FULL_BUDGET = 250_000
        /** Covers of songs already past kept on the watch (for Previous). */
        private const val KEEP_PAST = 4

        /** How many upcoming songs to send — enough for a glance on the wrist, not the whole queue. */
        private const val UP_NEXT_MAX = 15

        /** Cover art is scaled to this many px on its long edge before going over the Data Layer. This is the
         *  cover the watch actually shows (the fast push message AND the STATE_PATH DataItem carry it); the
         *  prefetch-ahead [FULL_MAX] covers only swap in when they happen to arrive and match, so THIS size is
         *  the one that has to look right. The panel is 480 px and its fisheye magnifies the centre ~1.33x
         *  ([CoverBulge.SWELL]), so the centre needs ~640 px of source to stay crisp — a 360 px cover is
         *  upscaled ~1.8x there and reads as a blur. 640 px matches the warp's need (and the source art, which
         *  tops out around there); the trade is a cover that takes about a second longer over Bluetooth, which
         *  is well worth a cover that's actually sharp. */
        private const val ART_MAX = 640

        /** Byte ceiling for one encoded cover: as large as still crosses Bluetooth in about a second and stays
         *  under the ~95 KB per-message limit (each cover goes in its own message alongside the small state,
         *  see [publishFrom]), with headroom for the state. At 640 px the quality ladder lands well inside this. */
        private const val ART_BYTE_BUDGET = 78_000

        /** JPEG qualities tried, best first, when fitting a cover into [ART_BYTE_BUDGET]. */
        private val ART_QUALITY_LADDER = intArrayOf(92, 85, 78, 70, 62, 55)

        /** The highest quality in [ladder] whose encoded size (reported by [sizeAt]) is within [budget], or the
         *  lowest quality if none fit (a slightly-too-big cover still beats no cover). Pure, so the budget logic
         *  is unit-tested without an Android Bitmap. */
        fun chooseJpegQuality(budget: Int, ladder: IntArray = ART_QUALITY_LADDER, sizeAt: (Int) -> Int): Int {
            for (q in ladder) if (sizeAt(q) <= budget) return q
            return ladder.last()
        }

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
