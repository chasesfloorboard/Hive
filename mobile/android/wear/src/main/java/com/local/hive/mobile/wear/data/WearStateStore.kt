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

    /** The persisted cover-art file, or null if the current song has none. */
    fun artFile(context: Context): File? =
        File(context.filesDir, ART_FILE).takeIf { it.exists() && it.length() > 0 }
}
