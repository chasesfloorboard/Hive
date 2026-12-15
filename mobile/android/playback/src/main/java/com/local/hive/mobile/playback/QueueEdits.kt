package com.local.hive.mobile.playback

/**
 * Pure helpers for bulk queue edits. Removing or re-adding a big selection one item at a time floods
 * the media session with thousands of IPC commands (each rebroadcasting the whole timeline) — slow
 * enough to ANR, and big enough to overflow the Binder transaction buffer. Collapsing the selection
 * into contiguous index ranges turns "remove 6000 songs" into a handful of range operations.
 */
object QueueEdits {
    /**
     * Collapse an ascending, de-duplicated list of indices into contiguous half-open runs
     * `[from, toExclusive)`. e.g. [0,1,2,5,6,9] -> [(0,3),(5,7),(9,10)].
     * Remove runs highest-first so lower indices stay valid; add them lowest-first.
     */
    fun contiguousRuns(sortedIndices: List<Int>): List<Pair<Int, Int>> {
        if (sortedIndices.isEmpty()) return emptyList()
        val runs = ArrayList<Pair<Int, Int>>()
        var start = sortedIndices[0]
        var prev = sortedIndices[0]
        for (k in 1 until sortedIndices.size) {
            val i = sortedIndices[k]
            if (i == prev + 1) prev = i
            else { runs += start to prev + 1; start = i; prev = i }
        }
        runs += start to prev + 1
        return runs
    }
}
