package com.local.hive.mobile

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.local.hive.mobile.playback.CarLog
import com.local.hive.mobile.playback.LockPlayerPolicy
import com.local.hive.mobile.playback.WakeLoopGuard
import com.local.hive.mobile.ui.HiveThemed
import com.local.hive.mobile.ui.LockPlayer
import com.local.hive.mobile.ui.MainViewModel

/**
 * Hive's player shown over the lock screen: a screen allowed to show while the phone is locked, in its
 * own task away from Recents. It comes up when the phone wakes on a locked screen and STAYS after a
 * face/fingerprint unlock, so you can see and use it. Only Back or Home dismisses it -- returning to
 * whatever was open before the player (the previous app, or the home screen), never forcing Hive
 * forward. Left untouched, it steps aside after a while so the screen can sleep.
 */
class LockPlayerActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    private val unlocked = object : BroadcastReceiver() {
        // A face/fingerprint/PIN unlock no longer dismisses the player: it stays up so you can see and use
        // it, and only Back or Home sends it away.
        override fun onReceive(context: Context, intent: Intent) {
            lastUnlockedAt = System.currentTimeMillis()
        }
    }
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var unlockReShowRunnable: Runnable? = null
    private var reassertRunnable: Runnable? = null
    private var healthyRunnable: Runnable? = null
    private var openedAt = 0L
    // Keep the player up across a face/fingerprint unlock. The keyguard dismiss reveals home and backgrounds
    // this activity, so note the unlock and re-foreground it once the dismiss settles (a re-launch mid-dismiss
    // paints a black window). Only while the user hasn't dismissed it with Back/Home.
    private val keyguardUnlock: Any? =
        if (android.os.Build.VERSION.SDK_INT >= 34)
            KeyguardManager.KeyguardLockedStateListener { locked ->
                if (!locked) {
                    lastUnlockedAt = System.currentTimeMillis()
                    if (!leaving && !sentAway && !isFinishing) {
                        val r = Runnable {
                            unlockReShowRunnable = null
                            if (!leaving && !sentAway && !isFinishing && !LockPlayerPolicy.isAlarmActive(this@LockPlayerActivity)) runCatching {
                                startActivity(launchIntent(this@LockPlayerActivity), launchOptions().toBundle())
                                CarLog.lockPlayer(this@LockPlayerActivity, "stays up after unlock")
                            }
                        }
                        unlockReShowRunnable = r
                        mainHandler.postDelayed(r, 450)
                    }
                }
            }
        else null
    /** Set when the player goes because the user dismissed it (Back/Home): nothing brings it back then. */
    private var leaving = false
    private fun leaving(why: String) {
        leaving = true
        CarLog.lockPlayer(this, "closes: $why")
    }

    /**
     * Dismissing the player returns to whatever was open before it -- the app the user was in, or the home
     * screen -- never forcing Hive forward. moveTaskToBack sends the player's task behind the one it covered.
     */
    private fun dismissToPrevious() {
        runCatching { moveTaskToBack(true) }
    }
    /** When the player last came to the front. */
    private var resumedAt = 0L
    /** When the player was last touched (or came up): left alone, the screen should go off. */
    private var touchedAt = 0L
    private val idleWatch = object : Runnable {
        override fun run() {
            val awake = LockPlayerPolicy.isDefaultDisplayAwake(this@LockPlayerActivity)
            // The player no longer closes itself on unlock -- it stays until the user dismisses it. The one
            // automatic exit is this: left untouched well past the lock screen's own timeout, step aside so
            // the screen can sleep (the phone may not sleep a foreign window the way it sleeps its lock
            // screen).
            if (awake && !leaving && System.currentTimeMillis() - touchedAt > SLEEP_AFTER_MS + IDLE_GRACE_MS) {
                CarLog.lockPlayer(this@LockPlayerActivity, "left idle, stepping aside so the screen can sleep")
                dismissToPrevious()
                if (activeInstance === this@LockPlayerActivity) activeInstance = null
                finishAndRemoveTask()
                return
            }
            mainHandler.postDelayed(this, 1_000)
        }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        touchedAt = System.currentTimeMillis()
        return super.dispatchTouchEvent(ev)
    }

    /** A call rings or is on: the player steps aside for the phone's call screen and comes back after. */
    private var steppedAside = false
    private val callWatch: Any? = if (android.os.Build.VERSION.SDK_INT >= 31) android.media.AudioManager.OnModeChangedListener { callChanged() } else null
    /** An alarm or timer starts ringing while the lock player is open: step aside immediately. */
    private val alarmWatch = object : android.media.AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<android.media.AudioPlaybackConfiguration>) {
            val ringing = configs.any { it.audioAttributes.usage == android.media.AudioAttributes.USAGE_ALARM }
            LockPlayerPolicy.alarmAudioActive = ringing
            if (ringing) stepAsideForAlarm()
        }
    }

    private fun callChanged() {
        if (incomingCallRinging(this)) {
            if (!steppedAside) { steppedAside = true; CarLog.lockPlayer(this, "steps aside for a ringing call"); moveTaskToBack(true) }
        } else if (steppedAside) {
            steppedAside = false
            val locked = (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
            if ((locked || CarLog.inCar(this)) && !leaving && !isFinishing) { CarLog.lockPlayer(this, "call over, comes back"); showIfWanted(this) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setShowWhenLocked(true)
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        @Suppress("DEPRECATION")
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        super.onCreate(savedInstanceState)
        LockPlayerFsi.cancel(this) // the full-screen intent has launched us; clear its notification
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        window.attributes.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        // The screen goes off as soon as it would on the lock screen itself, not after the phone's
        // longer screen timeout. (The window field the lock screen uses for this isn't in the SDK.)
        runCatching {
            val attrs = window.attributes
            android.view.WindowManager.LayoutParams::class.java.getField("userActivityTimeout").setLong(attrs, SLEEP_AFTER_MS)
            window.attributes = attrs
        }.onFailure { CarLog.lockPlayer(this, "screen timeout not set: $it") }
        (application as HiveApp).player.connect()
        ContextCompat.registerReceiver(this, unlocked, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_EXPORTED)
        if (android.os.Build.VERSION.SDK_INT >= 34 && keyguardUnlock != null) runCatching {
            (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).addKeyguardLockedStateListener(
                ContextCompat.getMainExecutor(this), keyguardUnlock as KeyguardManager.KeyguardLockedStateListener,
            )
        }
        openedAt = System.currentTimeMillis()
        activeInstance = this
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) { override fun handleOnBackPressed() = dismissToBack() })
        setContent { HiveThemed(vm) { LockPlayer(vm, onUnlock = ::unlock) } }
        val am = getSystemService(android.media.AudioManager::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 31) am
            .addOnModeChangedListener(ContextCompat.getMainExecutor(this), callWatch as android.media.AudioManager.OnModeChangedListener)
        runCatching { am.registerAudioPlaybackCallback(alarmWatch, mainHandler) }
        CarLog.lockPlayer(this, "opens")
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        setShowWhenLocked(true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setShowWhenLocked(true)
        openedAt = System.currentTimeMillis()
        leaving = false
    }

    /**
     * User navigation away from the lock player (Home, Recents / Overview square button, or app switch):
     * The player immediately dismisses and removes its task from Recents.
     * It stays dismissed until the phone next sleeps and wakes.
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!resumed) {
            CarLog.lockPlayer(this, "ignore spurious onUserLeaveHint: not resumed")
            return
        }
        val now = System.currentTimeMillis()
        if (now - resumedAt < HOME_AFTER_MS) {
            CarLog.lockPlayer(this, "ignore spurious onUserLeaveHint: resumed only ${now - resumedAt}ms ago")
            return
        }
        unlockReShowRunnable?.let { mainHandler.removeCallbacks(it) }
        unlockReShowRunnable = null
        mainHandler.removeCallbacksAndMessages(null)
        sentAway = true
        leaving("user left (home/recents pressed)")
        dismissToPrevious()
        if (activeInstance === this) activeInstance = null
        finishAndRemoveTask()
    }

    override fun onResume() {
        super.onResume()
        setShowWhenLocked(true)
        // Clear the full-screen-intent notification here, not only in onCreate: this is a singleInstance
        // activity, so a re-launch by a later wake's intent runs onNewIntent (NOT onCreate) and would otherwise
        // leave its "Hive / Now playing" notification sitting in the shade. onResume runs on every show path.
        LockPlayerFsi.cancel(this)
        resumed = true
        resumedAt = System.currentTimeMillis()
        touchedAt = resumedAt
        sentAway = false
        reassertRunnable?.let { mainHandler.removeCallbacks(it) }
        reassertRunnable = null
        mainHandler.removeCallbacks(idleWatch)
        mainHandler.postDelayed(idleWatch, 1_000)
        // The card is up: if it STAYS up (still resumed well past the re-assert window), this was a real
        // show the user is looking at, not a loop cover -- clear the wake-loop guard's strikes. A loop
        // cover flips `resumed` false within ~40 ms, so it never reaches here.
        healthyRunnable?.let { mainHandler.removeCallbacks(it) }
        val healthy = Runnable {
            healthyRunnable = null
            if (resumed && !leaving && !sentAway && !isFinishing) wakeLoopGuard.recordHealthyShow(System.currentTimeMillis())
        }
        healthyRunnable = healthy
        mainHandler.postDelayed(healthy, HEALTHY_RESUMED_MS)
        // Never over a ringing call or an active/firing alarm: those screens come first.
        if (incomingCallRinging(this)) { steppedAside = true; moveTaskToBack(true); return }
        if (LockPlayerPolicy.isAlarmActive(this)) { stepAsideForAlarm(); return }
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        healthyRunnable?.let { mainHandler.removeCallbacks(it) }
        healthyRunnable = null
    }

    /** Immediately step aside and finish so a ringing alarm is guaranteed to stay in front. */
    private fun stepAsideForAlarm() {
        unlockReShowRunnable?.let { mainHandler.removeCallbacks(it) }
        unlockReShowRunnable = null
        reassertRunnable?.let { mainHandler.removeCallbacks(it) }
        reassertRunnable = null
        mainHandler.removeCallbacks(idleWatch)
        if (leaving || isFinishing) return
        sentAway = true
        leaving("alarm ringing")
        dismissToPrevious()
        if (activeInstance === this) activeInstance = null
        finishAndRemoveTask()
    }

    /**
     * When the activity stops:
     * - If Display 0 (the phone's built-in screen) is off/dozing, finish cleanly so it sleeps peacefully.
     * - If the phone is unlocked, clean up completely.
     * - If stopped within 2s of opening while STILL locked and Display 0 is ON (SystemUI's notification /
     *   AOD-exit wake transition covering the player), schedule AT MOST ONE bounded re-assert without
     *   FLAG_TURN_SCREEN_ON so a wake loop is impossible. Never re-asserts over a call or an alarm.
     */
    override fun onStop() {
        super.onStop()
        mainHandler.removeCallbacks(idleWatch)
        if (leaving || isFinishing || isChangingConfigurations) return
        val awake = LockPlayerPolicy.isDefaultDisplayAwake(this)
        val km = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        val isLocked = km.isKeyguardLocked || km.inKeyguardRestrictedInputMode() || km.isDeviceLocked
        val alarmActive = LockPlayerPolicy.isAlarmActive(this)
        val interactive = (getSystemService(POWER_SERVICE) as android.os.PowerManager).isInteractive
        CarLog.lockPlayer(this, "stopped; isLocked=$isLocked, awake=$awake, interactive=$interactive, dreaming=${LockPlayerPolicy.isDreaming}, alarm=$alarmActive")
        if (alarmActive) {
            stepAsideForAlarm()
            return
        }
        // The power button turned the screen off (a Pixel's screen still reads "on" and interactive for
        // ~4 s while it fades): that's sleep, never "another app covered the player". isSleepStop catches it
        // once the display/interactive flags flip; isStopWhileScreenGoingOff catches the common case where
        // onStop lands during the fade, while a screen-off we just received hasn't woken since -- without it
        // a plain screen off/on quicker than the fade latches the player away until the next full sleep.
        val goingOff = LockPlayerPolicy.isStopWhileScreenGoingOff(
            LockPlayerPolicy.screenOffAt, LockPlayerPolicy.wokeAfterOffAt, System.currentTimeMillis(),
        )
        if (LockPlayerPolicy.isSleepStop(displayAwake = awake, interactive = interactive) || goingOff) {
            reassertRunnable?.let { mainHandler.removeCallbacks(it) }
            reassertRunnable = null
            if (goingOff) CarLog.lockPlayer(this, "stop during screen power-down; sleeping, not yielding")
            // Screen went to sleep: finish cleanly so next wake starts completely fresh
            if (activeInstance === this) activeInstance = null
            finishAndRemoveTask()
            return
        }
        if (!isLocked) {
            reassertRunnable?.let { mainHandler.removeCallbacks(it) }
            reassertRunnable = null
            // Phone is unlocked and the user navigated away (Recents, Home, app switch):
            // Dismiss and remove task completely so it never lingers or shows in Recents.
            if (unlockReShowRunnable == null) {
                sentAway = true
                leaving("stopped while unlocked (navigated away)")
                if (activeInstance === this) activeInstance = null
                finishAndRemoveTask()
            }
            return
        }
        val elapsed = System.currentTimeMillis() - openedAt
        if (LockPlayerPolicy.isForegroundAppCover(isLocked = true, displayAwake = true, leaving = leaving, elapsedSinceOpenMs = elapsed)) {
            // The user brought another app to the front over the player (camera via double-press power, a
            // tapped notification). Treat it exactly like Back/Home: step aside to whatever is behind and
            // stay away until the screen truly sleeps and wakes. Never re-assert over it.
            reassertRunnable?.let { mainHandler.removeCallbacks(it) }
            reassertRunnable = null
            unlockReShowRunnable?.let { mainHandler.removeCallbacks(it) }
            unlockReShowRunnable = null
            sentAway = true
            yieldedToForegroundApp = true
            yieldedAt = System.currentTimeMillis()
            leaving("yielded to a foreground app (${elapsed}ms after open)")
            dismissToPrevious()
            if (activeInstance === this) activeInstance = null
            finishAndRemoveTask()
            return
        }
        if (LockPlayerPolicy.shouldReassertOnStop(
                isLocked = true,
                displayOn = true,
                leaving = leaving,
                sentAway = sentAway,
                inCall = incomingCallRinging(this),
                elapsedSinceOpenMs = elapsed,
                reassertAttempts = reassertAttempts,
                alarmActive = false,
            )
        ) {
            reassertAttempts++
            // The card opened then was covered almost immediately while locked: the wake-loop signature.
            // A normal wake does this once and then the card stays (cleared by the healthy-show check in
            // onResume); a loop does it over and over, which trips the guard above.
            wakeLoopGuard.recordImmediateCover(System.currentTimeMillis())
            CarLog.lockPlayer(this, "covered ${elapsed}ms after open while locked; scheduling 1 re-assert")
            val r = Runnable {
                reassertRunnable = null
                val stillOn = LockPlayerPolicy.isDefaultDisplayAwake(this@LockPlayerActivity)
                val kmNow = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
                val stillLocked = kmNow.isKeyguardLocked || kmNow.inKeyguardRestrictedInputMode() || kmNow.isDeviceLocked
                val alarmNow = LockPlayerPolicy.isAlarmActive(this@LockPlayerActivity)
                if (alarmNow) {
                    stepAsideForAlarm()
                } else if (stillOn && stillLocked && !resumed && !leaving && !sentAway && !isFinishing && !incomingCallRinging(this@LockPlayerActivity)) {
                    showIfWanted(this@LockPlayerActivity, hiveWasForeground, freshWake = false, bypassCooldown = true)
                }
            }
            reassertRunnable = r
            mainHandler.postDelayed(r, LockPlayerPolicy.REASSERT_DELAY_MS)
        }
    }

    /**
     * Back: dismiss the player to whatever was behind it -- the app that was open before it (if the phone
     * is unlocked), or the lock screen (if still locked). It stays away until the phone next sleeps and
     * wakes ([screenChanged] clears sentAway and the screen-on signal re-shows it), so re-locking brings it
     * back. Same effect as Home.
     */
    private fun dismissToBack() {
        unlockReShowRunnable?.let { mainHandler.removeCallbacks(it) }
        unlockReShowRunnable = null
        mainHandler.removeCallbacksAndMessages(null)
        sentAway = true
        leaving("back: to previous app / lock screen")
        dismissToPrevious()
        if (activeInstance === this) activeInstance = null
        finishAndRemoveTask()
    }

    private fun unlock() {
        unlockReShowRunnable?.let { mainHandler.removeCallbacks(it) }
        unlockReShowRunnable = null
        mainHandler.removeCallbacksAndMessages(null)
        sentAway = true
        if (activeInstance === this) activeInstance = null
        // Already unlocked (face unlock): dismiss straight to whatever was open before, no keyguard request.
        if (!(getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked) {
            dismissToPrevious(); leaving("unlock: to previous"); finishAndRemoveTask()
            return
        }
        (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { dismissToPrevious(); leaving("swiped up: to previous"); finishAndRemoveTask() }
        })
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        unlockReShowRunnable?.let { mainHandler.removeCallbacks(it) }
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(unlocked) }
        if (android.os.Build.VERSION.SDK_INT >= 34 && keyguardUnlock != null) runCatching {
            (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).removeKeyguardLockedStateListener(keyguardUnlock as KeyguardManager.KeyguardLockedStateListener)
        }
        val am = getSystemService(android.media.AudioManager::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 31) runCatching {
            am.removeOnModeChangedListener(callWatch as android.media.AudioManager.OnModeChangedListener)
        }
        runCatching { am.unregisterAudioPlaybackCallback(alarmWatch) }
        super.onDestroy()
    }

    companion object {
        @Volatile private var activeInstance: LockPlayerActivity? = null
        /** When the keyguard last unlocked (face/fingerprint). Kept in companion so it survives activity recreation. */
        @Volatile var lastUnlockedAt = 0L
        /** Home or Back pressed on the player: it stays away until the phone next goes to sleep (see [screenChanged]). */
        @Volatile private var sentAway = false
        /** The player is on screen right now (between onResume and onPause). When it is NOT, a re-show must
         *  start a FRESH activity, because Android 16+ refuses to bring a backgrounded one to the front
         *  (background-activity-launch) -- the "shows once then never again" bug. See [showIfWanted]. */
        @Volatile private var resumed = false
        /** Bounded wake-transition re-assertions used on the current wake (reset only when Display 0 sleeps). */
        @Volatile private var reassertAttempts = 0
        /** When the full-screen intent was last posted, to collapse the burst of triggers that fire on one wake
         *  (onResume + callChanged + the wake broadcast) into a single post instead of re-alerting several times. */
        @Volatile private var lastFsiFireAt = 0L
        /** A re-fire within this window of the last is a duplicate of the same wake; the reassert loop (~2s) is longer. */
        private const val FSI_REFIRE_DEBOUNCE_MS = 1_000L
        /**
         * Breaks the AOD/doze wake loop: when the card keeps opening and being covered again without ever
         * staying up (docked/charging with music playing), stop auto-launching for a cooldown so playback
         * and the dozing screen are left alone. Kept in the companion so it spans activity instances (each
         * loop cycle is a new instance). See [WakeLoopGuard].
         */
        private val wakeLoopGuard = WakeLoopGuard()
        /** The card must stay resumed this long to count as a real show (a loop cover is gone within ~40 ms). */
        private const val HEALTHY_RESUMED_MS = 3_000L
        /**
         * The user brought another app to the front over the lock player (the camera via double-press
         * power, a tapped notification, any launched app): the player yielded to it just like Back/Home
         * and must STAY away until the phone's screen genuinely powers off and on again — never fought
         * back, and not revived by the AOD "dreaming" flap a secure camera triggers while Display 0 stays
         * on. Cleared only by a real Display-0 power-off ([screenChanged] with realDisplayOff) or an unlock.
         */
        @Volatile private var yieldedToForegroundApp = false
        /** When [yieldedToForegroundApp] was set. */
        @Volatile private var yieldedAt = 0L

        /** The screen went off or came on: a player sent away with Home/Back may show again. */
        // A real display-off clears sentAway, cooldown, and the 1-shot re-assert budget so the next wake is fresh.
        // Only a GENUINE Display-0 power-off ([realDisplayOff]) also clears the "yielded to a foreground app"
        // latch — the spurious ACTION_SCREEN_OFF / "dreaming" flaps a secure camera triggers over the lock
        // screen keep Display 0 on and must NOT revive the player the user set aside to use that app.
        fun screenChanged(realDisplayOff: Boolean = false) {
            sentAway = false
            if (realDisplayOff) yieldedToForegroundApp = false
            lastShowAttemptAt = 0L
            reassertAttempts = 0
            lastFsiFireAt = 0L // every genuine off/on wake re-fires at once; the debounce only collapses one wake's burst
            screenChangedAt = System.currentTimeMillis()
            activeInstance?.let { inst ->
                inst.reassertRunnable?.let { inst.mainHandler.removeCallbacks(it) }
                inst.reassertRunnable = null
                inst.unlockReShowRunnable?.let { inst.mainHandler.removeCallbacks(it) }
                inst.unlockReShowRunnable = null
                if (!resumed && !inst.isFinishing) {
                    inst.finishAndRemoveTask()
                }
            }
            activeInstance = null
        }

        /** An alarm started ringing or firing: immediately step the lock-screen player aside. */
        fun dismissForAlarm() {
            sentAway = true
            activeInstance?.let { inst ->
                inst.mainHandler.post { inst.stepAsideForAlarm() }
            }
        }
        /** When the screen last went off or came on. */
        @Volatile private var screenChangedAt = 0L
        /** Android Auto takes the screen over as the phone wakes; later than this, what pushed the player away was the user. */
        private const val CAR_TAKEOVER_MS = 5_000L
        private const val PREF = "lock-player"
        /** When showIfWanted last actually tried to raise the player. */
        @Volatile private var lastShowAttemptAt = 0L
        /** Ignore a fresh show this soon after the last: prevents intent looping on rapid wake events. */
        private const val SHOW_COOLDOWN_MS = 1_000L
        private const val HOME_AFTER_MS = 250L
        /** The lock screen's own screen timeout. */
        private const val SLEEP_AFTER_MS = 10_000L
        /** How long past [SLEEP_AFTER_MS] the screen may stay on before the player steps aside for the lock screen. */
        private const val IDLE_GRACE_MS = 5_000L

        /**
         * Whether Hive's own UI was the app in use when the player last came up. Only then does unlocking
         * bring Hive forward; otherwise unlocking returns to whatever app the user was really in.
         */
        @Volatile private var hiveWasForeground = false

        /** Whether Hive shows itself over the lock screen while music plays. */
        fun enabled(context: Context) = context.getSharedPreferences("ui", Context.MODE_PRIVATE).getBoolean(PREF, false)
        fun setEnabled(context: Context, on: Boolean) = context.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putBoolean(PREF, on).apply()

        /** Android lets an app open a screen from the background only with "Display over other apps". */
        fun permitted(context: Context) = Settings.canDrawOverlays(context)

        /**
         * A call actively RINGING (incoming). The card stands down only for this — never covering the
         * system's Answer button. During an answered call it DOES show (the user asked for it always, and
         * dismisses it themselves). WhatsApp/phone ringing both set MODE_RINGTONE.
         */
        fun incomingCallRinging(context: Context) = com.local.hive.mobile.playback.LockPlayerPolicy.isIncomingCallRinging(
            (context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).mode,
        )

        /**
         * Called as the screen comes on locked.
         */
        private fun launchIntent(context: Context): Intent =
            Intent(context, LockPlayerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                .apply { if (!resumed || activeInstance == null || activeInstance?.isFinishing == true) addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK) }

        private fun launchOptions(): android.app.ActivityOptions =
            android.app.ActivityOptions.makeBasic().apply {
                // Always target the phone's physical screen (Display 0), never an Android Auto virtual display.
                setLaunchDisplayId(android.view.Display.DEFAULT_DISPLAY)
                if (android.os.Build.VERSION.SDK_INT >= 34) {
                    setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                }
            }

        fun showIfWanted(
            context: Context,
            hiveForeground: Boolean = hiveWasForeground,
            freshWake: Boolean = false,
            bypassCooldown: Boolean = false,
        ) {
            if (!LockPlayerPolicy.isDefaultDisplayAwake(context)) {
                CarLog.lockPlayer(context, "not shown: display 0 is off/dreaming (dreaming=${LockPlayerPolicy.isDreaming})")
                return
            }
            if (freshWake) {
                sentAway = false
                val now = System.currentTimeMillis()
                LockPlayerPolicy.noteWake(now)
                val off = LockPlayerPolicy.screenOffAt
                val woke = LockPlayerPolicy.wokeAfterOffAt
                // The user turned the screen off and on since the player stepped aside for another app: show it
                // again. A quick off/on counts — that IS how the user re-checks the lock player (it used to be
                // misread as a camera double-press and wrongly kept the card hidden). A genuine camera launch
                // still covers the card on its own via isForegroundAppCover, so the card never fights it.
                if (yieldedToForegroundApp && LockPlayerPolicy.offOnCycleEndsYield(yieldedAt, off, woke)) {
                    yieldedToForegroundApp = false
                    CarLog.lockPlayer(context, "screen turned off and on since it stepped aside; showing again")
                }
            }
            if (resumed) {
                CarLog.lockPlayer(context, "already on screen")
                return
            }
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            val isLocked = km?.isKeyguardLocked == true || km?.inKeyguardRestrictedInputMode() == true || km?.isDeviceLocked == true
            val minGap = when {
                bypassCooldown -> 0L
                freshWake -> LockPlayerPolicy.DUPLICATE_WAKE_DEBOUNCE_MS
                else -> SHOW_COOLDOWN_MS
            }
            val blocked = when {
                !enabled(context) -> "disabled in settings"
                !permitted(context) -> "no draw-over-other-apps permission"
                incomingCallRinging(context) -> "a call is ringing"
                LockPlayerPolicy.isAlarmActive(context) -> "an alarm is active"
                yieldedToForegroundApp -> "yielded to a foreground app (until the screen truly sleeps)"
                sentAway -> "the user sent it away"
                !isLocked -> "phone is unlocked"
                wakeLoopGuard.suppressed(System.currentTimeMillis()) -> "wake-loop guard: AOD/doze launch storm — leaving playback and the screen alone"
                minGap > 0L && System.currentTimeMillis() - lastShowAttemptAt < minGap -> "shown a moment ago"
                else -> null
            }
            if (blocked != null) { CarLog.lockPlayer(context, "not shown: $blocked"); return }
            lastShowAttemptAt = System.currentTimeMillis()
            hiveWasForeground = hiveForeground
            val open = launchIntent(context)
            if (LockPlayerFsi.canUse(context)) {
                // Full-screen intent — NOT subject to the background-activity-launch check, so the card
                // launches reliably on every locked wake (no BAL_BLOCK, no overlay compositing race).
                // One wake triggers showIfWanted several times before the card resumes; collapse that burst
                // into a single post so the notification isn't re-alerted (the ~2s reassert loop still re-fires).
                val now = System.currentTimeMillis()
                if (now - lastFsiFireAt < FSI_REFIRE_DEBOUNCE_MS) {
                    CarLog.lockPlayer(context, "full-screen intent already posted this wake; not re-firing")
                } else {
                    lastFsiFireAt = now
                    LockPlayerFsi.fire(context, open)
                    CarLog.lockPlayer(context, "startActivity sent (full-screen intent)")
                }
            } else {
                // Until USE_FULL_SCREEN_INTENT is granted, fall back to the direct start (racy on Android 14+).
                val direct = runCatching { context.startActivity(open, launchOptions().toBundle()) }
                CarLog.lockPlayer(context, "startActivity ${if (direct.isSuccess) "sent (direct, no FSI permission)" else "refused: ${direct.exceptionOrNull()?.message}"}")
            }
        }

    }
}
