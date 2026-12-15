package com.local.hive.mobile.wearlink

/**
 * The watch shows a tap's result at once (play/pause flips, a skip shows the next song and its prefetched
 * cover) and keeps showing it until the phone's state agrees. It used to drop the prediction on the first
 * update the phone sent after the tap -- often one sent before the phone had acted on it -- so the screen
 * flicked back to the old song or icon for a second or two, then forward again.
 */
enum class WearTap { TOGGLE, NEXT, PREVIOUS }

object WearPrediction {
    /** The same song, as far as the watch can tell. */
    fun sameSong(a: WearState, b: WearState): Boolean = a.title == b.title && a.artist == b.artist

    /**
     * Whether the phone's [real] state has caught up with a [tap] the watch predicted as [predicted] from
     * [before]. Play/pause: the phone plays (or pauses) the same song. Next: the phone is on the predicted
     * song. Previous: the phone either restarts the song or goes back one, so any update that differs from
     * [before] settles it.
     */
    fun settled(tap: WearTap, before: WearState, predicted: WearState, real: WearState): Boolean = when (tap) {
        WearTap.TOGGLE -> sameSong(real, predicted) && real.isPlaying == predicted.isPlaying
        WearTap.NEXT -> sameSong(real, predicted)
        WearTap.PREVIOUS -> !sameSong(real, before) || real.positionMs < before.positionMs || real.isPlaying != before.isPlaying
    }

    /** Longest a prediction is shown without the phone agreeing (a lost command, the phone out of reach). */
    const val GIVE_UP_MS = 4_000L
}
