package com.local.hive.mobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView

/**
 * Holds the phone's screen on for exactly as long as this composable is in the
 * composition, then lets it sleep again. Call it from a screen that is "content
 * to look at" even when the finger is idle — the lyrics page, where the reader
 * watches the lines scroll and shouldn't have the display time out mid-song.
 *
 * It is deliberately scoped, not app-wide: the flag rides on the composition's
 * own view via [DisposableEffect], so leaving the screen (backing out of the
 * lyrics, or the exit animation finishing) runs [onDispose] and clears it. The
 * rest of Hive never keeps the screen awake. There is no pure logic to unit-test
 * here — it is only a platform flag tied to the view's lifetime — so it is
 * verified on the device.
 */
@Composable
fun KeepScreenAwake() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}
