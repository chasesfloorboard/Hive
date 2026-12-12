package com.local.hive.mobile.playback

import android.app.Notification
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList

/**
 * Wraps a [MediaNotification.Provider] and marks every notification it builds as
 * local-only ([Notification.FLAG_LOCAL_ONLY]).
 *
 * Wear OS bridges the phone's notifications to a paired watch by default, and a
 * media (MediaStyle) notification bridged this way becomes the watch's own system
 * media control card. That card drives the same session Hive's watch app drives,
 * so the two fight over now-playing and transport — and the watch's "media
 * controls" toggle is greyed out because it's the phone's notification, not a
 * watch setting. Marking the notification local-only keeps it fully alive on the
 * phone (lock screen, car, Bluetooth, overflow) but stops it crossing to the
 * watch, leaving Hive's wear app the sole media control there.
 */
@OptIn(UnstableApi::class)
internal class LocalOnlyNotificationProvider(
    private val delegate: MediaNotification.Provider,
) : MediaNotification.Provider {

    override fun createNotification(
        mediaSession: MediaSession,
        customLayout: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
    ): MediaNotification {
        val built = delegate.createNotification(mediaSession, customLayout, actionFactory, onNotificationChangedCallback)
        built.notification.flags = built.notification.flags or Notification.FLAG_LOCAL_ONLY
        return built
    }

    override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle): Boolean =
        delegate.handleCustomCommand(session, action, extras)

    override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo =
        delegate.notificationChannelInfo
}
