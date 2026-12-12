package com.local.hive.mobile.wear

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme

/**
 * Hive's look on the watch: a true-black background (kind to the watch's OLED) with Hive's
 * honey-amber accent and charcoal surfaces, matching the phone app's identity.
 */
private val HiveWearColors = Colors(
    primary = Color(0xFFE6A52C),       // honey amber — Hive's accent
    primaryVariant = Color(0xFFBF8420),
    secondary = Color(0xFF9A9AA2),
    secondaryVariant = Color(0xFF6E6E76),
    background = Color.Black,            // OLED off-pixels save battery
    surface = Color(0xFF26262B),        // Hive charcoal, for chips and cards
    error = Color(0xFFE2554B),
    onPrimary = Color.Black,
    onSecondary = Color.Black,
    onBackground = Color.White,
    onSurface = Color.White,
    onSurfaceVariant = Color(0xFFC4C4CC),
    onError = Color.Black,
)

@Composable
fun HiveWearTheme(content: @Composable () -> Unit) {
    MaterialTheme(colors = HiveWearColors, content = content)
}
