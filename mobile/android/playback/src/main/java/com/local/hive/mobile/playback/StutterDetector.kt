package com.local.hive.mobile.playback

/**
 * Detects a mid-song playback stall — the gap you hear when the player runs out of buffered audio
 * while you want it playing (a network source that can't keep up, or the decoder/IO being starved)
 * and has to rebuffer. ExoPlayer reports this as a READY -> BUFFERING -> READY round-trip while
 * `playWhenReady` is true; the initial load of a song and a track change also pass through BUFFERING,
 * so those are excluded (they are not a stutter — the music wasn't playing yet).
 *
 * Pure (no Android types; the caller passes the clock and the raw player state), so the timing is
 * unit-tested directly. A separate path (AnalyticsListener.onAudioUnderrun) catches the other stutter
 * cause, an AudioTrack underrun from CPU starvation, which does not go through BUFFERING.
 */
class StutterDetector(private val minStallMs: Long = 150L) {
    private var prevState = STATE_IDLE
    private var stallStartMs = 0L
    // A track change (or seek) just happened: the BUFFERING that follows is a load, not a stall.
    private var loadingNotStall = false

    /** A song changed or the user seeked: the next BUFFERING is a fresh load, not a rebuffer stall. */
    fun onDiscontinuity() {
        loadingNotStall = true
        stallStartMs = 0L
    }

    /**
     * Feed every playback-state / play-when-ready change.
     * @return the stall length in ms when a mid-song rebuffer recovers (and it lasted at least
     *   [minStallMs], long enough to hear), otherwise null.
     */
    fun onState(state: Int, playWhenReady: Boolean, nowMs: Long): Long? {
        val was = prevState
        prevState = state
        when (state) {
            STATE_BUFFERING -> {
                if (was == STATE_READY && playWhenReady && !loadingNotStall) stallStartMs = nowMs
            }
            STATE_READY -> {
                loadingNotStall = false
                if (stallStartMs > 0L) {
                    val ms = nowMs - stallStartMs
                    stallStartMs = 0L
                    if (ms >= minStallMs) return ms
                }
            }
            else -> {
                // IDLE / ENDED: whatever was happening, it is not an ongoing rebuffer stall.
                stallStartMs = 0L
                loadingNotStall = false
            }
        }
        return null
    }

    companion object {
        // Mirror androidx.media3.common.Player.STATE_* so the detector stays free of Android types.
        const val STATE_IDLE = 1
        const val STATE_BUFFERING = 2
        const val STATE_READY = 3
        const val STATE_ENDED = 4
    }
}
