package com.local.hive.mobile.playback

/**
 * What to do when the player hits an error on the current song — so it never sits wedged in
 * STATE_IDLE on a song that errors again on every play, which shows up as a scrubber frozen at
 * zero, a dead play button, and a media session the car reads as "nothing playing" and drops.
 *
 * Pure decision; [PlaybackService.onPlayerError] carries it out.
 */
object PlaybackRecovery {
    enum class Action {
        /** A YouTube Music song: forget its stale link and try the same song again (once). */
        RetryFreshYtm,
        /** A song streamed from Hive on the PC that died: stream it from YouTube Music instead. */
        RetryViaYtm,
        /** Give up on this song and move to the next one in the queue. */
        SkipToNext,
        /**
         * Nothing left to try and nowhere to go: drop the broken song so the player leaves the error
         * state and stays usable, instead of freezing on a song it cannot play.
         */
        DropBroken,
    }

    /**
     * @param isYtm       the song plays from YouTube Music (a `ytm:` address)
     * @param isPcStream  the song streams from Hive on the PC
     * @param ytmEnabled  YouTube Music is available to fall back to
     * @param retriedYtm  this same song was already retried once on a fresh YouTube Music link
     * @param hasNext     another song follows it in the queue
     */
    fun decide(isYtm: Boolean, isPcStream: Boolean, ytmEnabled: Boolean, retriedYtm: Boolean, hasNext: Boolean): Action = when {
        isYtm && !retriedYtm -> Action.RetryFreshYtm
        isPcStream && ytmEnabled -> Action.RetryViaYtm
        hasNext -> Action.SkipToNext
        else -> Action.DropBroken
    }
}
