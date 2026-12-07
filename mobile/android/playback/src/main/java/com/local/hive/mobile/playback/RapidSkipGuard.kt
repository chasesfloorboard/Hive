package com.local.hive.mobile.playback

/**
 * A circuit breaker for runaway skipping. When songs abandon themselves one after another within a
 * few seconds — a burst of playback errors, or tracks that end almost as soon as they start — this
 * trips so the caller can stop (pause) instead of tearing through the whole queue. A lone failure, or
 * failures spread across normal listening, never trips it; only a tight cluster does, and a track that
 * actually plays for a moment clears the run.
 *
 * Pure and clock-injected so it is unit-testable; [PlaybackService] supplies the time and does the
 * pausing and logging.
 */
class RapidSkipGuard(
    /** This many quick abandonments in a row trip the guard. */
    private val threshold: Int = 4,
    /** They only count as a run while they fall within this long a window of each other's start. */
    private val windowMs: Long = 12_000L,
) {
    private var count = 0
    private var firstAt = 0L

    /** Record a track abandoning itself (an error, or a near-instant end) at [now]; true once it trips. */
    fun recordSkip(now: Long): Boolean {
        if (count == 0 || now - firstAt > windowMs) {
            count = 1
            firstAt = now
        } else {
            count++
        }
        return count >= threshold
    }

    /** A track that actually played clears the run so the next isolated hiccup starts from zero. */
    fun reset() {
        count = 0
        firstAt = 0L
    }
}
