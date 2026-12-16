package com.local.hive.mobile.wear.link

import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.local.hive.mobile.wear.complication.HiveComplicationService
import com.local.hive.mobile.wear.data.WearStateStore
import com.local.hive.mobile.wear.ongoing.HiveOngoing
import com.local.hive.mobile.wear.tile.HiveTileService
import com.local.hive.mobile.wearlink.WearLink
import com.local.hive.mobile.wearlink.WearState

/**
 * The watch's always-on bridge to the phone: the system wakes this on every Data Layer change (even with
 * no Activity open), so it caches the latest now-playing state + cover art, refreshes the Hive Tile, and
 * posts/updates/clears the Ongoing Activity. This is what makes Hive glanceable on the wrist by itself.
 */
class HiveWearListenerService : WearableListenerService() {

    override fun onDataChanged(events: DataEventBuffer) {
        var touched = false
        for (event in events) {
            // A full-quality cover sent ahead of time (WearCovers): kept on the watch, fisheye done.
            val coverKey = com.local.hive.mobile.wearlink.WearCovers.keyOf(event.dataItem.uri.path)
            if (coverKey != null) {
                if (event.type == DataEvent.TYPE_DELETED) WearStateStore.deleteCover(this, coverKey)
                else runCatching { DataMapItem.fromDataItem(event.dataItem).dataMap.getAsset(com.local.hive.mobile.wearlink.WearCovers.ART_KEY) }
                    .getOrNull()?.let { assetBytes(it) }?.let { WearStateStore.saveCover(this, coverKey, it) }
                continue
            }
            if (event.dataItem.uri.path != WearLink.STATE_PATH) continue
            touched = true
            if (event.type == DataEvent.TYPE_DELETED) {
                WearStateStore.save(this, WearState.NONE, null)
            } else {
                val map = runCatching { DataMapItem.fromDataItem(event.dataItem).dataMap }.getOrNull() ?: continue
                val state = WearLink.decode(map.getString(WearLink.STATE_KEY))
                val art = if (state.hasSong) map.getAsset(WearLink.ART_KEY)?.let { assetBytes(it) } else null
                val next = map.getAsset(WearLink.NEXT_ART_KEY)?.let { assetBytes(it) }
                WearStateStore.save(this, state, art)
                // Both covers made ready as shown (fisheye done), so opening Hive or skipping shows them at once.
                WearStateStore.saveShown(this, art, next)
            }
        }
        events.release()
        if (touched) {
            val latest = WearStateStore.load(this)
            HiveOngoing.update(this, latest)
            runCatching { TileService.getUpdater(this).requestUpdate(HiveTileService::class.java) }
            runCatching {
                ComplicationDataSourceUpdateRequester
                    .create(this, android.content.ComponentName(this, HiveComplicationService::class.java))
                    .requestUpdateAll()
            }
        }
    }

    /** A new watch build the phone sends (see PhoneSentUpdate). */
    override fun onChannelOpened(channel: com.google.android.gms.wearable.ChannelClient.Channel) {
        if (channel.path.startsWith(com.local.hive.mobile.wearlink.WearUpdateLink.APK_PATH_PREFIX)) {
            com.local.hive.mobile.wear.update.PhoneSentUpdate.receive(this, channel)
        }
    }

    /** Pulls an Asset's bytes; runs on the service's binder thread, so the blocking await is fine. */
    private fun assetBytes(asset: Asset): ByteArray? = runCatching {
        val resp = Tasks.await(Wearable.getDataClient(this).getFdForAsset(asset))
        resp.inputStream.use { it.readBytes() }
    }.getOrNull()
}
