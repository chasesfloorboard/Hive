package com.local.hive.mobile.link

import com.local.hive.mobile.data.PcMatch
import com.local.hive.mobile.data.TrackMatcher
import kotlin.math.abs

/**
 * Pairs this phone's tracks to Hive (PC) tracks, **one-to-one**: every PC track
 * is claimed by at most one phone track.
 *
 * Why this exists: the old inline matcher in [SyncEngine.fullSync] picked a PC
 * candidate per phone track with no claiming, so several phone tracks could all
 * land on the SAME PC track. That corrupted `pc_match` at scale (seen in the
 * field: 127 PC ids each shared by >1 phone track, 296 phone tracks involved;
 * 13 unrelated songs all pinned to one "Bugs Life.mp3"). A phone heart/rating/
 * play for a mis-paired track then routed to the wrong PC song, and the PC
 * answering "not-found" (or applying it to the wrong song) silently lost it.
 *
 * Correctness rests on the sync invariant that the two libraries are mirror
 * copies: each phone file has its own PC file, so a one-to-one pairing is always
 * what we want. True duplicates (the same song twice on the phone) have two PC
 * copies too, and each phone copy claims a different one.
 *
 * Matching runs strongest-signal first so a weak tag match can never steal a PC
 * track from a track that matches it by bytes:
 *   1. exact file size + close duration (same file to the byte),
 *   2. same file name + close duration,
 *   3. tag match (normalized title + overlapping artist + close duration),
 *      release-scoped (strictAlbum) so a song keeps its release.
 * A phone track whose every candidate is already claimed is left unmatched
 * rather than forced onto an already-taken PC track.
 */
object MatchAssigner {
    private const val DURATION_SLOP_MS = 2_000L

    /** The minimum a phone track needs for matching; built from the Room `tracks` row. */
    class Phone(
        val trackId: Long,
        val size: Long,
        val durationMs: Long,
        val fileName: String,
        val title: String,
        val artist: String,
        val albumArtist: String,
        val album: String,
    )

    fun assign(phone: List<Phone>, pc: List<PcTrack>): List<PcMatch> {
        val claimed = HashSet<String>()
        val out = ArrayList<PcMatch>(phone.size)
        val remaining = ArrayDeque(phone)

        val bySize = pc.filter { it.size > 0 }.groupBy { it.size }
        val byName = pc.filter { it.file.isNotBlank() }.groupBy { it.file.lowercase() }
        val index = TrackMatcher.Index(
            pc.map { TrackMatcher.Candidate(it.id, it.title, it.artist, it.albumArtist, it.duration, it.album) }
        )

        fun close(a: Long, b: Long) = a <= 0 || b <= 0 || abs(a - b) <= DURATION_SLOP_MS

        // Runs one matching pass over whatever is still unmatched. `candidates` gives a phone
        // track's PC ids in preference order; the first not already claimed wins.
        fun pass(candidates: (Phone) -> List<String>) {
            val it = remaining.iterator()
            while (it.hasNext()) {
                val p = it.next()
                val pick = candidates(p).firstOrNull { id -> id !in claimed } ?: continue
                claimed.add(pick)
                out.add(PcMatch(p.trackId, pick))
                it.remove()
            }
        }

        pass { p ->
            if (p.size <= 0) emptyList()
            else bySize[p.size].orEmpty().filter { close(it.duration, p.durationMs) }
                .sortedBy { abs(it.duration - p.durationMs) }.map { it.id }
        }
        pass { p ->
            if (p.fileName.isBlank()) emptyList()
            else byName[p.fileName.lowercase()].orEmpty()
                .filter { it.duration > 0 && p.durationMs > 0 && close(it.duration, p.durationMs) }
                .sortedBy { abs(it.duration - p.durationMs) }.map { it.id }
        }
        // Release-scoped (strictAlbum) so a tag match never pairs a song onto a known-different
        // release (a single onto its album copy, a deluxe edition, a later volume…).
        pass { p -> index.matches(p.title, p.artist, p.albumArtist, p.durationMs, p.album, strictAlbum = true).map { it.key } }

        return out
    }
}
