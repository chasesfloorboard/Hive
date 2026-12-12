package com.local.hive.mobile.wear

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.local.hive.mobile.wearlink.WearLink
import com.local.hive.mobile.wearlink.WearState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The watch's live link to Hive on the phone, over the Wearable Data Layer.
 *
 * Hive on the phone publishes a [WearState] (+ cover art) DataItem at [WearLink.STATE_PATH] whenever playback
 * changes; [state] and [artwork] mirror it. Transport taps go back as one-word messages to the phone, which
 * drives the player. When no phone (or no Hive on it) is reachable, [reachable] is false.
 */
class PhoneLink(context: Context) {
    private val app = context.applicationContext
    private val dataClient = Wearable.getDataClient(app)
    private val messageClient = Wearable.getMessageClient(app)
    private val capabilityClient = Wearable.getCapabilityClient(app)

    private val _state = MutableStateFlow(WearState.NONE)
    val state: StateFlow<WearState> = _state

    private val _artwork = MutableStateFlow<Bitmap?>(null)
    val artwork: StateFlow<Bitmap?> = _artwork

    private val _reachable = MutableStateFlow(true) // optimistic until a send/capability check says otherwise
    val reachable: StateFlow<Boolean> = _reachable

    // Only reload the cover when the song actually changes, not on every play/pause or position tick.
    private var lastSongKey: String? = null

    private val listener = DataClient.OnDataChangedListener { events ->
        for (event in events) {
            if (event.type == DataEvent.TYPE_CHANGED && event.dataItem.uri.path == WearLink.STATE_PATH) {
                apply(event.dataItem)
            }
        }
        events.release()
    }

    fun start() {
        dataClient.addListener(listener)
        // Pick up whatever the phone last published, even if it hasn't changed since the watch app opened.
        dataClient.dataItems.addOnSuccessListener { buffer ->
            try {
                for (i in 0 until buffer.count) {
                    if (buffer[i].uri.path == WearLink.STATE_PATH) apply(buffer[i])
                }
            } finally {
                buffer.release()
            }
        }
        send(WearLink.CMD_REFRESH)
    }

    fun stop() {
        dataClient.removeListener(listener)
    }

    fun toggle() = send(WearLink.CMD_TOGGLE)
    fun next() = send(WearLink.CMD_NEXT)
    fun previous() = send(WearLink.CMD_PREVIOUS)

    /** Jump to the queue item at [index] in the phone player's timeline and play it. */
    fun playAt(index: Int) = send("${WearLink.CMD_PLAY_AT}:$index")

    /** Reads a published DataItem into [state] and [artwork]. */
    private fun apply(item: DataItem) {
        val dataMap = runCatching { DataMapItem.fromDataItem(item).dataMap }.getOrNull() ?: return
        val state = WearLink.decode(dataMap.getString(WearLink.STATE_KEY))
        _state.value = state
        val songKey = if (state.hasSong) "${state.title}\u0000${state.artist}\u0000${state.durationMs}" else null
        if (songKey == lastSongKey) return // same song — keep the cover we already have
        lastSongKey = songKey
        val asset = if (state.hasSong) dataMap.getAsset(WearLink.ART_KEY) else null
        if (asset == null) {
            _artwork.value = null
        } else {
            dataClient.getFdForAsset(asset)
                .addOnSuccessListener { resp ->
                    _artwork.value = runCatching { resp.inputStream.use { BitmapFactory.decodeStream(it) } }.getOrNull()
                }
                .addOnFailureListener { _artwork.value = null }
        }
    }

    /** Sends [command] to the phone node that advertises Hive. Updates [reachable] from the attempt. */
    private fun send(command: String) {
        capabilityClient.getCapability(WearLink.CAPABILITY_PHONE, CapabilityClient.FILTER_REACHABLE)
            .addOnSuccessListener { capability ->
                val node = capability.nodes.firstOrNull { it.isNearby } ?: capability.nodes.firstOrNull()
                if (node == null) {
                    _reachable.value = false
                } else {
                    _reachable.value = true
                    messageClient.sendMessage(node.id, WearLink.CMD_PATH, command.toByteArray())
                }
            }
            .addOnFailureListener { _reachable.value = false }
    }
}
