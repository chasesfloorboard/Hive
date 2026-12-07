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
    fun openCameraBlocksReassertAndShowingSoTheSecureCameraIsNeverCovered() {
        // Double-tapping power opens the secure camera as its own show-when-locked activity; the
        // player must never re-assert over it, even inside the fresh-wake window while locked.
        assertFalse(
            LockPlayerPolicy.shouldReassertOnStop(
                isLocked = true,
                displayOn = true,
                leaving = false,
                sentAway = false,
                inCall = false,
                elapsedSinceOpenMs = 150L,
                reassertAttempts = 0,
                cameraActive = true,
            ),
        )
        // With the camera closed, the same wake window still re-asserts as before.
        assertTrue(
            LockPlayerPolicy.shouldReassertOnStop(
                isLocked = true,
                displayOn = true,
                leaving = false,
                sentAway = false,
                inCall = false,
                elapsedSinceOpenMs = 150L,
                reassertAttempts = 0,
                cameraActive = false,
            ),
        )
    }

    @Test
    fun showBlockReasonYieldsToCameraCallAndAlarmButAllowsAClearLockedScreen() {
        // All clear while locked → may show.
        assertEquals(
            null,
            LockPlayerPolicy.showBlockReason(
                enabled = true, permitted = true, inCall = false, alarmActive = false,
                cameraInUse = false, sentAway = false, isLocked = true, withinCooldown = false,
            ),
        )
        // Camera open → blocked, even with everything else clear.
        assertEquals(
            "the camera is open",
            LockPlayerPolicy.showBlockReason(
                enabled = true, permitted = true, inCall = false, alarmActive = false,
                cameraInUse = true, sentAway = false, isLocked = true, withinCooldown = false,
            ),
        )
        // A call and an alarm still take precedence (reported before the camera, matching host order).
        assertEquals(
            "a call is in progress",
            LockPlayerPolicy.showBlockReason(
                enabled = true, permitted = true, inCall = true, alarmActive = false,
                cameraInUse = true, sentAway = false, isLocked = true, withinCooldown = false,
            ),
        )
        assertEquals(
            "an alarm is active",
            LockPlayerPolicy.showBlockReason(
                enabled = true, permitted = true, inCall = false, alarmActive = true,
                cameraInUse = true, sentAway = false, isLocked = true, withinCooldown = false,
            ),
        )
        // Settings/permission gates still win over everything.
        assertEquals(
            "disabled in settings",
            LockPlayerPolicy.showBlockReason(
                enabled = false, permitted = true, inCall = false, alarmActive = false,
                cameraInUse = true, sentAway = false, isLocked = true, withinCooldown = false,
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
}
