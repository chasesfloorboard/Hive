package com.local.hive.mobile.playback

import android.content.ComponentName
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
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

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WearLink.CMD_PATH) return
        val command = String(event.data, Charsets.UTF_8)
        main.post { runCommand(command) }
    }

    private fun runCommand(command: String) {
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({
            val controller = runCatching { future.get() }.getOrNull() ?: return@addListener
            runCatching {
                if (command.startsWith(WearLink.CMD_PLAY_AT + ":")) {
                    // Tap on an Up Next row: jump straight to that queue item and play it.
                    val index = command.substringAfter(':').toIntOrNull()
                    if (index != null && index in 0 until controller.mediaItemCount) {
                        if (controller.playbackState == Player.STATE_IDLE) controller.prepare()
                        controller.seekToDefaultPosition(index)
                        controller.play()
                    }
                } else when (command) {
                    WearLink.CMD_TOGGLE ->
                        if (controller.isPlaying) controller.pause()
                        else {
                            if (controller.playbackState == Player.STATE_IDLE) controller.prepare()
                            controller.play()
                        }
                    WearLink.CMD_NEXT -> controller.seekToNextMediaItem()
                    WearLink.CMD_PREVIOUS -> controller.seekToPreviousMediaItem()
                    WearLink.CMD_REFRESH -> WearPublisher(this).publishFrom(controller)
                }
            }
            controller.release()
        }, ContextCompat.getMainExecutor(this))
    }
}
