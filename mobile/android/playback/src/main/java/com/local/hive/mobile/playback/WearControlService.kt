package com.local.hive.mobile.playback

import android.content.ComponentName
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.local.hive.mobile.wearlink.WearLink

/**
 * Receives the watch's transport taps (toggle / next / previous) and applies them to Hive's player, and
 * answers a "refresh" by re-publishing the current state. Delivered by Google Play services on a binder
 * thread, so the [MediaController] is built and driven on the main thread (media3 controllers are single-
 * threaded). The controller is released right after the one command — this service is only a doorway.
 */
class WearControlService : WearableListenerService() {
    private val main = Handler(Looper.getMainLooper())

    /** The watch said which version of Hive it runs: send it a newer one if there is one (see WatchAppUpdater). */
    override fun onDataChanged(events: com.google.android.gms.wearable.DataEventBuffer) {
        val reports = events.filter { it.type == com.google.android.gms.wearable.DataEvent.TYPE_CHANGED && it.dataItem.uri.path == com.local.hive.mobile.wearlink.WearUpdateLink.VERSION_PATH }
            .mapNotNull { e ->
                val code = runCatching { com.google.android.gms.wearable.DataMapItem.fromDataItem(e.dataItem).dataMap.getLong(com.local.hive.mobile.wearlink.WearUpdateLink.VERSION_KEY) }.getOrNull()
                val node = e.dataItem.uri.host
                if (code != null && node != null) node to code else null
            }
        events.release()
        if (reports.isEmpty()) return
        // A download and transfer: on its own thread, not the service's.
        Thread({ reports.forEach { (node, code) -> runCatching { WatchAppUpdater(applicationContext).onWatchVersion(node, code) } } }, "hive-watch-update").start()
    }

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WearLink.CMD_PATH) return
        val command = String(event.data, Charsets.UTF_8)
        main.post { runCommand(command) }
    }

    private fun runCommand(command: String) {
        // Hive is playing (its service runs in this process): act on its player directly, at once.
        WearCommands.player?.let { live ->
            if (command == WearLink.CMD_REFRESH) (WearCommands.publisher ?: WearPublisher(this)).publishFrom(live, force = true)
            else WearCommands.apply(live, command)
            return
        }
        // Not running: start it through a controller, as before.
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({
            val controller = runCatching { future.get() }.getOrNull() ?: return@addListener
            runCatching {
                if (command == WearLink.CMD_REFRESH) WearPublisher(this).publishFrom(controller)
                else WearCommands.apply(controller, command)
            }
            controller.release()
        }, ContextCompat.getMainExecutor(this))
    }
}
