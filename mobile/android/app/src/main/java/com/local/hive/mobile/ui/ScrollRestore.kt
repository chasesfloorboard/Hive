package com.local.hive.mobile.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow

/**
 * Puts a list back where you left off after you open something and press back.
 *
 * Navigation Compose already saves a list's scroll position per back-stack entry, but a screen whose
 * rows arrive from a Flow is momentarily empty when it returns, and laying a LazyColumn out with no
 * rows snaps the restored position to the top before the rows load. This keeps its own copy of the
 * position (never overwritten while the list is empty) and reapplies it once the rows are present.
 *
 * Attach it next to the list, passing the same [state] the list uses. [key] scopes the saved position
 * to the thing shown (an album id, a playlist name) so two albums don't share a position; leave it
 * default for a tab that only ever shows one list. [itemCount] is how many rows are shown now — it is
 * only the signal that the rows have arrived; the actual target is clamped to the live item count.
 */
@Composable
fun RestoreScroll(state: LazyListState, key: Any? = Unit, itemCount: Int) {
    var savedIndex by rememberSaveable(key) { mutableStateOf(0) }
    var savedOffset by rememberSaveable(key) { mutableStateOf(0) }
    LaunchedEffect(state, key) {
        snapshotFlow {
            Triple(state.layoutInfo.totalItemsCount, state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
        }.collect { (count, index, offset) ->
            if (count > 0) { savedIndex = index; savedOffset = offset }
        }
    }
    LaunchedEffect(key, itemCount) {
        val max = state.layoutInfo.totalItemsCount
        if (itemCount > 0 && max > 0 && savedIndex > 0 &&
            state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0
        ) {
            state.scrollToItem(savedIndex.coerceAtMost(max - 1), savedOffset)
        }
    }
}

/** Grid twin of [RestoreScroll], for album grids. */
@Composable
fun RestoreScroll(state: LazyGridState, key: Any? = Unit, itemCount: Int) {
    var savedIndex by rememberSaveable(key) { mutableStateOf(0) }
    var savedOffset by rememberSaveable(key) { mutableStateOf(0) }
    LaunchedEffect(state, key) {
        snapshotFlow {
            Triple(state.layoutInfo.totalItemsCount, state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
        }.collect { (count, index, offset) ->
            if (count > 0) { savedIndex = index; savedOffset = offset }
        }
    }
    LaunchedEffect(key, itemCount) {
        val max = state.layoutInfo.totalItemsCount
        if (itemCount > 0 && max > 0 && savedIndex > 0 &&
            state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0
        ) {
            state.scrollToItem(savedIndex.coerceAtMost(max - 1), savedOffset)
        }
    }
}
