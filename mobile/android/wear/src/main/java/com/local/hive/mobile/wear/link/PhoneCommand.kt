package com.local.hive.mobile.wear.link

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import com.local.hive.mobile.wearlink.WearLink

/**
 * Sends a transport command to the phone node that advertises Hive, blocking until it's handed off.
 * For use off the main thread (a Tile's background executor, a listener service) — the Activity uses
 * [com.local.hive.mobile.wear.PhoneLink] instead.
 */
object PhoneCommand {
    fun send(context: Context, command: String): Boolean = runCatching {
        val ctx = context.applicationContext
        val capability = Tasks.await(
            Wearable.getCapabilityClient(ctx)
                .getCapability(WearLink.CAPABILITY_PHONE, CapabilityClient.FILTER_REACHABLE),
        )
        val node = capability.nodes.firstOrNull { it.isNearby } ?: capability.nodes.firstOrNull() ?: return false
        Tasks.await(Wearable.getMessageClient(ctx).sendMessage(node.id, WearLink.CMD_PATH, command.toByteArray()))
        true
    }.getOrDefault(false)
}
