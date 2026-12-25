package com.local.hive.mobile.playback

import android.media.AudioManager
import android.os.Build
import android.os.Handler
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * The pure rule for whether a call is on right now, and what that means for audio focus.
 *
 * Hive departs from the plain media-player contract in exactly one place: a real phone or VoIP call.
 * The user wants a call NOT to stop the music — it should keep playing, at full volume, on whatever
 * they are listening on (speaker, wired, Bluetooth; quality on Bluetooth may drop to the call's own
 * low-quality channel, which is fine and is how it worked for them before). ExoPlayer's built-in
 * audio-focus handling can only ever answer a call's focus grab by pausing (or, at best, deep-ducking
 * on a channel a headset can't surface mid-call — the mistake that regressed this twice before). So
 * while a call is on, Hive simply stops letting a focus loss touch the music.
 *
 * Releasing focus is necessary but NOT sufficient, and that's the trap this had fallen into. The
 * platform audio policy mutes *media* while a call is up — `PlaybackActivityMonitor.mutePlayersForCall`
 * silences every player tagged [C.USAGE_MEDIA] (and Pixel's "AudioHardening" does the same), regardless
 * of focus. Confirmed live on the real phone in a car: ExoPlayer was `state=PLAYING`, its track
 * `state:started`, yet `dumpsys audio` listed it under "muted player piids due to call/ring". Focus was
 * already released; the mute sat on top of it. So while a call is on, Hive also RE-TAGS the music off
 * the media usage and onto the call's own voice usage ([C.USAGE_VOICE_COMMUNICATION]) — the one stream
 * the call-mute can't touch (muting it would mute the call) and the one that routes to exactly wherever
 * the call is audible (earpiece, speaker, car, Bluetooth HFP). Playback is downlink-only, so the other
 * party never hears it. Bluetooth quality drops to the call channel; the user has accepted that.
 *
 * Everything OUTSIDE a call is left exactly as ExoPlayer handles it: another app taking the sound
 * pauses Hive, a nav prompt ducks it, headphones coming out pause it, and focus returning resumes it.
 * That no-call path is byte-for-byte unchanged, so this can't regress ordinary playback.
 */
object CallThroughPolicy {
    /**
     * ExoPlayer's `handleAudioFocus` flag for the current call state. `true` (no call) = ExoPlayer
     * manages focus normally. `false` (a call is on) = Hive holds the music through the call.
     */
    fun handleAudioFocus(callOn: Boolean): Boolean = !callOn

    enum class Transition { Enter, Exit, None }

    /**
     * The edge to act on, given whether a call is on now and whether Hive is already holding the
     * music through a call. [Transition.Enter] on the way into a call (release focus, resume if the
     * user wanted to play), [Transition.Exit] on the way out (hand focus back to ExoPlayer), else none.
     */
    fun transition(callOn: Boolean, holdingThroughCall: Boolean): Transition = when {
        callOn && !holdingThroughCall -> Transition.Enter
        !callOn && holdingThroughCall -> Transition.Exit
        else -> Transition.None
    }
}

/**
 * Keeps the music playing through a call. Outside a call it does nothing but watch; it never touches
 * the player on the no-call path. On the way into a call it flips the main player off ExoPlayer's own
 * audio-focus handling (so the call's focus grab no longer pauses it), re-tags the audio onto the
 * call's voice usage (so the platform's media-mute-during-call can't silence it), and, if the user
 * had the music playing, re-asserts play so a focus-loss pause that raced the call in is undone. On
 * the way out it restores the ordinary media attributes and hands focus handling back to ExoPlayer,
 * exactly as before the call.
 *
 * "A call" is the AudioManager mode (ringing / in-call / in-communication), the same signal the rest
 * of Hive already uses for calls ([LockPlayerPolicy.isRealCallAudioMode] via [callOn]). On API 31+ it
 * reacts to [AudioManager.OnModeChangedListener]; below that (and as a belt-and-braces backstop) it
 * polls the mode. Only the main player is managed — the crossfade companion already runs with
 * `handleAudioFocus = false` under the main player's focus, so it follows along for free.
 *
 * All methods must be called on the player's application thread (the main thread here).
 */
@UnstableApi
class CallThroughController(
    private val audioManager: AudioManager,
    private val player: Player,
    private val handler: Handler,
    private val musicAttributes: AudioAttributes,
    private val callOn: () -> Boolean,
    private val log: (String) -> Unit = {},
    /**
     * The attributes the music plays under WHILE a call is on: the call's own voice usage, so the
     * platform's media-mute-during-call leaves it alone and it routes to wherever the call is audible.
     * Defaults from [musicAttributes]'s flags so only the usage/content changes.
     */
    private val callAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_VOICE_COMMUNICATION)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build(),
) {
    private companion object {
        /** How often the mode is polled as a backstop (and the only signal below API 31). */
        const val POLL_MS = 1000L
    }

    /** The user's own intent to play, tracked apart from focus/noisy pauses, so a resume is honest. */
    private var userWantsPlay = player.playWhenReady
    /** True while the music is being held through a call (main player off ExoPlayer's focus handling). */
    private var holdingThroughCall = false
    private var started = false

    private val playerListener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // Only the user (or a remote control — car/headset/notification) changes the play intent.
            // A focus-loss or becoming-noisy pause must NOT, or we'd resume against the user's wish.
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST ||
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE
            ) {
                userWantsPlay = playWhenReady
            }
            refresh()
        }
    }

    private val modeListener: AudioManager.OnModeChangedListener? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AudioManager.OnModeChangedListener { refresh() }
        } else null

    private val poll = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, POLL_MS)
        }
    }

    fun start() {
        if (started) return
        started = true
        player.addListener(playerListener)
        val listener = modeListener
        if (listener != null) {
            runCatching { audioManager.addOnModeChangedListener({ handler.post(it) }, listener) }
        } else {
            handler.postDelayed(poll, POLL_MS)
        }
        refresh()
    }

    fun stop() {
        if (!started) return
        started = false
        player.removeListener(playerListener)
        modeListener?.let { runCatching { audioManager.removeOnModeChangedListener(it) } }
        handler.removeCallbacks(poll)
        // Leave focus handling as ExoPlayer's own, so a restart is in the ordinary state.
        if (holdingThroughCall) {
            holdingThroughCall = false
            runCatching { player.setAudioAttributes(musicAttributes, /* handleAudioFocus = */ true) }
        }
    }

    private fun refresh() {
        when (CallThroughPolicy.transition(callOn(), holdingThroughCall)) {
            CallThroughPolicy.Transition.Enter -> {
                holdingThroughCall = true
                // Release focus AND move off the media usage onto the call's voice usage — releasing
                // focus alone isn't enough, the platform mutes USAGE_MEDIA outright during a call.
                player.setAudioAttributes(callAttributes, /* handleAudioFocus = */ false)
                // A call that arrived while playing may have already focus-paused the player; undo it,
                // but only if the user actually wanted it playing. A paused-by-the-user player stays paused.
                if (userWantsPlay && !player.playWhenReady) player.play()
                log("call on: holding the music through the call (voice usage, focus released), wantsPlay=$userWantsPlay")
            }
            CallThroughPolicy.Transition.Exit -> {
                holdingThroughCall = false
                player.setAudioAttributes(musicAttributes, /* handleAudioFocus = */ true)
                log("call ended: audio focus back to ExoPlayer's own handling")
            }
            CallThroughPolicy.Transition.None -> {}
        }
    }
}
