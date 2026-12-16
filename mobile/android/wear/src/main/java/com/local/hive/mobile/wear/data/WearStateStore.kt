package com.local.hive.mobile.wear.data

import android.content.Context
import com.local.hive.mobile.wearlink.WearLink
import com.local.hive.mobile.wearlink.WearState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * The watch's own copy of what the phone last published — persisted to disk so the Tile and the
 * Ongoing Activity can render it in a cold process, with no Activity open. The Data Layer listener
 * ([com.local.hive.mobile.wear.link.HiveWearListenerService]) writes it; the Tile and the Activity read it.
 */
object WearStateStore {
    private const val STATE_FILE = "wear_now_playing.json"
    private const val ART_FILE = "wear_now_playing_art.jpg"
    // The covers as the watch shows them (fisheye done), made in the background so opening Hive or skipping
    // shows them at once: the current song's and the next song's.
    private const val SHOWN_FILE = "wear_cover_shown.jpg"
    private const val NEXT_SHOWN_FILE = "wear_next_cover_shown.jpg"

    private val _state = MutableStateFlow(WearState.NONE)
    /** Live state for in-process observers (the Activity), updated as the phone publishes. */
    val state: StateFlow<WearState> = _state

    /** Persist the latest state and cover art (or clear the art). Safe to call off the main thread. */
    fun save(context: Context, state: WearState, artBytes: ByteArray?) {
        _state.value = state
        val dir = context.filesDir
        runCatching { File(dir, STATE_FILE).writeText(WearLink.encode(state)) }
        val art = File(dir, ART_FILE)
        if (artBytes != null && artBytes.isNotEmpty()) runCatching { art.writeBytes(artBytes) }
        else runCatching { if (art.exists()) art.delete() }
    }

    /** The last persisted state (for a Tile render in a fresh process). */
    fun load(context: Context): WearState {
        val f = File(context.filesDir, STATE_FILE)
        if (!f.exists()) return WearState.NONE
        return WearLink.decode(runCatching { f.readText() }.getOrNull())
    }

    /** Prepares and keeps the covers as shown (current and next, fisheye done). Background thread. */
    fun saveShown(context: Context, cover: ByteArray?, next: ByteArray?) {
        fun keep(bytes: ByteArray?, name: String) = runCatching {
            val f = File(context.filesDir, name)
            val bmp = bytes?.takeIf { it.isNotEmpty() }?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
            // No cover (or none for the next song): the old one goes, so a stale cover is never shown.
            if (bmp == null) { f.delete(); return@runCatching }
            val shown = CoverBulge.warp(bmp)
            val tmp = File(context.filesDir, "$name.tmp")
            tmp.outputStream().use { shown.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
            tmp.renameTo(f)
        }
        keep(cover, SHOWN_FILE)
        keep(next, NEXT_SHOWN_FILE)
    }

    /** The current and next covers as shown, if prepared: what Hive shows the moment it opens. */
    fun shownCover(context: Context): android.graphics.Bitmap? = readShown(context, SHOWN_FILE)
    fun shownNext(context: Context): android.graphics.Bitmap? = readShown(context, NEXT_SHOWN_FILE)
    private fun readShown(context: Context, name: String) =
        File(context.filesDir, name).takeIf { it.isFile && it.length() > 0 }?.let { runCatching { android.graphics.BitmapFactory.decodeFile(it.path) }.getOrNull() }

    // ---- the cover cache: full-quality covers of the current and upcoming songs, fisheye done (WearCovers) ----
    private fun coverFile(context: Context, key: String) = File(File(context.filesDir, "covers").apply { mkdirs() }, "$key.jpg")

    /** Keeps a cover the phone sent ahead of time, as shown (fisheye done). Background thread. */
    fun saveCover(context: Context, key: String, bytes: ByteArray) = runCatching {
        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching
        val shown = CoverBulge.warp(bmp)
        val f = coverFile(context, key)
        val tmp = File(f.path + ".tmp")
        tmp.outputStream().use { shown.compress(android.graphics.Bitmap.CompressFormat.JPEG, 94, it) }
        tmp.renameTo(f)
        // Never more than a couple of dozen, whatever happens to the phone's clean-up.
        f.parentFile?.listFiles()?.filter { it.name.endsWith(".jpg") }?.sortedByDescending { it.lastModified() }?.drop(24)?.forEach { it.delete() }
    }

    fun deleteCover(context: Context, key: String) { runCatching { coverFile(context, key).delete() } }

    /** A cached cover as shown, or null if the phone hasn't sent it (yet). */
    fun cover(context: Context, key: String): android.graphics.Bitmap? =
        coverFile(context, key).takeIf { it.isFile && it.length() > 0 }?.let { runCatching { android.graphics.BitmapFactory.decodeFile(it.path) }.getOrNull() }

    /** The persisted cover-art file, or null if the current song has none. */
    fun artFile(context: Context): File? =
        File(context.filesDir, ART_FILE).takeIf { it.exists() && it.length() > 0 }
}
