package com.local.hive.mobile.playback

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.AnalyticsListener

/**
 * Writes one car-log.txt line for each audible playback stutter, so a stutter in the car (or
 * anywhere) names its own cause instead of leaving no trace. Two causes, two signals:
 *
 *  - **AudioTrack underrun** ([onAudioUnderrun]) — the audio thread couldn't feed the output in time,
 *    i.e. CPU starvation (heavy work elsewhere in the app stealing the decode/output thread). Bursts
 *    are coalesced so a storm is one throttled line, not hundreds.
 *  - **Rebuffer stall** ([StutterDetector]) — the player ran dry mid-song and had to refill, typically
 *    a network source (streamed song over the car's connection) that couldn't keep up. Logged with the
 *    gap length and the source scheme so a file stall and a stream stall are told apart.
 *
 * Observe-only: it never touches playback. Attach with `player.addAnalyticsListener(...)`.
 */
@UnstableApi
class AudioGlitchLog(
    private val context: Context,
    private val label: String,
    private val now: () -> Long = { SystemClock.elapsedRealtime() },
    private val describe: () -> String,
) : AnalyticsListener {
    private val stall = StutterDetector()
    private var playWhenReady = false
    private var lastUnderrunAt = 0L
    private var coalesced = 0

    override fun onPlayWhenReadyChanged(eventTime: AnalyticsListener.EventTime, playWhenReady: Boolean, reason: Int) {
        this.playWhenReady = playWhenReady
    }

    override fun onMediaItemTransition(eventTime: AnalyticsListener.EventTime, mediaItem: MediaItem?, reason: Int) {
        stall.onDiscontinuity()
    }

    override fun onPositionDiscontinuity(
        eventTime: AnalyticsListener.EventTime,
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) stall.onDiscontinuity()
    }

    override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
        val ms = stall.onState(state, playWhenReady, now()) ?: return
        CarLog.note(context, "playback", "$label rebuffer stall ${ms}ms — ${describe()}")
    }

    override fun onAudioUnderrun(
        eventTime: AnalyticsListener.EventTime,
        bufferSize: Int,
        bufferSizeMs: Long,
        elapsedSinceLastFeedMs: Long,
    ) {
        val t = now()
        // Coalesce a burst: one line per second, carrying how many underruns it stands for.
        if (t - lastUnderrunAt < THROTTLE_MS) {
            coalesced++
            return
        }
        val extra = if (coalesced > 0) " (+$coalesced more in the last ${THROTTLE_MS}ms)" else ""
        coalesced = 0
        lastUnderrunAt = t
        CarLog.note(
            context,
            "playback",
            "$label audio underrun: ${bufferSizeMs}ms buffer, ${elapsedSinceLastFeedMs}ms since fed$extra — ${describe()}",
        )
    }

    companion object {
        private const val THROTTLE_MS = 1_000L
    }
}
