package com.local.hive.mobile.wear.ongoing

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import com.local.hive.mobile.wear.R
import com.local.hive.mobile.wear.WearMainActivity
import com.local.hive.mobile.wearlink.WearState

/**
 * The Ongoing Activity: while Hive is playing on the phone, Hive shows on the watch face and in the
 * ongoing surface (its mark + the song), so a glance lands on Hive and a tap opens the full screen —
 * the proper Wear way to stay present without the app being open. Driven by the Data Layer listener.
 */
object HiveOngoing {
    private const val CHANNEL_ID = "hive_now_playing"
    private const val NOTIF_ID = 1001

    /** Post/update the ongoing activity for [state], or clear it when nothing is playing. */
    fun update(context: Context, state: WearState) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (!state.hasSong) {
            nm.cancel(NOTIF_ID)
            return
        }
        ensureChannel(nm)
        val tap = PendingIntent.getActivity(
            context,
            0,
            Intent(context, WearMainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val title = state.title.ifBlank { "Playing" }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_hive_mono)
            .setContentTitle(title)
            .setContentText(state.artist)
            .setOngoing(true)
            .setContentIntent(tap)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        OngoingActivity.Builder(context, NOTIF_ID, builder)
            .setStaticIcon(R.drawable.ic_hive_mono)
            .setTouchIntent(tap)
            .setStatus(Status.Builder().addTemplate(title).build())
            .build()
            .apply(context)

        if (canPost(context)) runCatching { nm.notify(NOTIF_ID, builder.build()) }
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Now playing", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Hive playback on your wrist"
                    setShowBadge(false)
                },
            )
        }
    }

    private fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
}
