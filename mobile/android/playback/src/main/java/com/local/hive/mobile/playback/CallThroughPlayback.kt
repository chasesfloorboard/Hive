package com.local.hive.mobile.playback

import android.media.AudioManager
import android.os.Build
import android.os.Handler
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * The pure rules for how a call changes playback.
 *
 * Hive departs from the plain media-player contract around a real phone or VoIP call, in two ways the
 * user asked for, in this order:
 *
 *  1. **A call pauses the music, so you can hear the caller.** The moment a call starts, Hive pauses —
 *     it does NOT keep the music blaring over the person talking. This is the default, polite thing.
 *  2. **You can then bring the music back, over the call.** If you press play while the call is still
 *     on, the music plays *during* the call. That takes two things ExoPlayer won't do on its own:
 *       - the call holds audio focus (with a LOCK flag), so ExoPlayer's own focus handling would just
 *         refuse to play — Hive turns that handling off for the duration of the call; and
 *       - the platform audio policy mutes anything tagged [C.USAGE_MEDIA] while a call is up
 *         (`PlaybackActivityMonitor.mutePlayersForCall`, plus Pixel's "AudioHardening" — confirmed live:
 *         ExoPlayer `state=PLAYING`, track `state:started`, yet `dumpsys audio` listed Hive under
 *         "muted player piids due to call/ring"). So Hive re-tags the music onto the call's own voice
 *         usage ([C.USAGE_VOICE_COMMUNICATION]) — the one stream the call-mute can't touch (muting it
 *         would mute the call) and the one routed to wherever the call is audible (earpiece, speaker,
 *         car, Bluetooth HFP). Playback is downlink-only, so the far side never hears it. Bluetooth
 *         quality drops to the call channel; the user has accepted that.
 *
 * When the call ends, Hive restores ordinary media playback and, if the music was playing when the call
 * came in (and the user didn't deliberately pause it during the call), resumes it — the familiar
 * "a call interrupts the music, the music comes back after" behaviour.
 *
 * Everything OUTSIDE a call is left exactly as ExoPlayer handles it: another app taking the sound pauses
 * Hive, a nav prompt ducks it, headphones coming out pause it, focus returning resumes it. That no-call
 * path is byte-for-byte unchanged, so this can't regress ordinary playback.
 */
object CallThroughPolicy {
    /**
     * ExoPlayer's `handleAudioFocus` flag for the current call state. `true` (no call) = ExoPlayer
     * manages focus normally. `false` (a call is on) = Hive controls play/pause through the call so a
     * manual resume isn't refused by the call's focus grab.
     */
    fun handleAudioFocus(callOn: Boolean): Boolean = !callOn

    /**
     * While a call is on, whether Hive MUST move the music onto the call's voice stream
     * ([C.USAGE_VOICE_COMMUNICATION]) to stay audible, or can leave it on the ordinary media stream
     * ([C.USAGE_MEDIA]) at full quality.
     *
     * Only a TELEPHONY call — a cellular call ([LockPlayerPolicy.AUDIO_MODE_IN_CALL]) or a ringing phone
     * ([LockPlayerPolicy.AUDIO_MODE_RINGTONE]) — force-mutes media (`PlaybackActivityMonitor
     * .mutePlayersForCall` + Pixel AudioHardening) and makes the Bluetooth headset/car drop the hi-fi
     * music profile (A2DP) for its hands-free voice profile. There the voice stream is the only audible
     * path, at the cost of the call's mono/narrow-band voice codec.
     *
     * A VoIP call ([LockPlayerPolicy.AUDIO_MODE_IN_COMMUNICATION], the mode a VoIP app sets) is owned by
     * the app, NOT telephony: it does not force-mute media and leaves A2DP up, so the music can stay on
     * the media stream in full stereo and mix alongside the call's voice on the voice stream. Forcing it
     * onto the voice stream there crushes quality for nothing — confirmed on-device, where during such a
     * call the call-mute list was empty and A2DP was not suspended, yet a stereo 44.1 kHz music track was
     * needlessly tagged onto the mono hands-free (SCO) voice device.
     */
    fun useVoiceStream(audioMode: Int): Boolean =
        audioMode == LockPlayerPolicy.AUDIO_MODE_IN_CALL || audioMode == LockPlayerPolicy.AUDIO_MODE_RINGTONE

    enum class Transition { Enter, Exit, None }

    /**
     * The edge to act on, given whether a call is on now and whether Hive is already managing the music
     * through a call. [Transition.Enter] on the way into a call (pause for the caller, arm the call
     * route for a manual resume), [Transition.Exit] on the way out (restore ordinary playback, resume
     * if the user still wants it), else none.
     */
    fun transition(callOn: Boolean, managingThroughCall: Boolean): Transition = when {
        callOn && !managingThroughCall -> Transition.Enter
        !callOn && managingThroughCall -> Transition.Exit
        else -> Transition.None
    }

    /**
     * Whether a call ending should resume the music: only when the user's standing intent is to play
     * and it isn't already playing. A player the user deliberately paused (during or before the call)
     * stays paused; one playing through the call just keeps going.
     */
    fun shouldResumeOnExit(userWantsPlay: Boolean, currentlyPlaying: Boolean): Boolean =
        userWantsPlay && !currentlyPlaying

    /** The outcome of folding one play/pause change into the tracked intent. */
    data class IntentUpdate(val userWantsPlay: Boolean, val consumedPendingSelf: Boolean)

    /**
     * How a `playWhenReady` change updates the tracked user intent.
     *
     * Hive pauses (and later resumes) the player itself around a call; those self-initiated changes
     * arrive back through the listener looking just like a user action ([Player
     * .PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST]). So when we're expecting one ([pendingSelf] = the
     * value we set), the first change to that value is consumed WITHOUT touching the user's intent —
     * otherwise Hive's own call-pause would read as "the user stopped the music" and kill the
     * resume-after-the-call. Any other genuine user/remote change sets the intent; a focus-loss or
     * becoming-noisy pause leaves it alone.
     */
    fun applyPlayWhenReadyChange(
        userWantsPlay: Boolean,
        pendingSelf: Boolean?,
        isUserOrRemote: Boolean,
        playWhenReady: Boolean,
    ): IntentUpdate = when {
        pendingSelf != null && pendingSelf == playWhenReady -> IntentUpdate(userWantsPlay, consumedPendingSelf = true)
        isUserOrRemote -> IntentUpdate(playWhenReady, consumedPendingSelf = false)
        else -> IntentUpdate(userWantsPlay, consumedPendingSelf = false)
    }
}

/**
 * Makes a call pause the music, and lets a manual resume play the music over the call. See
 * [CallThroughPolicy] for the why; this is the wiring.
 *
 * Outside a call it does nothing but watch; it never touches the player on the no-call path. On the way
 * INTO a call it pauses the music (so the caller is audible), turns the main player off ExoPlayer's own
 * audio-focus handling, and re-tags the audio onto the call's voice usage — so if the user now presses
 * play, the music plays over the call instead of being refused or muted. On the way OUT it restores the
 * ordinary media attributes, hands focus handling back to ExoPlayer, and resumes the music if the user
 * wanted it playing and hasn't deliberately paused it.
 *
 * The pause and any resume are done through [selfSetPlayWhenReady], which marks the change as Hive's own
 * so it doesn't get mistaken for the user pausing/playing (see [CallThroughPolicy.applyPlayWhenReadyChange]).
 *
 * "A call" is the AudioManager mode (ringing / in-call / in-communication), the same signal the rest of
 * Hive already uses for calls ([LockPlayerPolicy.isRealCallAudioMode] via [callOn]). On API 31+ it reacts
 * to [AudioManager.OnModeChangedListener]; below that (and as a belt-and-braces backstop) it polls the
 * mode. Only the main player is managed — the crossfade companion already runs with
 * `handleAudioFocus = false` under the main player's focus.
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
    /**
     * The phone's current AudioManager mode, used to tell a telephony call (music must ride the voice
     * stream to be heard) from a VoIP call (music can stay on the media stream at full quality). See
     * [CallThroughPolicy.useVoiceStream]. Defaults to a telephony mode so any caller or test that doesn't
     * supply it keeps the original always-voice-stream behaviour.
     */
    private val callAudioMode: () -> Int = { LockPlayerPolicy.AUDIO_MODE_IN_CALL },
    private val log: (String) -> Unit = {},
    /**
     * The attributes the music plays under WHILE a call is on: the call's own voice usage, so the
     * platform's media-mute-during-call leaves it alone and it routes to wherever the call is audible.
     */
    private val callAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_VOICE_COMMUNICATION)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build(),
    /**
     * Sets the final music gain in [0, 1]. While a call has the music on the voice stream, Hive drives
     * this from the system Media slider so the music keeps its own level (the Media slider is the Hive
     * volume); off the call it is handed back to 1 (pass-through) so the media stream scales the music
     * as usual. Default no-op so the no-call path and tests are unaffected.
     */
    private val musicGain: (Float) -> Unit = {},
    /** The current system Media-stream level as a [0, 1] gain, mirrored into [musicGain] during a call. */
    private val streamMusicLevel: () -> Float = { 1f },
) {
    private companion object {
        /** How often the mode is polled as a backstop (and the only signal below API 31). */
        const val POLL_MS = 1000L
        /** How often the Media-slider level is sampled while a call is on, so a drag tracks promptly. */
        const val VOLUME_POLL_MS = 150L
    }

    /** The user's own standing intent to play, tracked apart from focus/noisy/call pauses. */
    private var userWantsPlay = player.playWhenReady
    /** True while Hive is managing the music through a call (player off ExoPlayer's focus handling). */
    private var managingThroughCall = false
    /** True while the music is currently re-tagged onto the call's voice stream (telephony call only). */
    private var onVoiceStream = false
    /** The `playWhenReady` value of a change Hive made itself and is still waiting to see come back. */
    private var pendingSelf: Boolean? = null
    private var started = false

    private val playerListener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            val isUserOrRemote = reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST ||
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE
            val update = CallThroughPolicy.applyPlayWhenReadyChange(userWantsPlay, pendingSelf, isUserOrRemote, playWhenReady)
            userWantsPlay = update.userWantsPlay
            if (update.consumedPendingSelf) pendingSelf = null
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

    /** While a call has the music on the voice stream, keep the music gain tracking the Media slider. */
    private val volumePoll = object : Runnable {
        override fun run() {
            if (!managingThroughCall || !onVoiceStream) return
            musicGain(streamMusicLevel())
            handler.postDelayed(this, VOLUME_POLL_MS)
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
        handler.removeCallbacks(volumePoll)
        // Leave focus handling as ExoPlayer's own, so a restart is in the ordinary state. Don't resume
        // here — the service is going away.
        if (managingThroughCall) {
            managingThroughCall = false
            onVoiceStream = false
            runCatching { player.setAudioAttributes(musicAttributes, /* handleAudioFocus = */ true) }
            musicGain(1f)
        }
    }

    /** Pause/play the player as Hive's own action, so the listener doesn't read it as the user's intent. */
    private fun selfSetPlayWhenReady(play: Boolean) {
        if (player.playWhenReady == play) return // no change → no callback → nothing to disambiguate
        pendingSelf = play
        if (play) player.play() else player.pause()
    }

    private fun refresh() {
        when (CallThroughPolicy.transition(callOn(), managingThroughCall)) {
            CallThroughPolicy.Transition.Enter -> {
                managingThroughCall = true
                // Pause so the caller is audible (tracked as Hive's own, not the user giving up on the
                // music), then arm the call route: off ExoPlayer's focus handling (the call's focus grab
                // would otherwise refuse a resume). A manual play then plays the music over the call, on
                // whichever stream this call type requires (see applyStream / CallThroughPolicy).
                selfSetPlayWhenReady(false)
                applyStream(CallThroughPolicy.useVoiceStream(callAudioMode()))
                log("call started on ${streamName(onVoiceStream)}: paused for the caller; press play to bring the music over the call (wantsPlay=$userWantsPlay)")
            }
            CallThroughPolicy.Transition.Exit -> {
                managingThroughCall = false
                onVoiceStream = false
                player.setAudioAttributes(musicAttributes, /* handleAudioFocus = */ true)
                // Call over: stop tracking the Media slider and hand the gain back to full, so the music
                // is back on the media stream, controlled by the Media slider as normal.
                handler.removeCallbacks(volumePoll)
                musicGain(1f)
                val resume = CallThroughPolicy.shouldResumeOnExit(userWantsPlay, player.playWhenReady)
                if (resume) selfSetPlayWhenReady(true)
                log("call ended: ordinary playback restored (resumed=$resume)")
            }
            CallThroughPolicy.Transition.None -> {
                // A call can change mode while it's up — a phone ring (voice) answered into a VoIP app,
                // or call-waiting flipping a VoIP call to telephony. Re-pick the stream so the music is
                // never left needlessly crushed onto the voice codec, nor silently muted on the media one.
                if (managingThroughCall) {
                    val wantVoice = CallThroughPolicy.useVoiceStream(callAudioMode())
                    if (wantVoice != onVoiceStream) {
                        applyStream(wantVoice)
                        log("call stream switched to ${streamName(onVoiceStream)}")
                    }
                }
            }
        }
    }

    /**
     * Route the music for the current call. [voice] = ride the call's voice usage (telephony call: the
     * only audible path, lower quality). Otherwise keep the ordinary media usage at full quality (VoIP
     * call: media isn't muted and the hi-fi Bluetooth profile stays up). Either way ExoPlayer's own focus
     * handling stays OFF so the call app's focus grab can't pause the music Hive is holding through the call.
     */
    private fun applyStream(voice: Boolean) {
        onVoiceStream = voice
        if (voice) {
            player.setAudioAttributes(callAttributes, /* handleAudioFocus = */ false)
            // On the voice stream the Media slider doesn't scale the music, so Hive mirrors it into the
            // final gain itself and keeps tracking it.
            musicGain(streamMusicLevel())
            handler.removeCallbacks(volumePoll)
            handler.postDelayed(volumePoll, VOLUME_POLL_MS)
        } else {
            // Media stream: the system Media volume scales the music natively, so stop mirroring and hand
            // the gain back to pass-through.
            handler.removeCallbacks(volumePoll)
            player.setAudioAttributes(musicAttributes, /* handleAudioFocus = */ false)
            musicGain(1f)
        }
    }

    private fun streamName(voice: Boolean): String =
        if (voice) "voice stream (telephony call)" else "media stream (full quality)"
}
