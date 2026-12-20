package com.local.hive.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.local.hive.mobile.playback.CarLog

/**
 * Launches the lock-screen player via a FULL-SCREEN-INTENT notification — the same mechanism alarms and
 * incoming calls use to appear over the keyguard.
 *
 * Why, over a background startActivity: on Android 14+ a background startActivity runs through the
 * Background-Activity-Launch (BAL) check and is dropped (BAL_BLOCK) whenever Hive has no genuinely-visible
 * window at that instant — which, measured on the user's Android-17 phone, happens intermittently on wake
 * (the invisible SAW overlay isn't composited yet). A full-screen intent is NOT subject to BAL, so once
 * the phone is locked the card launches reliably on EVERY wake, no race.
 *
 * Requires USE_FULL_SCREEN_INTENT to be GRANTED ([canUse]); Android 14+ auto-revokes it for non-call/alarm
 * apps, so Hive requests it when the lock player is enabled. Until it's granted the caller falls back to a
 * direct startActivity (the old, racy path) so the card still shows when it can.
 */
object LockPlayerFsi {
    const val CHANNEL_ID = "lock-player-fsi"
    private const val NOTIFICATION_ID = 0x10C4

    /** A demoted (couldn't-go-full-screen) notification self-clears after this, so it never lingers in the shade. */
    private const val DEMOTED_TIMEOUT_MS = 6_000L

    /** Whether a full-screen intent will actually launch full-screen (permission granted). Pre-34 it always can. */
    fun canUse(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching { nm.canUseFullScreenIntent() }.getOrDefault(false)
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Lock screen player", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Raises Hive's player over the lock screen while music plays"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
    }

    /**
     * Post the full-screen-intent notification that launches [activityIntent] (LockPlayerActivity). The
     * system fires the intent immediately while locked; [LockPlayerActivity.onCreate] then [cancel]s the
     * notification so it never lingers in the shade.
     */
    fun fire(context: Context, activityIntent: Intent) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(nm)
        val pi = PendingIntent.getActivity(
            context,
            0,
            activityIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Hive")
            .setContentText("Now playing")
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setFullScreenIntent(pi, true)
            // When the intent launches the card, LockPlayerActivity.onCreate cancels this at once. But when it
            // CAN'T go full-screen (locked yet something else — e.g. an in-call screen — owns the display) the
            // system demotes it to an ordinary notification and onCreate never runs, so it would otherwise sit
            // in the shade as a stray "Hive / Now playing". A short timeout makes any such leftover self-clear.
            .setTimeoutAfter(DEMOTED_TIMEOUT_MS)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, n) }
            .onFailure { CarLog.lockPlayer(context, "fsi notify failed: ${it.message}") }
    }

    /** Remove the full-screen-intent notification (called once the card is up). */
    fun cancel(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
    }
}
