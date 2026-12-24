package com.local.hive.mobile.data

/**
 * The cross-device reconciliation rule for a song's start/stop trim, kept pure so it can be unit-tested
 * without Room or the Link. Desktop Hive stores a trim as `START_TIME`/`END_TIME` file tags and reports
 * them over Hive Link; the phone caches the parsed milliseconds in its `track_trim` table. On each sync,
 * for every matched song, [decide] turns "what the PC reports" + "what the phone's row is" into one action.
 *
 * The one piece of state that makes this safe is the row's `pending` flag: a trim just set (or cleared) on
 * the phone is `pending` until the PC echoes the same slice back, and a pending row is never overwritten by
 * the PC's current value. Without that, a sync that ran before the phone's edit reached the PC would read
 * the PC's stale value and wipe the fresh edit. (Desktop reports no trim *timestamp*, so last-writer-wins by
 * time isn't possible — `pending` is the substitute, with the user's "the PC wins a field it changed too"
 * rule handled upstream by [com.local.hive.mobile.link.PcWins] on the send side.)
 */
object TrimSync {

    sealed interface Action {
        /** Write this slice to the phone's row (adopted from the PC), not pending. `(0, 0)` cannot occur here. */
        data class Adopt(val startMs: Long, val endMs: Long) : Action
        /** The PC has no trim and the phone's row isn't a fresh local edit: remove the phone's row. */
        data object Clear : Action
        /** The PC now shows the same slice the phone was waiting to confirm: drop the pending flag, keep the row. */
        data object Settle : Action
        /** Nothing to do. */
        data object Keep : Action
    }

    /**
     * @param pcStartText  the PC's `START_TIME` tag value (seconds / `m:ss`; blank or null = no start)
     * @param pcEndText    the PC's `END_TIME` tag value (blank or null = play to the end)
     * @param rowStartMs   the phone row's start, or null when the phone has no row for this song
     * @param rowEndMs     the phone row's stop, or null when the phone has no row
     * @param rowPending   whether the phone's row is a local edit not yet confirmed on the PC
     */
    fun decide(
        pcStartText: String?,
        pcEndText: String?,
        rowStartMs: Long?,
        rowEndMs: Long?,
        rowPending: Boolean,
    ): Action {
        // The PC's reported slice, normalised the same way the phone normalises its own (an end at/after the
        // real end is "to the end" = 0). Duration is unknown on this side, so length clamping is skipped.
        val want = SongTrim.normalize(
            SongTrim.parseMs(pcStartText) ?: 0L,
            SongTrim.parseMs(pcEndText) ?: 0L,
            durationMs = 0L,
        )
        val wantStart = want?.startMs ?: 0L
        val wantEnd = want?.endMs ?: 0L
        val hasRow = rowStartMs != null
        val rowStart = rowStartMs ?: 0L
        val rowEnd = rowEndMs ?: 0L

        if (rowPending) {
            // Shield the in-flight phone edit; settle it only once the PC reports exactly the same slice
            // (a clear shows as the PC also reporting no trim, which the phone holds as a (0, 0) pending row).
            return if (wantStart == rowStart && wantEnd == rowEnd) Action.Settle else Action.Keep
        }
        return when {
            want == null -> if (hasRow) Action.Clear else Action.Keep
            !hasRow || rowStart != wantStart || rowEnd != wantEnd -> Action.Adopt(wantStart, wantEnd)
            else -> Action.Keep
        }
    }
}
