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
    /** They count as one run while each falls within this long a window of the PREVIOUS one. */
    private val windowMs: Long = 12_000L,
) {
    private var count = 0
    private var lastAt = 0L

    /**
     * Record a track abandoning itself (an error, or a near-instant end) at [now]; true once it trips.
     *
     * The window is measured from the PREVIOUS abandonment, not the first of the run. A single unplayable
     * song (e.g. a stream that errors at 0 ms, is retried, and auto-skips straight back to itself under
     * repeat) fails on a steady cadence — a few seconds apart, paced by the failing network call — which a
     * window anchored on the first failure never caught: the third failure already fell outside it and reset
     * the count, so the run never reached [threshold] and the player retried that song forever.
     */
    fun recordSkip(now: Long): Boolean {
        if (count == 0 || now - lastAt > windowMs) {
            count = 1
        } else {
            count++
        }
        lastAt = now
        return count >= threshold
    }

    /** A track that actually played clears the run so the next isolated hiccup starts from zero. */
    fun reset() {
        count = 0
        lastAt = 0L
    }
}
