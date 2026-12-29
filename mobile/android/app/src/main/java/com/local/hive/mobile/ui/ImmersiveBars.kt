package com.local.hive.mobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Hides the system status and navigation bars for as long as this composable is in the tree, with the
 * standard "swipe in from the edge to reveal them again" behaviour. On leaving — or [enabled] going
 * false — the bars come straight back exactly as they were.
 *
 * It is how a screen that should be truly full-screen (the Visualizer) gets there: immersive while it is
 * open, every other screen untouched. The app is already edge-to-edge (MainActivity.enableEdgeToEdge),
 * so content fills the space behind the bars; this just takes the bars away until the user swipes.
 */
@Composable
fun ImmersiveSystemBars(enabled: Boolean = true) {
    val context = LocalContext.current
    DisposableEffect(context, enabled) {
        val window = context.findHostActivity()?.window
        if (enabled && window != null) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            val previousBehavior = controller.systemBarsBehavior
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            onDispose {
                controller.show(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior = previousBehavior
            }
        } else onDispose {}
    }
}
