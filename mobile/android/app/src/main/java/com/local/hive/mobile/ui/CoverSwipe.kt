package com.local.hive.mobile.ui

/**
 * Pure geometry for the sideways Now Playing cover drag: how far the cover has moved maps to the
 * stereo pan, and which neighbour cover peeks in from the edge the cover is sliding toward. Kept here,
 * free of Compose, so it can be unit-tested; the screen supplies the pixels.
 */
object CoverSwipe {
    /**
     * Stereo balance for a sideways drag: the fraction of a cover width moved, clamped to [-1, 1].
     * Dragging right (positive) pans right, left pans left, so the sound follows the cover.
     */
    fun balance(swipePx: Float, coverWidthPx: Float): Float =
        if (coverWidthPx <= 0f) 0f else (swipePx / coverWidthPx).coerceIn(-1f, 1f)

    /**
     * The cover peeking in beside the dragged one, or null when it isn't dragged far enough to reveal
     * either neighbour. Dragging left (negative) reveals the next song from the right edge; dragging
     * right reveals the previous song from the left.
     */
    fun peek(swipePx: Float, nextArtworkUri: String?, previousArtworkUri: String?): String? = when {
        swipePx < 0f -> nextArtworkUri
        swipePx > 0f -> previousArtworkUri
        else -> null
    }
}
