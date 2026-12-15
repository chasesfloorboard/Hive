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
import kotlinx.coroutines.flow.first

/**
 * Puts a list back where you left off after you open something and press back.
 *
 * Navigation Compose already saves a list's scroll position per back-stack entry, but a screen whose
 * rows arrive from a Flow — or are refetched from the network — is momentarily EMPTY when it returns,
 * and laying a LazyColumn out with no rows snaps the position to the top. Worse, the instant the rows
 * reappear at the top, a naive "record the position" effect would overwrite the saved spot with 0.
 *
 * So this restores first and records second: it keeps its own saved copy of the position, and on
 * return it WAITS until the rows are actually present, reapplies the saved position, and only then
 * begins tracking the live position again. A list that is never empty on return (a StateFlow with a
 * value) is already where it belongs, so the reapply is a no-op there.
 *
 * Attach it next to the list, passing the same [state] the list uses. [key] scopes the saved position
 * to the thing shown (an album id, a playlist name) so two albums don't share a position; leave it
 * default for a tab that only ever shows one list. [itemCount] is accepted for call-site clarity (how
 * many rows are shown now); the actual readiness signal is the list's own live item count.
 */
@Composable
fun RestoreScroll(state: LazyListState, key: Any? = Unit, @Suppress("UNUSED_PARAMETER") itemCount: Int) {
    var savedIndex by rememberSaveable(key) { mutableStateOf(0) }
    var savedOffset by rememberSaveable(key) { mutableStateOf(0) }
    LaunchedEffect(state, key) {
        val wantIndex = savedIndex
        val wantOffset = savedOffset
        if (wantIndex > 0 || wantOffset > 0) {
            // Wait until the rows that back the saved position are present, then reapply it — BEFORE we
            // start recording, so the transient empty/top state can never overwrite the target.
            snapshotFlow { state.layoutInfo.totalItemsCount }.first { it > wantIndex }
            if (state.firstVisibleItemIndex != wantIndex || state.firstVisibleItemScrollOffset != wantOffset) {
                val max = state.layoutInfo.totalItemsCount
                runCatching { state.scrollToItem(wantIndex.coerceAtMost((max - 1).coerceAtLeast(0)), wantOffset) }
            }
        }
        snapshotFlow {
            Triple(state.layoutInfo.totalItemsCount, state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
        }.collect { (count, index, offset) ->
            if (count > 0) { savedIndex = index; savedOffset = offset }
        }
    }
}

/** Grid twin of [RestoreScroll], for album grids. */
@Composable
fun RestoreScroll(state: LazyGridState, key: Any? = Unit, @Suppress("UNUSED_PARAMETER") itemCount: Int) {
    var savedIndex by rememberSaveable(key) { mutableStateOf(0) }
    var savedOffset by rememberSaveable(key) { mutableStateOf(0) }
    LaunchedEffect(state, key) {
        val wantIndex = savedIndex
        val wantOffset = savedOffset
        if (wantIndex > 0 || wantOffset > 0) {
            snapshotFlow { state.layoutInfo.totalItemsCount }.first { it > wantIndex }
            if (state.firstVisibleItemIndex != wantIndex || state.firstVisibleItemScrollOffset != wantOffset) {
                val max = state.layoutInfo.totalItemsCount
                runCatching { state.scrollToItem(wantIndex.coerceAtMost((max - 1).coerceAtLeast(0)), wantOffset) }
            }
        }
        snapshotFlow {
            Triple(state.layoutInfo.totalItemsCount, state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
        }.collect { (count, index, offset) ->
            if (count > 0) { savedIndex = index; savedOffset = offset }
        }
    }
}
