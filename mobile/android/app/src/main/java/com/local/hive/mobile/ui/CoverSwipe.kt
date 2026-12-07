package com.local.hive.mobile.ui

/**
 * Pure geometry for the sideways Now Playing cover drag: how far the cover has moved maps to the
 * stereo pan, and which neighbour cover peeks in from the edge the cover is sliding toward. Kept here,
 * free of Compose, so it can be unit-tested; the screen supplies the pixels.
 */
object CoverSwipe {
    /**
     * How far a slow drag must travel, as a fraction of the cover's width, before letting go skips the
     * song. Below this the drag only pans and springs back; a flick skips at any distance. Panning and
     * skipping share one sideways motion, so this is what keeps a pan from turning into a skip.
     */
    const val SKIP_FRACTION = 0.6f

    /**
     * Stereo balance for a sideways drag, clamped to [-1, 1]. Full hard-left/right is reached exactly at
     * the skip-commit distance ([SKIP_FRACTION] of a cover width), so the whole pan range is usable
     * before a drag would skip. Dragging right (positive) pans right, left pans left: the sound follows
     * the cover.
     */
    fun balance(swipePx: Float, coverWidthPx: Float): Float {
        val span = coverWidthPx * SKIP_FRACTION
        return if (span <= 0f) 0f else (swipePx / span).coerceIn(-1f, 1f)
    }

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
