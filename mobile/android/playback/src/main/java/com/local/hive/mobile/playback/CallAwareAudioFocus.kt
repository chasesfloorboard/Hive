package com.local.hive.mobile.playback

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import androidx.media3.common.Player

/** What Hive does with the sound when audio focus changes. */
enum class FocusAction { Duck, Restore, Pause }

/** What Hive does when it asks for focus as playback starts. */
enum class AcquireAction { Play, PlayDuckedUnderCall, Refuse }

/**
 * The pure rule for how Hive answers an audio-focus change.
 *
 * Hive departs from the plain media-player contract in exactly one place: a real phone/VoIP call.
 * A call takes focus with a transient-exclusive loss, which normally means "pause". The user wants
 * the music to duck under the call and keep playing instead (the way a nav prompt ducks it), so for
 * that one case — a transient-exclusive loss WHILE a call is on — Hive ducks. Everything else is the
 * ordinary contract: a lasting loss pauses, a "may duck" loss ducks, a gain restores, and any OTHER
 * transient-exclusive loss (Google Assistant, call screening, another player's brief grab) still
 * pauses — those are not calls, and ducking under them would, for instance, make the Assistant mishear.
 */
object CallDuckPolicy {
    /** The ducked level: a fifth of full, matching the system's own duck for nav prompts (~ -14 dB). */
    const val DUCK_LEVEL = 0.2f

    // android.media.AudioManager focus values, as literal ints so pure JVM tests need no android stub.
    const val GAIN = 1 // AUDIOFOCUS_GAIN
    const val LOSS = -1 // AUDIOFOCUS_LOSS
    const val LOSS_TRANSIENT = -2 // AUDIOFOCUS_LOSS_TRANSIENT
    const val LOSS_TRANSIENT_CAN_DUCK = -3 // AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK

    fun onFocusChange(change: Int, callOn: Boolean): FocusAction = when (change) {
        GAIN -> FocusAction.Restore
        LOSS -> FocusAction.Pause
        LOSS_TRANSIENT -> if (callOn) FocusAction.Duck else FocusAction.Pause
        LOSS_TRANSIENT_CAN_DUCK -> FocusAction.Duck
        else -> FocusAction.Restore
    }

    /**
     * What to do when Hive asks for focus to start playing. Normally focus must be granted to play. But a
     * call locks focus, so the request is refused while a call is on — and the user still wants the music,
     * played under the call (routed through the call's own channel, the low-quality sound heard under a
     * call). So a refusal during a call means "play, ducked" rather than "don't play". A refusal with no
     * call on is a genuine denial — don't play.
     */
    fun onAcquire(focusGranted: Boolean, callOn: Boolean): AcquireAction = when {
        focusGranted -> AcquireAction.Play
        callOn -> AcquireAction.PlayDuckedUnderCall
        else -> AcquireAction.Refuse
    }
}

/**
 * Hive's own audio-focus handling, so a call can duck the music instead of stopping it (which is all
 * ExoPlayer's built-in handling will ever do). It mirrors ExoPlayer's behaviour otherwise: it holds
 * focus across a transient loss and resumes on the way back; it gives focus up on a lasting loss and
 * stays paused; headphones coming out still pause it (ExoPlayer's "becoming noisy", left on). The one
 * new thing is the call duck (see [CallDuckPolicy]).
 *
 * ExoPlayer must be built with handleAudioFocus = false for this to be the only hand on focus.
 *
 * All of its own player calls carry [selfPausing] true, so the service's play/pause listener can tell
 * them from the user's and not fight them (re-requesting focus, or cancelling a drive's reclaim).
 */
@androidx.media3.common.util.UnstableApi
class CallAwareAudioFocus(
    private val audioManager: AudioManager,
    private val player: Player,
    private val handler: Handler,
    /** Whether a real call is ringing or on, right now. */
    private val callOn: () -> Boolean,
    /** Set the output level (1 = full), for ducking. Wired to the crossfader so both players follow. */
    private val setDuck: (Float) -> Unit,
    /** Called when focus is lost for good (another app took the sound), for the drive's one reclaim. */
    private val onLostForGood: () -> Unit = {},
    private val log: (String) -> Unit = {},
) {
    private val request: AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setWillPauseWhenDucked(false) // Hive ducks itself; the system must not pause it instead.
            .setOnAudioFocusChangeListener({ onFocusChange(it) }, handler)
            .build()

    private companion object {
        /** How often, while playing under a call, we re-check whether the call has ended. */
        const val RECLAIM_POLL_MS = 1000L
    }

    private var held = false
    private var ducked = false
    /** We paused for a transient loss (e.g. Assistant) and should resume when focus returns. */
    private var resumeOnGain = false
    /** Playing ducked under a call we couldn't take focus from; grab focus + go full when it ends. */
    private var playingUnderCall = false

    /** True while this class is driving the player itself, so the service's listener leaves it alone. */
    var selfPausing = false
        private set

    /**
     * Ask for focus as playback starts. True means go ahead and play. False means it was refused and the
     * caller should not play — EXCEPT during a call: a call locks focus so the request is refused, but the
     * music should still play, ducked, routed through the call's own channel (the low-quality mode the
     * user hears under a call). So during a call this returns true and ducks, then takes real focus and
     * lifts the duck once the call ends.
     */
    fun acquire(): Boolean {
        if (held) return true
        val granted = audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return when (CallDuckPolicy.onAcquire(granted, callOn())) {
            AcquireAction.Play -> { held = true; true }
            AcquireAction.PlayDuckedUnderCall -> {
                ducked = true; setDuck(CallDuckPolicy.DUCK_LEVEL)
                if (!playingUnderCall) { playingUnderCall = true; handler.postDelayed(::reclaimAfterCall, RECLAIM_POLL_MS) }
                log("play ducked under a call (the call holds focus)")
                true
            }
            AcquireAction.Refuse -> false
        }
    }

    /** While playing ducked under a call, watch for the call to end, then take focus and go full. */
    private fun reclaimAfterCall() {
        if (!playingUnderCall) return
        if (callOn()) { handler.postDelayed(::reclaimAfterCall, RECLAIM_POLL_MS); return }
        playingUnderCall = false
        if (audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) held = true
        lift()
        log("call ended — back to full volume")
    }

    /** Give focus back (the user stopped, or the service is going away) and lift any duck. */
    fun abandon() {
        if (held) { audioManager.abandonAudioFocusRequest(request); held = false }
        resumeOnGain = false
        playingUnderCall = false
        handler.removeCallbacks(::reclaimAfterCall)
        lift()
    }

    private fun lift() { if (ducked) { ducked = false; setDuck(1f) } }

    private fun pauseSelf() { selfPausing = true; try { player.pause() } finally { selfPausing = false } }
    private fun playSelf() { selfPausing = true; try { player.play() } finally { selfPausing = false } }

    private fun onFocusChange(change: Int) {
        when (CallDuckPolicy.onFocusChange(change, callOn())) {
            FocusAction.Duck -> {
                ducked = true
                setDuck(CallDuckPolicy.DUCK_LEVEL)
                log("duck (focus=$change, call=${callOn()})")
            }
            FocusAction.Restore -> {
                lift()
                if (resumeOnGain) { resumeOnGain = false; playSelf(); log("restore + resume (focus=$change)") }
                else log("restore (focus=$change)")
            }
            FocusAction.Pause -> {
                lift()
                if (change == CallDuckPolicy.LOSS) {
                    // Lost for good: stay paused, give focus up, and let a drive reclaim it once.
                    resumeOnGain = false
                    pauseSelf()
                    if (held) { audioManager.abandonAudioFocusRequest(request); held = false }
                    log("pause, focus gone (focus=$change)")
                    onLostForGood()
                } else {
                    // A transient grab that isn't a call (Assistant, call screening): pause, keep
                    // holding focus, and come back when it returns.
                    resumeOnGain = true
                    pauseSelf()
                    log("pause, will resume (focus=$change)")
                }
            }
        }
    }
}
