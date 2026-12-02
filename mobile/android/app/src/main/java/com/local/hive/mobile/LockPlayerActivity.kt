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
        if (inCall(this)) {
            if (!steppedAside) { steppedAside = true; CarLog.lockPlayer(this, "steps aside for a call"); moveTaskToBack(true) }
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
        resumed = true
        cancelWarmFallback()  // we're on screen — the warm restore landed; no cold-start fallback needed
        resumedAt = System.currentTimeMillis()
        touchedAt = resumedAt
        sentAway = false
        reassertRunnable?.let { mainHandler.removeCallbacks(it) }
        reassertRunnable = null
        mainHandler.removeCallbacks(idleWatch)
        mainHandler.postDelayed(idleWatch, 1_000)
        // Never over a call or an active/firing alarm: those screens come first.
        if (inCall(this)) { steppedAside = true; moveTaskToBack(true); return }
        if (LockPlayerPolicy.isAlarmActive(this)) { stepAsideForAlarm(); return }
    }

    override fun onPause() {
        super.onPause()
        resumed = false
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
        CarLog.lockPlayer(this, "stopped; isLocked=$isLocked, awake=$awake, dreaming=${LockPlayerPolicy.isDreaming}, alarm=$alarmActive")
        if (alarmActive) {
            stepAsideForAlarm()
            return
        }
        if (!awake) {
            reassertRunnable?.let { mainHandler.removeCallbacks(it) }
            reassertRunnable = null
            if (isLocked) {
                // Warm-keep: the screen slept while locked with the player up. Finishing here forces a
                // cold start on the next wake — the system draws the keyguard instantly and wins the
                // race, so you see the lock screen for the ~second it takes a fresh activity to create,
                // compose and draw. Instead, stay alive but stopped (no CPU, no wake lock, recomposition
                // paused) so the OS can restore this already-composed window the instant the screen
                // wakes. showIfWanted() arms a cold-start fallback in case Android 16 refuses the
                // background bring-forward, so the worst case is exactly the old always-cold behaviour.
                reassertAttempts = 0
                CarLog.lockPlayer(this, "screen slept while locked; kept warm for an instant next wake")
                return
            }
            // Unlocked when the screen went off: finish cleanly so next wake starts completely fresh.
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
        if (LockPlayerPolicy.shouldReassertOnStop(
                isLocked = true,
                displayOn = true,
                leaving = leaving,
                sentAway = sentAway,
                inCall = inCall(this),
                elapsedSinceOpenMs = elapsed,
                reassertAttempts = reassertAttempts,
                alarmActive = false,
            )
        ) {
            reassertAttempts++
            CarLog.lockPlayer(this, "covered ${elapsed}ms after open while locked; scheduling 1 re-assert")
            val r = Runnable {
                reassertRunnable = null
                val stillOn = LockPlayerPolicy.isDefaultDisplayAwake(this@LockPlayerActivity)
                val kmNow = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
                val stillLocked = kmNow.isKeyguardLocked || kmNow.inKeyguardRestrictedInputMode() || kmNow.isDeviceLocked
                val alarmNow = LockPlayerPolicy.isAlarmActive(this@LockPlayerActivity)
                if (alarmNow) {
                    stepAsideForAlarm()
                } else if (stillOn && stillLocked && !resumed && !leaving && !sentAway && !isFinishing && !inCall(this@LockPlayerActivity)) {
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

        /** The screen went off or came on: a player sent away with Home/Back may show again. */
        // A real display-off clears sentAway, cooldown, and the 1-shot re-assert budget so the next wake is fresh.
        fun screenChanged() {
            sentAway = false
            lastShowAttemptAt = 0L
            reassertAttempts = 0
            screenChangedAt = System.currentTimeMillis()
            activeInstance?.let { inst ->
                inst.reassertRunnable?.let { inst.mainHandler.removeCallbacks(it) }
                inst.reassertRunnable = null
                inst.unlockReShowRunnable?.let { inst.mainHandler.removeCallbacks(it) }
                inst.unlockReShowRunnable = null
                // Warm-keep: a parked (stopped-while-locked) instance is left ALIVE so the next wake can
                // restore its window instantly (see onStop). Only drop one that is already finishing;
                // onStop decides park-vs-finish for the rest.
                if (inst.isFinishing) activeInstance = null
            }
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

        /** A call ringing or on (phone, or a call app like WhatsApp): the phone's sound is set for calls then. */
        fun inCall(context: Context) = (context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).mode != android.media.AudioManager.MODE_NORMAL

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
                inCall(context) -> "a call is in progress"
                LockPlayerPolicy.isAlarmActive(context) -> "an alarm is active"
                sentAway -> "the user sent it away"
                !isLocked -> "phone is unlocked"
                minGap > 0L && System.currentTimeMillis() - lastShowAttemptAt < minGap -> "shown a moment ago"
                else -> null
            }
            if (blocked != null) { CarLog.lockPlayer(context, "not shown: $blocked"); return }
            lastShowAttemptAt = System.currentTimeMillis()
            hiveWasForeground = hiveForeground
            // Warm-keep: a parked instance is alive from before the screen slept. Nudge it forward
            // (the OS restores its already-drawn window instantly when it allows the bring-forward) and
            // arm a fallback that cold-starts a fresh one if Android 16 refuses — so the worst case
            // matches the old always-cold behaviour instead of "shows once then never again".
            val parked = activeInstance
            if (parked != null && !parked.isFinishing && !resumed) {
                runCatching { context.startActivity(warmRestoreIntent(context), launchOptions().toBundle()) }
                scheduleWarmFallback(context)
                CarLog.lockPlayer(context, "nudged parked instance forward; cold-start fallback armed")
                return
            }
            val open = launchIntent(context)
            val direct = runCatching { context.startActivity(open, launchOptions().toBundle()) }
            CarLog.lockPlayer(context, "startActivity ${if (direct.isSuccess) "sent" else "refused: ${direct.exceptionOrNull()?.message}"}")
        }

        /** Grace for the OS to restore a parked window on wake before we fall back to a cold start. */
        private const val WARM_RESTORE_GRACE_MS = 220L
        private val warmHandler = android.os.Handler(android.os.Looper.getMainLooper())
        @Volatile private var warmFallbackRunnable: Runnable? = null

        /** Bring an existing parked instance to the front WITHOUT clearing its task (keeps it warm). */
        private fun warmRestoreIntent(context: Context): Intent =
            Intent(context, LockPlayerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)

        private fun cancelWarmFallback() {
            warmFallbackRunnable?.let { warmHandler.removeCallbacks(it) }
            warmFallbackRunnable = null
        }

        /**
         * After nudging a parked instance forward, give the OS a brief grace to restore its window
         * (instant, no cold start). If it hasn't resumed by then — Android 16 refused the background
         * bring-forward — finish the parked instance and cold-start a fresh one, exactly as before.
         */
        private fun scheduleWarmFallback(context: Context) {
            cancelWarmFallback()
            val app = context.applicationContext
            val r = Runnable {
                warmFallbackRunnable = null
                if (resumed) return@Runnable  // the OS restored the parked window — instant, nothing to do
                val km = app.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                val locked = km?.isKeyguardLocked == true || km?.inKeyguardRestrictedInputMode() == true || km?.isDeviceLocked == true
                if (sentAway || !locked || !LockPlayerPolicy.isDefaultDisplayAwake(app) || inCall(app) || LockPlayerPolicy.isAlarmActive(app)) return@Runnable
                CarLog.lockPlayer(app, "warm restore didn't land; cold-starting fresh")
                activeInstance?.let { if (!it.isFinishing) it.finishAndRemoveTask() }
                activeInstance = null
                // activeInstance now null + not resumed -> launchIntent adds CLEAR_TASK -> fresh cold start.
                runCatching { app.startActivity(launchIntent(app), launchOptions().toBundle()) }
            }
            warmFallbackRunnable = r
            warmHandler.postDelayed(r, WARM_RESTORE_GRACE_MS)
        }

    }
}
