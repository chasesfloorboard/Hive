package com.local.hive.mobile.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The phone app's live accent colour (ARGB) for the current cover — exactly what its play button is
 * showing, whatever the theme mode (cover-art theme, cover-accent, or a fixed theme). The UI writes it
 * here; [WearPublisher] reads it into the watch state and [PlaybackService] republishes when it changes,
 * so Hive on the watch wears the identical colour instead of re-deriving its own.
 */
object WearAccentBus {
    private val _accent = MutableStateFlow(0)

    /** 0 means "unset" — the watch falls back to its own cover-derived accent. */
    val accent: StateFlow<Int> = _accent

    fun set(argb: Int) { _accent.value = argb }
}
