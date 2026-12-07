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

    /** Window after opening in which a SystemUI notification/keyguard takeover may be re-asserted once. */
    const val REASSERT_WINDOW_MS = 2_000L

    /** Maximum automatic re-assertions per screen wake (1 makes wake loops mathematically impossible). */
    const val MAX_REASSERT_ATTEMPTS = 1

    /** Delay before the single bounded re-assert so SystemUI's notification/AOD wake animation settles. */
    const val REASSERT_DELAY_MS = 350L

    /** Coalesces DisplayListener(STATE_ON) and ACTION_SCREEN_ON firing milliseconds apart on the same wake. */
    const val DUPLICATE_WAKE_DEBOUNCE_MS = 350L

    /** Short post-wake recheck for the ~25–80 ms window where keyguard locks right after DREAMING_STOPPED. */
    const val POST_WAKE_LOCK_CHECK_DELAY_MS = 150L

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

    /**
     * True while any camera on the device is open (in use by some app). Set from a
     * `CameraManager.AvailabilityCallback`. The lock-screen player must never cover the camera:
     * double-tapping power on the lock screen launches the secure camera as a show-when-locked
     * activity, and without this the player's wake/re-assert path would pop up over it.
     */
    @Volatile var cameraInUse: Boolean = false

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
     * over a phone call, an active/firing alarm, or an open camera (the secure camera launched by
     * double-tapping power is itself a show-when-locked activity).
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
        cameraActive: Boolean = false,
    ): Boolean =
        isLocked &&
            displayOn &&
            !leaving &&
            !sentAway &&
            !inCall &&
            !alarmActive &&
            !cameraActive &&
            elapsedSinceOpenMs in 0..REASSERT_WINDOW_MS &&
            reassertAttempts < MAX_REASSERT_ATTEMPTS

    /**
     * Pure decision for why the lock-screen player may NOT be raised right now, or null if it may.
     * The camera, a call, and an alarm are all foreground things the player must never cover.
     * Ordering mirrors the order the host checks them in; the first blocker found is reported.
     */
    fun showBlockReason(
        enabled: Boolean,
        permitted: Boolean,
        inCall: Boolean,
        alarmActive: Boolean,
        cameraInUse: Boolean,
        sentAway: Boolean,
        isLocked: Boolean,
        withinCooldown: Boolean,
    ): String? = when {
        !enabled -> "disabled in settings"
        !permitted -> "no draw-over-other-apps permission"
        inCall -> "a call is in progress"
        alarmActive -> "an alarm is active"
        cameraInUse -> "the camera is open"
        sentAway -> "the user sent it away"
        !isLocked -> "phone is unlocked"
        withinCooldown -> "shown a moment ago"
        else -> null
    }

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
