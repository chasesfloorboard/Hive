package com.local.hive.mobile.data

import android.content.Context
import android.net.ConnectivityManager
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil

/** How aggressively background downloads (Soulseek / YouTube fallback) share the phone's connection. */
enum class DownloadSpeedMode {
    /** Balances download speed to ~55% of link capacity and yields immediately while searching/browsing/streaming. */
    Auto,
    /** Caps idle downloads at 512 KB/s so slow or shared connections stay effortless; still yields when busy. */
    Gentle,
    /** Uncapped when idle, but still yields to 96 KB/s whenever Hive is searching, loading pages/covers, or streaming. */
    Fast,
}

/**
 * Tracks active foreground user network traffic (online searches, Apple Music / Spotify pages,
 * album covers, lyrics, radio/podcasts, and audio stream starts). Background downloaders query
 * [isBusy] so they can immediately yield bandwidth and never starve user-initiated loads.
 */
object ForegroundNetwork {
    /** Grace period after the last foreground request completes so chained page + cover loads stay fast. */
    const val GRACE_MS: Long = 2_000L

    private val inFlight = AtomicInteger(0)
    private val busyUntilMs = AtomicLong(0L)

    fun begin() {
        inFlight.incrementAndGet()
    }

    fun end(graceMs: Long = GRACE_MS, nowMs: Long = System.nanoTime() / 1_000_000L) {
        inFlight.updateAndGet { if (it > 0) it - 1 else 0 }
        pulse(graceMs, nowMs)
    }

    /** Marks the foreground network as active for at least [durationMs] (e.g. when ExoPlayer buffers a remote track). */
    fun pulse(durationMs: Long = 3_000L, nowMs: Long = System.nanoTime() / 1_000_000L) {
        if (durationMs <= 0L) return
        val until = nowMs + durationMs
        while (true) {
            val cur = busyUntilMs.get()
            if (cur >= until) return
            if (busyUntilMs.compareAndSet(cur, until)) return
        }
    }

    fun isBusy(nowMs: Long = System.nanoTime() / 1_000_000L): Boolean =
        inFlight.get() > 0 || nowMs < busyUntilMs.get()

    /** Resets counters (used in unit tests). */
    internal fun resetForTest() {
        inFlight.set(0)
        busyUntilMs.set(0L)
    }

    /** OkHttp interceptor attached to foreground clients so every user-facing HTTP call notifies background downloaders. */
    val interceptor = Interceptor { chain ->
        begin()
        try {
            chain.proceed(chain.request())
        } finally {
            end()
        }
    }
}

/** Pure policy converting speed mode, foreground busy state, and link bandwidth into a byte/sec cap (0 = unlimited). */
object BandwidthPolicy {
    /** Gentle trickle while foreground searches/loads/streams are active: keeps Soulseek peers alive without saturating the link. */
    const val YIELD_BYTES_PER_SEC: Long = 96L * 1024L
    const val GENTLE_BYTES_PER_SEC: Long = 512L * 1024L
    const val AUTO_MIN_BYTES_PER_SEC: Long = 384L * 1024L
    const val AUTO_MAX_BYTES_PER_SEC: Long = 3L * 1024L * 1024L
    const val AUTO_FALLBACK_BYTES_PER_SEC: Long = 2L * 1024L * 1024L
    const val AUTO_LINK_SHARE_PERCENT: Long = 55L

    private const val LINK_CACHE_MS = 5_000L
    @Volatile private var cachedKbpsAtMs = 0L
    @Volatile private var cachedKbps = 0

    fun effectiveBytesPerSec(
        mode: DownloadSpeedMode,
        foregroundBusy: Boolean,
        linkDownstreamKbps: Int,
    ): Long {
        if (foregroundBusy) return YIELD_BYTES_PER_SEC
        return when (mode) {
            DownloadSpeedMode.Gentle -> GENTLE_BYTES_PER_SEC
            DownloadSpeedMode.Fast -> 0L
            DownloadSpeedMode.Auto -> {
                if (linkDownstreamKbps > 0) {
                    val linkBytesPerSec = linkDownstreamKbps.toLong() * 1_000L / 8L
                    (linkBytesPerSec * AUTO_LINK_SHARE_PERCENT / 100L)
                        .coerceIn(AUTO_MIN_BYTES_PER_SEC, AUTO_MAX_BYTES_PER_SEC)
                } else {
                    AUTO_FALLBACK_BYTES_PER_SEC
                }
            }
        }
    }

    /** Reads Android's estimated downstream link speed (kbps), cached briefly to keep hot transfer loops cheap. */
    fun estimatedDownstreamKbps(context: Context): Int {
        val now = System.nanoTime() / 1_000_000L
        if (now - cachedKbpsAtMs < LINK_CACHE_MS) return cachedKbps
        val kbps = runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
            caps?.linkDownstreamBandwidthKbps?.takeIf { it > 0 } ?: 0
        }.getOrDefault(0)
        cachedKbps = kbps
        cachedKbpsAtMs = now
        return kbps
    }
}

/**
 * Dynamic token-bucket pacer for background file downloads. Re-reads [rateBytesPerSec] on every chunk
 * and during sleep slices so foreground traffic causes an immediate throttle-down and idle periods
 * ramp straight back up without waiting for a stale sleep to finish.
 */
class BandwidthPacer(
    private val rateBytesPerSec: () -> Long,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val sleepMs: (Long) -> Unit = Thread::sleep,
    private val isCancelled: () -> Boolean = { false },
) {
    private var lastMs = Long.MIN_VALUE
    private var tokens = 0.0

    fun consume(bytes: Int) {
        if (bytes <= 0) return
        val rate = rateBytesPerSec()
        if (rate <= 0L) {
            lastMs = Long.MIN_VALUE
            tokens = 0.0
            return
        }
        val now = nowMs()
        if (lastMs == Long.MIN_VALUE) {
            lastMs = now
            tokens = maxBurst(rate)
        } else {
            val elapsed = (now - lastMs).coerceAtLeast(0L)
            lastMs = now
            tokens = minOf(maxBurst(rate), tokens + elapsed * (rate / 1000.0))
        }
        tokens -= bytes.toDouble()
        while (tokens < 0.0 && !isCancelled()) {
            val liveRate = rateBytesPerSec()
            if (liveRate <= 0L) {
                lastMs = Long.MIN_VALUE
                tokens = 0.0
                return
            }
            val needMs = ceil((-tokens) * 1000.0 / liveRate).toLong().coerceAtLeast(1L)
            val slice = minOf(needMs, MAX_SLEEP_SLICE_MS)
            sleepMs(slice)
            val after = nowMs()
            val dt = (after - lastMs).coerceAtLeast(0L)
            lastMs = after
            tokens = minOf(maxBurst(liveRate), tokens + dt * (liveRate / 1000.0))
        }
    }

    private fun maxBurst(rateBytesPerSec: Long): Double =
        (rateBytesPerSec / 4.0).coerceIn(MIN_BURST_BYTES, MAX_BURST_BYTES)

    companion object {
        private const val MIN_BURST_BYTES = 16.0 * 1024.0
        private const val MAX_BURST_BYTES = 32.0 * 1024.0
        private const val MAX_SLEEP_SLICE_MS = 120L
    }
}
