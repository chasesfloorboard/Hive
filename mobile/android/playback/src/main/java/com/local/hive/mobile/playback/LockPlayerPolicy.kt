package com.local.hive.mobile.playback

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.PowerManager
import android.view.Display

/** Transition of the phone's built-in screen (Display 0), independent of Android Auto virtual displays. */
enum class DisplayTransition { NONE, TURNED_ON, TURNED_OFF }

/**
 * Pure, testable decision rules for Hive's lock-screen player.
 *
 * Android Auto creates active virtual displays that keep global PowerManager.mWakefulness == Awake
 * for the entire drive, which suppresses ACTION_SCREEN_ON / ACTION_SCREEN_OFF broadcasts even as the
 * phone's own screen (Display.DEFAULT_DISPLAY) sleeps and wakes for taps or notifications.
 * Tracking Display.DEFAULT_DISPLAY directly and bounding wake-transition re-assertions solves both
 * car invisibility and notification-wake cover-ups without ever waking a sleeping screen.
 */
object LockPlayerPolicy {
    /** Matches android.view.Display.STATE_ON (constant integer so pure JVM unit tests need no stub). */
    const val STATE_ON = 2

    // AudioManager modes that mean a REAL phone/VoIP call is ringing or connected. Literal ints so
    // pure JVM unit tests need no android stub: MODE_RINGTONE=1, MODE_IN_CALL=2, MODE_IN_COMMUNICATION=3.
    const val AUDIO_MODE_RINGTONE = 1
    const val AUDIO_MODE_IN_CALL = 2
    const val AUDIO_MODE_IN_COMMUNICATION = 3

    /**
     * Whether the phone's audio mode means a real call is ringing or on, so the music lock player must
     * step aside for the system call screen. Deliberately matches ONLY the three call modes above and
     * EXCLUDES every other non-NORMAL mode — above all MODE_ASSISTANT_CONVERSATION, which Google
     * Assistant sets constantly in the car. The old test ("mode != MODE_NORMAL") treated every Assistant
     * reply, call-screening and ringtone-preview as "a call in progress" and silently suppressed the lock
     * player on the very next screen wake. Mirrors PlaybackService.onACall() so both agree on "a call".
     */
    fun isRealCallAudioMode(audioMode: Int): Boolean =
        audioMode == AUDIO_MODE_RINGTONE || audioMode == AUDIO_MODE_IN_CALL || audioMode == AUDIO_MODE_IN_COMMUNICATION

    /**
     * Whether a call is actively RINGING (incoming, not yet answered). This is the only call state for
     * which the lock player still steps aside: the system's incoming-call screen owns the display then, and
     * the full-screen card must never cover the Answer button. Once the call is answered (IN_CALL /
     * IN_COMMUNICATION) the user has asked for the card to show over it — they dismiss it themselves.
     */
    fun isIncomingCallRinging(audioMode: Int): Boolean = audioMode == AUDIO_MODE_RINGTONE

    /**
     * Window after opening in which a cover is SystemUI's own brief wake transition (a notification /
     * keyguard / AOD-exit takeover), which may be re-asserted once. On real devices that cover lands
     * within ~50-150 ms of the player opening; anything later is the user bringing another app to the
     * front (the camera via double-press power, a tapped notification), which must NOT be fought — see
     * [isForegroundAppCover]. 400 ms keeps a generous margin over the measured SystemUI transition while
     * staying well below a human's fastest deliberate app launch (~600 ms+).
     */
    const val REASSERT_WINDOW_MS = 400L

    /** Maximum automatic re-assertions per screen wake (1 makes wake loops mathematically impossible). */
    const val MAX_REASSERT_ATTEMPTS = 1

    /** Delay before the single bounded re-assert so SystemUI's notification/AOD wake animation settles. */
    const val REASSERT_DELAY_MS = 350L

    /** Coalesces DisplayListener(STATE_ON) and ACTION_SCREEN_ON firing milliseconds apart on the same wake. */
    const val DUPLICATE_WAKE_DEBOUNCE_MS = 350L

    /** Short post-wake recheck for the ~25–80 ms window where keyguard locks right after DREAMING_STOPPED. */
    const val POST_WAKE_LOCK_CHECK_DELAY_MS = 150L

    /** When the screen last went off (ACTION_SCREEN_OFF or Display 0 off); 0 if never. */
    @Volatile var screenOffAt: Long = 0L

    /** When the screen first woke after [screenOffAt]; 0 until it does. Later wake signals of the same wake keep the first time. */
    @Volatile var wokeAfterOffAt: Long = 0L

    fun noteScreenOff(nowMs: Long) {
        screenOffAt = nowMs
        wokeAfterOffAt = 0L
    }

    fun noteWake(nowMs: Long) {
        if (screenOffAt > 0L && wokeAfterOffAt == 0L) wokeAfterOffAt = nowMs
    }

    /**
     * Whether a player that stepped aside for another app (or was sent away) at [yieldedAtMs] may come
     * back on this wake: yes once the user has turned the screen off AFTER that and back on again --
     * whether or not the screen had fully powered down (on a Pixel it stays on for ~4 s after the power
     * press). A quick off/on is exactly how the user re-checks the lock player, so it always ends the
     * yield -- no camera-double-press exception (a real camera launch covers the card again on its own
     * via [isForegroundAppCover], so the card never fights it).
     */
    fun offOnCycleEndsYield(yieldedAtMs: Long, screenOffAtMs: Long, wokeAtMs: Long): Boolean =
        screenOffAtMs > yieldedAtMs && wokeAtMs >= screenOffAtMs

    /**
     * Why the player stopped being visible, when it was stopped while locked. The power button turning the
     * screen off (the phone is no longer interactive) is a SLEEP even if Display 0 still reads "on" -- a
     * Pixel keeps it on for ~4 s while fading out. Only with the phone still interactive is it another app
     * covering the player.
     */
    fun isSleepStop(displayAwake: Boolean, interactive: Boolean): Boolean = !displayAwake || !interactive

    /**
     * How long after a screen-off a stop still counts as the screen powering down. A Pixel holds Display 0
     * in STATE_ON and may keep `PowerManager.isInteractive` true for up to ~4 s while it fades to AOD, and
     * the activity's `onStop` lands ~0.5-1 s into that fade -- so 6 s clears the fade with margin while
     * staying far below any real "the user went to sleep, then minutes later opened an app" gap.
     */
    const val SLEEP_FADE_WINDOW_MS = 6_000L

    /**
     * Whether a stop is the screen powering down (not another app covering the player). True when a
     * screen-off / doze arrived recently and nothing has woken the screen since. This is the signal
     * [isSleepStop] alone misses: during a Pixel's AOD fade the display still reads awake and interactive,
     * so a sleep looks like a foreground-app cover and wrongly latches the player away. A real foreground
     * cover always follows a wake (which sets [wokeAfterOffAt]), so this never fires while the screen is up.
     */
    fun isStopWhileScreenGoingOff(screenOffAtMs: Long, wokeAfterOffAtMs: Long, nowMs: Long): Boolean =
        screenOffAtMs > 0L && wokeAfterOffAtMs == 0L && nowMs - screenOffAtMs in 0..SLEEP_FADE_WINDOW_MS

    /** Lead window before a scheduled alarm trigger (covers sunrise/pre-wake screens before alarm audio starts). */
    const val ALARM_PRE_WINDOW_MS = 5_000L

    /** Grace window after a scheduled alarm fires (covers silent/vibrate alarms and delayed audio start). */
    const val ALARM_POST_WINDOW_MS = 60_000L

    /**
     * Tracks Android's AOD / Doze dream state (`ACTION_DREAMING_STARTED` / `ACTION_DREAMING_STOPPED`).
     * On Pixel LTPO displays, entering AOD keeps `Display 0.state == STATE_ON` for ~4 seconds while
     * `policy == DOZE`; tracking dream state distinguishes that sleep transition from an awake screen.
     */
    @Volatile var isDreaming: Boolean = false

    /** True while Android reports active audio playback with `AudioAttributes.USAGE_ALARM`. */
    @Volatile var alarmAudioActive: Boolean = false

    /** True between a Clock app's ALARM_ALERT broadcast and its ALARM_DONE/DISMISS/SNOOZE broadcast. */
    @Volatile var alarmAlertBroadcastActive: Boolean = false

    /** Epoch ms of the next scheduled `AlarmManager.nextAlarmClock` trigger (0 if none). */
    @Volatile var scheduledAlarmTriggerAtMs: Long = 0L

    /** Epoch ms of a scheduled alarm that just reached its trigger time (retained across nextAlarmClock rollover). */
    @Volatile var recentlyFiredAlarmAtMs: Long = 0L

    /**
     * Updates the tracked scheduled alarm trigger time. If the previous alarm disappeared or advanced
     * right as its trigger time arrived, retain it in [recentlyFiredAlarmAtMs] so silent/vibrate alarms
     * and the pre-audio wake window still yield to the alarm screen. Cancelling an alarm well ahead of
     * its trigger time does not set [recentlyFiredAlarmAtMs].
     */
    fun updateScheduledAlarm(nextTriggerMs: Long, nowMs: Long) {
        val prev = scheduledAlarmTriggerAtMs
        if (prev > 0L && nextTriggerMs != prev && nowMs >= prev - ALARM_PRE_WINDOW_MS) {
            recentlyFiredAlarmAtMs = prev
        }
        scheduledAlarmTriggerAtMs = nextTriggerMs
    }

    /** Clears transient alarm alert / fired-window flags once the alarm is dismissed, snoozed, or phone unlocks. */
    fun clearFiredAlarmWindow() {
        alarmAlertBroadcastActive = false
        recentlyFiredAlarmAtMs = 0L
    }

    /** True when [nowMs] is inside an alarm's pre-wake or just-fired window. */
    fun isNearAlarmTrigger(triggerAtMs: Long, nowMs: Long): Boolean =
        triggerAtMs > 0L && nowMs in (triggerAtMs - ALARM_PRE_WINDOW_MS)..(triggerAtMs + ALARM_POST_WINDOW_MS)

    /** Pure check for whether an alarm is ringing or firing right now and must stay in front of the lock player. */
    fun isAlarmActive(
        alarmAudioActive: Boolean,
        alarmAlertBroadcastActive: Boolean,
        scheduledAlarmTriggerAtMs: Long,
        recentlyFiredAlarmAtMs: Long,
        nowMs: Long,
    ): Boolean =
        alarmAudioActive ||
            alarmAlertBroadcastActive ||
            isNearAlarmTrigger(scheduledAlarmTriggerAtMs, nowMs) ||
            isNearAlarmTrigger(recentlyFiredAlarmAtMs, nowMs)

    fun classifyDisplayTransition(previousState: Int, currentState: Int): DisplayTransition {
        val wasOn = previousState == STATE_ON
        val nowOn = currentState == STATE_ON
        return when {
            !wasOn && nowOn -> DisplayTransition.TURNED_ON
            wasOn && !nowOn -> DisplayTransition.TURNED_OFF
            else -> DisplayTransition.NONE
        }
    }

    /** Pure wakefulness check: Display 0 is ON and not currently in a Doze/AOD dream. */
    fun isScreenAwake(displayOn: Boolean, dreaming: Boolean): Boolean = displayOn && !dreaming

    /**
     * Whether a keyguard `unlocked -> locked` transition should raise the lock player immediately:
     * true only when Display 0 is awake (not entering AOD/sleep). Covers the race where
     * `setKeyguardShown` engages ~25–80 ms after `ACTION_DREAMING_STOPPED`.
     */
    fun shouldShowOnKeyguardLocked(
        wantsLockPlayer: Boolean,
        displayOn: Boolean,
        dreaming: Boolean,
    ): Boolean = wantsLockPlayer && displayOn && !dreaming

    /**
     * Whether LockPlayerActivity should schedule a single bounded re-assert after being pushed behind
     * the lock screen shortly after opening (e.g. when a notification wakes AOD/lock screen and
     * SystemUI finishes its wake transition ~50–150 ms after Display 0 turns on). Never re-asserts
     * over a phone call or an active/firing alarm.
     */
    fun shouldReassertOnStop(
        isLocked: Boolean,
        displayOn: Boolean,
        leaving: Boolean,
        sentAway: Boolean,
        inCall: Boolean,
        elapsedSinceOpenMs: Long,
        reassertAttempts: Int,
        alarmActive: Boolean = false,
    ): Boolean =
        isLocked &&
            displayOn &&
            !leaving &&
            !sentAway &&
            !inCall &&
            !alarmActive &&
            elapsedSinceOpenMs in 0..REASSERT_WINDOW_MS &&
            reassertAttempts < MAX_REASSERT_ATTEMPTS

    /**
     * True when the lock player was covered by another foreground activity the USER brought up — the
     * camera (double-press power), a tapped notification, any app launched over the lock screen — rather
     * than by SystemUI's brief wake-transition cover. SystemUI's cover lands within [REASSERT_WINDOW_MS]
     * of opening; a deliberate app launch comes only after the player has been visible a while. Such a
     * cover dismisses the player exactly like Back/Home (and it stays away until the screen truly sleeps
     * and wakes) — it must never be re-asserted over.
     */
    fun isForegroundAppCover(
        isLocked: Boolean,
        displayAwake: Boolean,
        leaving: Boolean,
        elapsedSinceOpenMs: Long,
    ): Boolean = isLocked && displayAwake && !leaving && elapsedSinceOpenMs > REASSERT_WINDOW_MS

    /**
     * When playback begins while the phone is locked AND its built-in screen is already awake (for example,
     * plugging into the car or receiving a notification wakes the lock screen 1–3 s before Android Auto
     * auto-resumes music), raise the lock player. Never raises when Display 0 is off or dozing.
     */
    fun shouldShowOnPlayStart(
        isPlaying: Boolean,
        isLocked: Boolean,
        displayOn: Boolean,
        dreaming: Boolean = false,
    ): Boolean = isPlaying && isLocked && displayOn && !dreaming

    /**
     * Live check for whether an alarm (or timer) is ringing or just triggered on this device.
     * Combines active `USAGE_ALARM` playback configurations, Clock alert broadcasts, and
     * `AlarmManager.nextAlarmClock` trigger timing (which also covers silent/vibrate alarms).
     */
    fun isAlarmActive(context: Context): Boolean {
        val nowMs = System.currentTimeMillis()
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
        val liveAlarmAudio = runCatching {
            am?.activePlaybackConfigurations?.any {
                it.audioAttributes.usage == android.media.AudioAttributes.USAGE_ALARM
            }
        }.getOrNull()
        if (liveAlarmAudio != null) alarmAudioActive = liveAlarmAudio
        val nextTrigger = runCatching {
            (context.getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager)
                ?.nextAlarmClock?.triggerTime ?: 0L
        }.getOrDefault(0L)
        updateScheduledAlarm(nextTrigger, nowMs)
        return isAlarmActive(
            alarmAudioActive = liveAlarmAudio ?: alarmAudioActive,
            alarmAlertBroadcastActive = alarmAlertBroadcastActive,
            scheduledAlarmTriggerAtMs = scheduledAlarmTriggerAtMs,
            recentlyFiredAlarmAtMs = recentlyFiredAlarmAtMs,
            nowMs = nowMs,
        )
    }

    /** Ground truth of whether the phone's own built-in screen (Display 0) is currently ON (not OFF/DOZE). */
    fun isDefaultDisplayOn(context: Context): Boolean {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        if (display != null) return display.state == Display.STATE_ON
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return pm?.isInteractive == true
    }

    /** True when Display 0 is physically ON and NOT dozing into Always-On Display. */
    fun isDefaultDisplayAwake(context: Context): Boolean = isScreenAwake(isDefaultDisplayOn(context), isDreaming)

    /** Readable name for Display.state in diagnostic car-log entries. */
    fun displayStateName(state: Int): String = when (state) {
        Display.STATE_OFF -> "off"
        Display.STATE_ON -> "on"
        Display.STATE_DOZE -> "doze"
        Display.STATE_DOZE_SUSPEND -> "doze_suspend"
        Display.STATE_ON_SUSPEND -> "on_suspend"
        else -> "state_$state"
    }
}
