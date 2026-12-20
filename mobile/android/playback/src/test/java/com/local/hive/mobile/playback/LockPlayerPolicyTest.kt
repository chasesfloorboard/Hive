package com.local.hive.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockPlayerPolicyTest {

    @Test
    fun displayTransitionsDetectOnAndOffAcrossDozeAndOffStates() {
        // Off (1) -> On (2)
        assertEquals(DisplayTransition.TURNED_ON, LockPlayerPolicy.classifyDisplayTransition(1, 2))
        // Doze (3) / DozeSuspend (4) -> On (2) (Pixel AOD waking for notification or tap in car)
        assertEquals(DisplayTransition.TURNED_ON, LockPlayerPolicy.classifyDisplayTransition(3, 2))
        assertEquals(DisplayTransition.TURNED_ON, LockPlayerPolicy.classifyDisplayTransition(4, 2))
        // On (2) -> Off (1) / Doze (3) / DozeSuspend (4)
        assertEquals(DisplayTransition.TURNED_OFF, LockPlayerPolicy.classifyDisplayTransition(2, 1))
        assertEquals(DisplayTransition.TURNED_OFF, LockPlayerPolicy.classifyDisplayTransition(2, 3))
        assertEquals(DisplayTransition.TURNED_OFF, LockPlayerPolicy.classifyDisplayTransition(2, 4))
        // Non-interactive transitions stay NONE
        assertEquals(DisplayTransition.NONE, LockPlayerPolicy.classifyDisplayTransition(1, 3))
        assertEquals(DisplayTransition.NONE, LockPlayerPolicy.classifyDisplayTransition(3, 4))
        assertEquals(DisplayTransition.NONE, LockPlayerPolicy.classifyDisplayTransition(2, 2))
    }

    @Test
    fun realCallAudioModeMatchesOnlyActualCallModesNotAssistantOrOtherModes() {
        // Real call modes: ringtone (1), in-call (2), VoIP/in-communication (3) -> step aside.
        assertTrue(LockPlayerPolicy.isRealCallAudioMode(1))
        assertTrue(LockPlayerPolicy.isRealCallAudioMode(2))
        assertTrue(LockPlayerPolicy.isRealCallAudioMode(3))
        // NORMAL (0) is never a call.
        assertFalse(LockPlayerPolicy.isRealCallAudioMode(0))
        // The regression this guards: every OTHER non-NORMAL mode must NOT read as a call, above all
        // MODE_ASSISTANT_CONVERSATION (Google Assistant, used constantly in the car), plus call-screening
        // (4) and the redirect modes (5, 6). The old "mode != MODE_NORMAL" test suppressed the lock
        // player for all of these.
        assertFalse(LockPlayerPolicy.isRealCallAudioMode(4))
        assertFalse(LockPlayerPolicy.isRealCallAudioMode(5))
        assertFalse(LockPlayerPolicy.isRealCallAudioMode(6))
        assertFalse(LockPlayerPolicy.isRealCallAudioMode(14)) // a higher assistant/other mode value
    }

    @Test
    fun incomingCallRingingMatchesOnlyTheRingtoneModeSoAnsweredCallsStillShowTheCard() {
        // Only RINGTONE (1, incoming not-yet-answered) stands the card down — it must never cover Answer.
        assertTrue(LockPlayerPolicy.isIncomingCallRinging(1))
        // An ANSWERED call (in-call 2, VoIP 3) no longer suppresses: the user asked the card to show over
        // it and dismisses it themselves. This is the behaviour change from "suppress on any call".
        assertFalse(LockPlayerPolicy.isIncomingCallRinging(2))
        assertFalse(LockPlayerPolicy.isIncomingCallRinging(3))
        // Normal and every other mode: not ringing.
        assertFalse(LockPlayerPolicy.isIncomingCallRinging(0))
        assertFalse(LockPlayerPolicy.isIncomingCallRinging(4))
        assertFalse(LockPlayerPolicy.isIncomingCallRinging(14))
    }

    @Test
    fun reassertAllowedOnceWithinWakeWindowWhileLockedAndDisplayOn() {
        assertTrue(
            LockPlayerPolicy.shouldReassertOnStop(
                isLocked = true,
                displayOn = true,
                leaving = false,
                sentAway = false,
                inCall = false,
                elapsedSinceOpenMs = 113L,
                reassertAttempts = 0,
            ),
        )
        // Second attempt on the same wake is always refused (prevents loops)
        assertFalse(
            LockPlayerPolicy.shouldReassertOnStop(
                isLocked = true,
                displayOn = true,
                leaving = false,
                sentAway = false,
                inCall = false,
                elapsedSinceOpenMs = 500L,
                reassertAttempts = 1,
            ),
        )
    }

    @Test
    fun aDeliberateAppCoverIsDistinguishedFromSystemUisBriefWakeTransitionCover() {
        // SystemUI's own wake-transition cover lands within the re-assert window (measured ~28-125 ms on
        // device): that is NOT a foreground-app cover, so it may still be re-asserted.
        assertFalse(LockPlayerPolicy.isForegroundAppCover(isLocked = true, displayAwake = true, leaving = false, elapsedSinceOpenMs = 66L))
        assertFalse(LockPlayerPolicy.isForegroundAppCover(isLocked = true, displayAwake = true, leaving = false, elapsedSinceOpenMs = LockPlayerPolicy.REASSERT_WINDOW_MS))
        assertTrue(LockPlayerPolicy.shouldReassertOnStop(isLocked = true, displayOn = true, leaving = false, sentAway = false, inCall = false, elapsedSinceOpenMs = 66L, reassertAttempts = 0))

        // The user opening the camera (double-press power) or tapping a notification comes only after the
        // player has been visible a while (681 ms in the real bug report): that IS a foreground-app cover,
        // dismissed like Back/Home and never re-asserted.
        assertTrue(LockPlayerPolicy.isForegroundAppCover(isLocked = true, displayAwake = true, leaving = false, elapsedSinceOpenMs = 681L))
        assertFalse(LockPlayerPolicy.shouldReassertOnStop(isLocked = true, displayOn = true, leaving = false, sentAway = false, inCall = false, elapsedSinceOpenMs = 681L, reassertAttempts = 0))

        // Only while locked, with the screen awake, and not already leaving.
        assertFalse(LockPlayerPolicy.isForegroundAppCover(isLocked = false, displayAwake = true, leaving = false, elapsedSinceOpenMs = 681L))
        assertFalse(LockPlayerPolicy.isForegroundAppCover(isLocked = true, displayAwake = false, leaving = false, elapsedSinceOpenMs = 681L))
        assertFalse(LockPlayerPolicy.isForegroundAppCover(isLocked = true, displayAwake = true, leaving = true, elapsedSinceOpenMs = 681L))
    }

    @Test
    fun reassertRefusedWhenDisplayOffUnlockedDismissedInCallOrPastWindow() {
        assertFalse(LockPlayerPolicy.shouldReassertOnStop(isLocked = true, displayOn = false, leaving = false, sentAway = false, inCall = false, elapsedSinceOpenMs = 100L, reassertAttempts = 0))
        assertFalse(LockPlayerPolicy.shouldReassertOnStop(isLocked = false, displayOn = true, leaving = false, sentAway = false, inCall = false, elapsedSinceOpenMs = 100L, reassertAttempts = 0))
        assertFalse(LockPlayerPolicy.shouldReassertOnStop(isLocked = true, displayOn = true, leaving = true, sentAway = false, inCall = false, elapsedSinceOpenMs = 100L, reassertAttempts = 0))
        assertFalse(LockPlayerPolicy.shouldReassertOnStop(isLocked = true, displayOn = true, leaving = false, sentAway = true, inCall = false, elapsedSinceOpenMs = 100L, reassertAttempts = 0))
        assertFalse(LockPlayerPolicy.shouldReassertOnStop(isLocked = true, displayOn = true, leaving = false, sentAway = false, inCall = true, elapsedSinceOpenMs = 100L, reassertAttempts = 0))
        assertFalse(LockPlayerPolicy.shouldReassertOnStop(isLocked = true, displayOn = true, leaving = false, sentAway = false, inCall = false, elapsedSinceOpenMs = 2_500L, reassertAttempts = 0))
    }

    @Test
    fun playStartOnlyShowsWhenPlayingLockedAndDisplayAlreadyOn() {
        assertTrue(LockPlayerPolicy.shouldShowOnPlayStart(isPlaying = true, isLocked = true, displayOn = true, dreaming = false))
        assertFalse(LockPlayerPolicy.shouldShowOnPlayStart(isPlaying = true, isLocked = true, displayOn = true, dreaming = true))
        assertFalse(LockPlayerPolicy.shouldShowOnPlayStart(isPlaying = true, isLocked = true, displayOn = false, dreaming = false))
        assertFalse(LockPlayerPolicy.shouldShowOnPlayStart(isPlaying = true, isLocked = false, displayOn = true, dreaming = false))
        assertFalse(LockPlayerPolicy.shouldShowOnPlayStart(isPlaying = false, isLocked = true, displayOn = true, dreaming = false))
    }

    @Test
    fun dreamStateSeparatesPixelAodTransitionFromAwakeDisplayAndAllowsPostWakeKeyguardLock() {
        // During Pixel's ~4s AOD fade-in, Display 0 stays STATE_ON while dreaming == true.
        assertFalse(LockPlayerPolicy.isScreenAwake(displayOn = true, dreaming = true))
        assertTrue(LockPlayerPolicy.isScreenAwake(displayOn = true, dreaming = false))
        assertFalse(LockPlayerPolicy.isScreenAwake(displayOn = false, dreaming = false))

        // Keyguard locking while entering AOD/sleep must NOT launch the player.
        assertFalse(LockPlayerPolicy.shouldShowOnKeyguardLocked(wantsLockPlayer = true, displayOn = true, dreaming = true))
        assertFalse(LockPlayerPolicy.shouldShowOnKeyguardLocked(wantsLockPlayer = true, displayOn = false, dreaming = false))

        // Keyguard locking right after DREAMING_STOPPED (awake & not dreaming) MUST raise the player.
        assertTrue(LockPlayerPolicy.shouldShowOnKeyguardLocked(wantsLockPlayer = true, displayOn = true, dreaming = false))
        assertFalse(LockPlayerPolicy.shouldShowOnKeyguardLocked(wantsLockPlayer = false, displayOn = true, dreaming = false))
    }

    @Test
    fun activeAlarmBlocksReassertAndDetectsAudioBroadcastAndScheduledTriggerWindows() {
        val alarmAt = 1_000_000L
        // Hours before alarm: not active.
        assertFalse(LockPlayerPolicy.isAlarmActive(false, false, alarmAt, 0L, nowMs = alarmAt - 600_000L))
        // Pre-wake window (e.g. sunrise screen 2s before alarm): active.
        assertTrue(LockPlayerPolicy.isAlarmActive(false, false, alarmAt, 0L, nowMs = alarmAt - 2_000L))
        // Alarm audio playing even outside any scheduled window (e.g. timer or long-ringing alarm): active.
        assertTrue(LockPlayerPolicy.isAlarmActive(true, false, 0L, 0L, nowMs = alarmAt + 500_000L))
        // Clock broadcast alert active (e.g. vibrate-only alarm): active.
        assertTrue(LockPlayerPolicy.isAlarmActive(false, true, 0L, 0L, nowMs = alarmAt + 500_000L))

        // Re-assert onStop MUST be refused when an alarm is active.
        assertFalse(
            LockPlayerPolicy.shouldReassertOnStop(
                isLocked = true,
                displayOn = true,
                leaving = false,
                sentAway = false,
                inCall = false,
                elapsedSinceOpenMs = 150L,
                reassertAttempts = 0,
                alarmActive = true,
            ),
        )
    }

    @Test
    fun scheduledAlarmRolloverRetainsFiredWindowWhileEarlyCancelDoesNot() {
        LockPlayerPolicy.scheduledAlarmTriggerAtMs = 0L
        LockPlayerPolicy.recentlyFiredAlarmAtMs = 0L
        LockPlayerPolicy.alarmAlertBroadcastActive = false

        val morningAlarm = 2_000_000L
        val tomorrowAlarm = morningAlarm + 86_400_000L

        // Alarm scheduled for morning.
        LockPlayerPolicy.updateScheduledAlarm(morningAlarm, nowMs = morningAlarm - 3_600_000L)
        assertEquals(morningAlarm, LockPlayerPolicy.scheduledAlarmTriggerAtMs)
        assertEquals(0L, LockPlayerPolicy.recentlyFiredAlarmAtMs)

        // Cancelling the alarm 5 minutes early should NOT arm the fired window.
        LockPlayerPolicy.updateScheduledAlarm(0L, nowMs = morningAlarm - 300_000L)
        assertEquals(0L, LockPlayerPolicy.recentlyFiredAlarmAtMs)

        // Re-schedule morning alarm, then let AlarmManager roll it over to tomorrow right as it fires.
        LockPlayerPolicy.updateScheduledAlarm(morningAlarm, nowMs = morningAlarm - 60_000L)
        LockPlayerPolicy.updateScheduledAlarm(tomorrowAlarm, nowMs = morningAlarm + 50L)
        assertEquals(tomorrowAlarm, LockPlayerPolicy.scheduledAlarmTriggerAtMs)
        assertEquals(morningAlarm, LockPlayerPolicy.recentlyFiredAlarmAtMs)
        assertTrue(
            LockPlayerPolicy.isAlarmActive(
                alarmAudioActive = false,
                alarmAlertBroadcastActive = false,
                scheduledAlarmTriggerAtMs = LockPlayerPolicy.scheduledAlarmTriggerAtMs,
                recentlyFiredAlarmAtMs = LockPlayerPolicy.recentlyFiredAlarmAtMs,
                nowMs = morningAlarm + 5_000L,
            ),
        )

        // Dismiss/unlock clears the transient fired window.
        LockPlayerPolicy.clearFiredAlarmWindow()
        assertFalse(
            LockPlayerPolicy.isAlarmActive(
                alarmAudioActive = false,
                alarmAlertBroadcastActive = false,
                scheduledAlarmTriggerAtMs = LockPlayerPolicy.scheduledAlarmTriggerAtMs,
                recentlyFiredAlarmAtMs = LockPlayerPolicy.recentlyFiredAlarmAtMs,
                nowMs = morningAlarm + 5_000L,
            ),
        )
    }

    @Test
    fun thePowerButtonTurningTheScreenOffIsSleepEvenWhileThePixelScreenStillReadsOn() {
        // Pixel keeps Display 0 "on" for ~4 s after the power press, but the phone is no longer interactive.
        assertTrue(LockPlayerPolicy.isSleepStop(displayAwake = true, interactive = false))
        assertTrue(LockPlayerPolicy.isSleepStop(displayAwake = false, interactive = true))
        // Still interactive and awake: another app really covered the player.
        assertFalse(LockPlayerPolicy.isSleepStop(displayAwake = true, interactive = true))
    }

    @Test
    fun anyScreenOffAndOnBringsThePlayerBackIncludingAQuickCycle() {
        val yielded = 10_000L
        // Off, then on 1.2 s later (before the Pixel screen fully powered down): the player comes back.
        assertTrue(LockPlayerPolicy.offOnCycleEndsYield(yielded, screenOffAtMs = 12_000L, wokeAtMs = 13_200L))
        // A quick off/on (250 ms) is exactly how the user re-checks the lock player — it brings the card back
        // too. (This used to be misread as a camera double-press and wrongly kept the card hidden.)
        assertTrue(LockPlayerPolicy.offOnCycleEndsYield(yielded, screenOffAtMs = 12_000L, wokeAtMs = 12_250L))
        // No off since it stepped aside (e.g. a wake signal while still in another app): it stays away.
        assertFalse(LockPlayerPolicy.offOnCycleEndsYield(yielded, screenOffAtMs = 9_000L, wokeAtMs = 13_000L))
        // Not woken yet.
        assertFalse(LockPlayerPolicy.offOnCycleEndsYield(yielded, screenOffAtMs = 12_000L, wokeAtMs = 0L))
    }

    @Test
    fun laterWakeSignalsOfTheSameWakeKeepTheFirstWakeTime() {
        LockPlayerPolicy.noteScreenOff(1_000L)
        LockPlayerPolicy.noteWake(1_200L) // screen on
        LockPlayerPolicy.noteWake(1_900L) // "dreaming stopped" arriving later on the same wake
        assertEquals(1_200L, LockPlayerPolicy.wokeAfterOffAt) // the first wake time is kept
        LockPlayerPolicy.noteScreenOff(5_000L)
        assertEquals(0L, LockPlayerPolicy.wokeAfterOffAt) // a new screen-off clears it
        LockPlayerPolicy.noteWake(6_500L)
        assertEquals(6_500L, LockPlayerPolicy.wokeAfterOffAt)
    }

    @Test
    fun aStopDuringTheScreenPowerDownIsSleepNotAForegroundCover() {
        // Screen-off arrived at 10 s, onStop lands ~0.6 s into the Pixel AOD fade, nothing woke it since:
        // this is the screen sleeping, even though Display 0 still reads awake/interactive.
        assertTrue(LockPlayerPolicy.isStopWhileScreenGoingOff(screenOffAtMs = 10_000L, wokeAfterOffAtMs = 0L, nowMs = 10_600L))
        // Right at the fade edge (within the 6 s window) still counts.
        assertTrue(LockPlayerPolicy.isStopWhileScreenGoingOff(10_000L, 0L, 16_000L))
    }

    @Test
    fun aStopThatIsReallyAForegroundCoverDoesNotCountAsScreenGoingOff() {
        // The screen woke since the last screen-off (wokeAfterOffAt set), so a stop now is the user bringing
        // an app forward, not the screen sleeping -- the player must still yield.
        assertFalse(LockPlayerPolicy.isStopWhileScreenGoingOff(screenOffAtMs = 10_000L, wokeAfterOffAtMs = 10_200L, nowMs = 13_000L))
        // No screen-off ever recorded.
        assertFalse(LockPlayerPolicy.isStopWhileScreenGoingOff(screenOffAtMs = 0L, wokeAfterOffAtMs = 0L, nowMs = 13_000L))
        // Long past the fade window (minutes later): a stop now is a real cover, not the sleep still settling.
        assertFalse(LockPlayerPolicy.isStopWhileScreenGoingOff(10_000L, 0L, 70_000L))
    }

    @Test
    fun theOffThenOnReproDoesNotLatchThePlayerAway() {
        // Reproduces the phone's car-log failure: player up, screen off, onStop lands during the fade, then
        // the screen comes back on. With the going-off guard, onStop is sleep (no yield set), so the wake
        // shows the player again instead of "not shown: yielded to a foreground app".
        LockPlayerPolicy.noteScreenOff(100_000L)
        assertTrue(LockPlayerPolicy.isStopWhileScreenGoingOff(LockPlayerPolicy.screenOffAt, LockPlayerPolicy.wokeAfterOffAt, 100_650L))
        LockPlayerPolicy.noteWake(102_000L)
        // Once woken, a later stop is no longer treated as the screen powering down.
        assertFalse(LockPlayerPolicy.isStopWhileScreenGoingOff(LockPlayerPolicy.screenOffAt, LockPlayerPolicy.wokeAfterOffAt, 102_100L))
    }
}
