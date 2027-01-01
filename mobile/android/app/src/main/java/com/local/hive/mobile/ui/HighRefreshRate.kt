package com.local.hive.mobile.ui

import android.app.Activity
import android.os.Build
import android.view.Display

/** One display mode reduced to what [pickHighestRefreshMode] needs: its id, resolution and refresh rate. */
data class DisplayModeSpec(val modeId: Int, val width: Int, val height: Int, val refreshRate: Float)

/**
 * The display mode Hive should ask the window for: the highest refresh rate available AT THE CURRENT
 * RESOLUTION, so a 120 Hz Pixel drives Hive's tab swipes, pager and animations at full rate instead of
 * sitting at 60 Hz — without forcing a resolution change (which would blur the UI and cost power). Returns
 * null when the current mode is already the fastest at its resolution (nothing to change), or when the
 * current mode isn't in the list.
 */
fun pickHighestRefreshMode(modes: List<DisplayModeSpec>, currentModeId: Int): Int? {
    val current = modes.firstOrNull { it.modeId == currentModeId } ?: return null
    val best = modes
        .filter { it.width == current.width && it.height == current.height }
        .maxByOrNull { it.refreshRate } ?: return null
    // Half a hertz of slack so floating-point rates (59.94 vs 60.0) don't read as an upgrade.
    return if (best.refreshRate > current.refreshRate + 0.5f) best.modeId else null
}

/**
 * Asks the window to run at the display's highest refresh rate for the current resolution, so tab swipes,
 * the pager and every animation are smooth on a high-refresh panel. Safe to call repeatedly (e.g. every
 * onResume); a no-op when the display has no faster mode or the request is already in place. This pins the
 * ceiling, not a constant rate — the OS still idles an LTPO panel down for static content, so it "uses the
 * power when needed" rather than burning battery on a still screen.
 */
fun Activity.requestHighestRefreshRate() {
    val display: Display? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display
        else @Suppress("DEPRECATION") windowManager.defaultDisplay
    display ?: return
    val modes = display.supportedModes.map { DisplayModeSpec(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }
    val best = pickHighestRefreshMode(modes, display.mode.modeId) ?: return
    if (window.attributes.preferredDisplayModeId == best) return
    window.attributes = window.attributes.apply { preferredDisplayModeId = best }
}
