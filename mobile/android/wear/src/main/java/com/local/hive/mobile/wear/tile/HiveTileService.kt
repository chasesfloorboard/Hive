package com.local.hive.mobile.wear.tile

import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import com.local.hive.mobile.wear.data.WearStateStore
import com.local.hive.mobile.wear.link.PhoneCommand
import com.local.hive.mobile.wearlink.WearLink
import java.util.concurrent.Executors

/**
 * The Hive media Tile: swipe to it to see what's playing — cover art, song, and prev / play-pause /
 * next — and drive the phone, without opening the app. A tap arrives as the clicked button's id; we
 * send the matching command to the phone, and the phone's next publish refreshes the tile (the Data
 * Layer listener requests the refresh). Layout and resources live in [HiveTileLayout].
 */
class HiveTileService : TileService() {
    private val executor = Executors.newSingleThreadExecutor()

    override fun onTileRequest(
        requestParams: RequestBuilders.TileRequest,
    ): ListenableFuture<TileBuilders.Tile> = CallbackToFutureAdapter.getFuture { completer ->
        executor.execute {
            when (requestParams.currentState.lastClickableId) {
                HiveTileLayout.CLICK_TOGGLE -> PhoneCommand.send(this, WearLink.CMD_TOGGLE)
                HiveTileLayout.CLICK_NEXT -> PhoneCommand.send(this, WearLink.CMD_NEXT)
                HiveTileLayout.CLICK_PREV -> PhoneCommand.send(this, WearLink.CMD_PREVIOUS)
            }
            val state = WearStateStore.load(this)
            completer.set(
                TileBuilders.Tile.Builder()
                    .setResourcesVersion(HiveTileLayout.resourcesVersion(this, state))
                    .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(HiveTileLayout.layout(this, state)))
                    .build(),
            )
        }
        "hive-tile"
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> = CallbackToFutureAdapter.getFuture { completer ->
        executor.execute { completer.set(HiveTileLayout.resources(this, requestParams.version)) }
        "hive-tile-res"
    }
}
