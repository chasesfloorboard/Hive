package com.local.hive.mobile

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.local.hive.mobile.playback.CarLog

/**
 * A single 1x1-pixel, invisible, non-interactive `TYPE_APPLICATION_OVERLAY` window that Hive holds
 * only while the phone is locked and the lock player is wanted (music playing + card enabled).
 *
 * Why it exists — the real Android-17 "lock player stopped showing" bug, measured on the user's phone
 * (car-log + `dumpsys`/logcat): PlaybackService raises the lock card with a background `startActivity`.
 * Android 14+ (strict on 16/17) runs that through the Background-Activity-Launch (BAL) check. When Hive
 * has been fully in the background a while it has NO visible window, so the OS returns `BAL_BLOCK`
 * (result 102) and the card silently never appears — exactly the user's "doesn't come up" report. The
 * SAME launch returns `BAL_ALLOW_SAW_PERMISSION` whenever Hive has a visible window and the "draw over
 * other apps" (SYSTEM_ALERT_WINDOW) permission, which it has.
 *
 * Holding this tiny overlay gives Hive's UID a visible SAW window at the instant of every wake, so the
 * launch is always allowed — no matter how many times the screen is cycled. It is added as the phone
 * locks / the screen goes off and removed the moment it unlocks, so its "displaying over other apps"
 * shade entry only ever exists while the screen is locked and is never seen.
 *
 * Not full-screen-intent: `USE_FULL_SCREEN_INTENT` is only in "default" (ungranted) state on the user's
 * phone, so an FSI demotes to a heads-up and never launches the card — the dead end a prior build hit.
 */
object LockPlayerLaunchOverlay {
    private var view: View? = null

    /** True while the overlay is currently held. */
    val isHeld: Boolean get() = view != null

    /** Add the overlay if not already present and the draw-over-apps permission is granted. */
    fun show(context: Context) {
        if (view != null) return
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(context)) return
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val v = View(context)
        val lp = WindowManager.LayoutParams(
            1,
            1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        runCatching {
            wm.addView(v, lp)
            view = v
            CarLog.lockPlayer(context, "launch overlay held (keeps background launch allowed)")
        }.onFailure { CarLog.lockPlayer(context, "launch overlay add failed: ${it.message}") }
    }

    /** Remove the overlay if present. */
    fun hide(context: Context) {
        val v = view ?: return
        view = null
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        runCatching { wm.removeView(v) }.onFailure { CarLog.lockPlayer(context, "launch overlay remove failed: ${it.message}") }
    }

    /** Hold the overlay exactly when [wanted]; a single entry point for the service's transitions. */
    fun sync(context: Context, wanted: Boolean) {
        if (wanted) show(context) else hide(context)
    }
}
