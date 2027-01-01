package com.local.hive.mobile.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.size.Precision
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Warms Coil's cache for covers just below the fold so they are decoded before
 * they scroll into view, instead of popping in once they are already on screen.
 *
 * The heavy part of loading a cover (querying MediaStore and reading the art
 * embedded in the album's songs) is cached on disk by album id regardless of
 * size, so even an approximate [sizePx] spares the next scroll that whole cost;
 * requesting at the grid's real cell size also lands an exact in-memory hit, so
 * the row draws instantly with no fade. Each model is requested once per cover
 * [CoverGeneration]; ids already warmed are skipped, and nothing above the fold
 * is touched.
 *
 * @param state the scrolling list's state.
 * @param sizePx the pixel size the on-screen cover is drawn at (the grid cell).
 * @param ahead how many list items past the last visible one to warm.
 * @param models the cover models shown at a given item index (empty for a
 *   header row); indices line up with [state]'s layout item indices.
 */
@Composable
fun PrefetchCovers(
    state: LazyListState,
    sizePx: Int,
    ahead: Int = 14,
    models: (index: Int) -> List<Any>,
) {
    val context = LocalContext.current
    val generation = CoverGeneration.intValue
    // Reset the "already warmed" set when covers are invalidated, so they warm again.
    val warmed = remember(generation) { java.util.concurrent.ConcurrentHashMap.newKeySet<Any>() }
    LaunchedEffect(state, sizePx, generation) {
        if (sizePx <= 0) return@LaunchedEffect
        val loader = SingletonImageLoader.get(context)
        snapshotFlow {
            val info = state.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: -1) to info.totalItemsCount
        }.distinctUntilChanged().collect { (last, total) ->
            if (last < 0 || total <= 0) return@collect
            val end = minOf(total - 1, last + ahead)
            var i = last + 1
            while (i <= end) {
                for (model in models(i)) {
                    if (warmed.add(model)) {
                        loader.enqueue(
                            ImageRequest.Builder(context)
                                .data(model)
                                .size(sizePx)
                                .precision(Precision.INEXACT)
                                .build(),
                        )
                    }
                }
                i++
            }
        }
    }
}
