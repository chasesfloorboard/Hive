package com.local.hive.mobile.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A slim scrollbar that fades in while a long list moves and fades back out when it rests,
 * so you can tell where you are and how much is left. One indicator for every list that can
 * grow past a screen — Favorites, Tracks, a playlist's songs, an artist's albums. It draws
 * nothing when the whole list already fits, and nothing on a list at rest.
 *
 * Position is by item index, not pixels: list items vary in height, and an index is both
 * cheap and accurate enough for an indicator. Apply to a LazyColumn that owns [state].
 * [endInset] moves the bar left of anything already pinned to the right edge (the A–Z index).
 */
fun Modifier.hiveScrollbar(
    state: LazyListState,
    color: Color = Color.White,
    width: Dp = 3.dp,
    minThumb: Dp = 28.dp,
    endInset: Dp = 2.dp,
): Modifier = composed {
    val moving = state.isScrollInProgress
    val alpha by animateFloatAsState(
        targetValue = if (moving) 0.5f else 0f,
        animationSpec = tween(durationMillis = if (moving) 120 else 700),
        label = "hiveScrollbarAlpha",
    )
    drawWithContent {
        drawContent()
        if (alpha <= 0.01f) return@drawWithContent
        val info = state.layoutInfo
        val total = info.totalItemsCount
        val onScreen = info.visibleItemsInfo.size
        // Everything fits (or nothing is there): no bar.
        if (total == 0 || onScreen == 0 || onScreen >= total) return@drawWithContent
        val wPx = width.toPx()
        val trackH = size.height
        val thumbH = (trackH * onScreen / total).coerceAtLeast(minThumb.toPx()).coerceAtMost(trackH)
        val scrollable = (total - onScreen).coerceAtLeast(1)
        val posFrac = (state.firstVisibleItemIndex.toFloat() / scrollable).coerceIn(0f, 1f)
        val y = (trackH - thumbH) * posFrac
        drawRoundRect(
            color = color.copy(alpha = alpha),
            topLeft = Offset(size.width - wPx - endInset.toPx(), y),
            size = Size(wPx, thumbH),
            cornerRadius = CornerRadius(wPx / 2f, wPx / 2f),
        )
    }
}
