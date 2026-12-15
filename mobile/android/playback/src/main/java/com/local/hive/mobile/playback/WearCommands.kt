package com.local.hive.mobile.playback

import androidx.media3.common.Player
import com.local.hive.mobile.wearlink.WearLink

/**
 * Applies a watch tap to Hive's player. [PlaybackService] registers its player here while it runs, so a tap
 * reaches it directly on the main thread. Before, every tap first built (and then released) a fresh
 * MediaController to the service -- an IPC round-trip that made a play/pause or a skip on the watch wait a
 * second or more before the phone even acted on it.
 */
object WearCommands {
    /** Hive's player while [PlaybackService] is running in this process; null otherwise. Main thread only. */
    @Volatile var player: Player? = null
    /** Its publisher, so a refresh reuses the covers it already prepared. */
    @Volatile var publisher: WearPublisher? = null

    /** Runs [command] on [player]. Main thread. Returns false for a command that isn't a transport tap. */
    fun apply(player: Player, command: String): Boolean {
        if (command.startsWith(WearLink.CMD_PLAY_AT + ":")) {
            // Tap on an Up Next row: jump straight to that queue item and play it.
            val index = command.substringAfter(':').toIntOrNull()
            if (index != null && index in 0 until player.mediaItemCount) {
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.seekToDefaultPosition(index)
                player.play()
            }
            return true
        }
        when (command) {
            WearLink.CMD_TOGGLE ->
                if (player.isPlaying) player.pause()
                else {
                    if (player.playbackState == Player.STATE_IDLE) player.prepare()
                    player.play()
                }
            WearLink.CMD_NEXT -> player.seekToNextMediaItem()
            WearLink.CMD_PREVIOUS -> player.seekToPreviousMediaItem()
            else -> return false
        }
        return true
    }
}
