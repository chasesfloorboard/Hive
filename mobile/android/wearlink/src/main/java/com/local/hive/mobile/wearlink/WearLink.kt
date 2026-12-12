package com.local.hive.mobile.wearlink

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The contract between Hive on the phone and Hive on the watch, carried over the Wearable Data Layer.
 *
 * The phone publishes a [WearState] (what's playing + what's up next) to [STATE_PATH] whenever playback
 * changes; the watch reads it and renders Now Playing and Up Next directly from Hive — not from Wear OS's
 * generic media mirror — so it's in step, shows the queue, and its buttons drive Hive itself.
 *
 * The watch sends a one-word transport command to [CMD_PATH]; the phone's listener applies it to the player.
 */
object WearLink {
    /** DataItem path: phone → watch, the current [WearState] as JSON under [STATE_KEY]. */
    const val STATE_PATH = "/hive/now_playing"

    /**
     * Message path: phone → watch, a low-latency push of the current state AND its cover art, packed by
     * [pack]. Messages arrive far faster than a DataItem syncs, so the open watch app updates the song,
     * cover and colour near-instantly; the DataItem at [STATE_PATH] remains for the Tile and for a watch
     * that opens cold (messages aren't delivered to an app that isn't running).
     */
    const val PUSH_PATH = "/hive/push"

    /** Message path: watch → phone, a transport command (one of the CMD_* strings). */
    const val CMD_PATH = "/hive/command"

    /** The phone advertises this Data Layer capability so the watch knows Hive is installed there. */
    const val CAPABILITY_PHONE = "hive_phone_app"

    /** DataMap key holding the serialized [WearState] JSON at [STATE_PATH]. */
    const val STATE_KEY = "state"

    /** DataMap key holding the current song's cover art as a Wearable Asset (downscaled JPEG), if any. */
    const val ART_KEY = "art"

    // Transport commands (the message payload at [CMD_PATH], UTF-8).
    const val CMD_TOGGLE = "toggle"
    const val CMD_NEXT = "next"
    const val CMD_PREVIOUS = "previous"
    /** Ask the phone to publish the current state now (e.g. the watch app just opened). */
    const val CMD_REFRESH = "refresh"
    /** Prefix for "play the queue item at this index": the payload is `playat:<absolutePlayerIndex>`. */
    const val CMD_PLAY_AT = "playat"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(state: WearState): String = json.encodeToString(state)

    /** Packs a state + its cover art (JPEG bytes, may be null) into one message payload: [len][json][jpeg]. */
    fun pack(state: WearState, art: ByteArray?): ByteArray {
        val jsonBytes = encode(state).toByteArray(Charsets.UTF_8)
        val artBytes = art ?: ByteArray(0)
        return java.nio.ByteBuffer.allocate(4 + jsonBytes.size + artBytes.size)
            .putInt(jsonBytes.size).put(jsonBytes).put(artBytes).array()
    }

    /** Unpacks a [pack] payload into the state and its cover-art bytes (null if none). Never throws. */
    fun unpack(bytes: ByteArray): Pair<WearState, ByteArray?> = runCatching {
        val buf = java.nio.ByteBuffer.wrap(bytes)
        val jsonLen = buf.int
        val jsonBytes = ByteArray(jsonLen).also { buf.get(it) }
        val art = if (buf.remaining() > 0) ByteArray(buf.remaining()).also { buf.get(it) } else null
        decode(String(jsonBytes, Charsets.UTF_8)) to art
    }.getOrDefault(WearState.NONE to null)

    /** Decodes a published state; returns [WearState.NONE] if the payload is missing or unreadable. */
    fun decode(raw: String?): WearState =
        if (raw.isNullOrBlank()) WearState.NONE
        else runCatching { json.decodeFromString<WearState>(raw) }.getOrDefault(WearState.NONE)
}

/** What Hive is playing on the phone, and the songs queued after it. */
@Serializable
data class WearState(
    val hasSong: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    /** The accent colour the phone app is showing for this cover (ARGB), so the watch matches it exactly; 0 = unset. */
    val accentArgb: Int = 0,
    /** The songs after the current one, in play order (already trimmed to a watch-friendly length). */
    val upNext: List<WearSong> = emptyList(),
) {
    companion object {
        /** Nothing is playing (or the phone hasn't answered yet). */
        val NONE = WearState()
    }
}

/** A queued song. [index] is its absolute index in the phone player's timeline, so a tap can jump to it. */
@Serializable
data class WearSong(val title: String, val artist: String, val index: Int = -1)
