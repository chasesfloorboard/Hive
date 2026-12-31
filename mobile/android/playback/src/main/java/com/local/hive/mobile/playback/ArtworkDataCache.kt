package com.local.hive.mobile.playback

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Collections

/**
 * Cover art as actual JPEG bytes, keyed by the song's own artwork URI.
 *
 * The media session only ever carries an artwork *URI*. The phone's own notification and Android Auto
 * can resolve it, but the Wear OS companion that mirrors the session to the watch cannot send a
 * phone-private `content://` URI — nor fetch an `http(s)` cover URL for a streamed song — across to the
 * watch; it needs the bytes. media3 is supposed to load the bitmap from the URI and embed it for legacy
 * consumers, but in practice that load does not reliably populate the platform session metadata, so the
 * watch's media card gets a null art slot and shows no cover.
 *
 * This keeps a small, bounded cache of downscaled cover bytes so [PlaybackService] can attach them to
 * the session metadata as `artworkData`, which media3 decodes synchronously into the platform
 * `ALBUM_ART` bitmap — the thing the watch companion actually bridges. Both local (`content://`/`file://`)
 * and streamed (`http(s)://`, loaded through Coil's network stack) covers are supported, so a streamed
 * song's art reaches the watch too. Loads run off the player thread and are de-duplicated; the player
 * thread only ever does a cheap map lookup.
 */
object ArtworkDataCache {
    /** Big enough to look sharp on a watch face, small enough to cross the Data Layer without trouble. */
    private const val SIZE_PX = 512
    private const val MAX_ENTRIES = 32

    private val cache: MutableMap<String, ByteArray> = Collections.synchronizedMap(
        object : LinkedHashMap<String, ByteArray>(MAX_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>) = size > MAX_ENTRIES
        }
    )
    private val inFlight: MutableSet<String> = Collections.synchronizedSet(HashSet())

    /** The cached bytes for [artUri], or null if not loaded yet. Cheap; safe on any thread. */
    fun bytesFor(artUri: Uri?): ByteArray? = artUri?.let { cache[it.toString()] }

    /** Whether [scheme] is one these cover bytes can be loaded from (local files or a streamed cover URL). */
    internal fun loadable(scheme: String?): Boolean =
        scheme == "content" || scheme == "file" || scheme == "http" || scheme == "https"

    /**
     * Ensures the cover at [artUri] is (being) loaded into the cache. No-op if already cached or in
     * flight, or if the URI isn't a loadable image ([loadable]). Loads on [scope] + IO; never blocks the
     * caller. [onLoaded] fires once, on the main thread, if and when this call is the one that brings the
     * bytes in — so the caller can re-publish the now-ready art for the current song.
     */
    fun preload(context: Context, scope: CoroutineScope, artUri: Uri?, onLoaded: ((Uri) -> Unit)? = null) {
        val uri = artUri ?: return
        if (!loadable(uri.scheme)) return
        val key = uri.toString()
        if (cache.containsKey(key) || !inFlight.add(key)) return
        scope.launch(Dispatchers.IO) {
            var loaded = false
            try {
                val request = ImageRequest.Builder(context).data(uri).size(SIZE_PX).allowHardware(false).build()
                val bitmap = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
                if (bitmap != null) {
                    val out = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
                    cache[key] = out.toByteArray()
                    loaded = true
                }
            } catch (_: Throwable) {
                // Art is best-effort; a failed load just means no bytes this time.
            } finally {
                inFlight.remove(key)
            }
            if (loaded && onLoaded != null) withContext(Dispatchers.Main) { onLoaded(uri) }
        }
    }
}
