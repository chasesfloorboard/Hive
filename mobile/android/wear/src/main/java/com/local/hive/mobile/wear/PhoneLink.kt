package com.local.hive.mobile.wear

import android.content.Context
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.local.hive.mobile.wearlink.WearLink
import com.local.hive.mobile.wearlink.WearState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The watch's live link to Hive on the phone, over the Wearable Data Layer.
 *
 * Hive on the phone publishes a [WearState] DataItem at [WearLink.STATE_PATH] whenever playback changes;
 * [state] mirrors it. Transport taps go back as one-word messages to the phone, which drives the player.
 * When no phone (or no Hive on it) is reachable, [reachable] is false and the UI shows a "open Hive on your
 * phone" prompt instead of stale controls.
 */
class PhoneLink(context: Context) {
    private val app = context.applicationContext
    private val dataClient = Wearable.getDataClient(app)
    private val messageClient = Wearable.getMessageClient(app)
    private val capabilityClient = Wearable.getCapabilityClient(app)

    private val _state = MutableStateFlow(WearState.NONE)
    val state: StateFlow<WearState> = _state

    private val _reachable = MutableStateFlow(true) // optimistic until a send/capability check says otherwise
    val reachable: StateFlow<Boolean> = _reachable

    private val listener = DataClient.OnDataChangedListener { events ->
        for (event in events) {
            if (event.type == DataEvent.TYPE_CHANGED && event.dataItem.uri.path == WearLink.STATE_PATH) {
                val raw = DataMapItem.fromDataItem(event.dataItem).dataMap.getString(WearLink.STATE_KEY)
                _state.value = WearLink.decode(raw)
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
                    val item = buffer[i]
                    if (item.uri.path == WearLink.STATE_PATH) {
                        _state.value = WearLink.decode(DataMapItem.fromDataItem(item).dataMap.getString(WearLink.STATE_KEY))
                    }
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
