package com.local.hive.mobile.data

import java.text.Normalizer
import kotlin.math.abs

/**
 * Matches phone tracks to Hive (PC) tracks. The phone and PC hold separate
 * copies of the same files, so there is no shared id: a song is the same when
 * its normalized title matches and its artists overlap, with duration used
 * to choose between duplicates (live versions, remasters, re-rips).
 */
object TrackMatcher {
    // Re-rips and different encoders shift a track's length by a few seconds;
    // anything further apart is a different recording.
    private const val DURATION_TOLERANCE_MS = 12_000L

    // Compiled once: matching runs over tens of thousands of tracks.
    private val featParens = Regex("""\((feat|ft|with)\.?[^)]*\)""")
    private val featTail = Regex("""\s(feat|ft)\.\s.*$""")
    private val marks = Regex("""\p{M}+""")
    private val nonWord = Regex("""[^\p{L}\p{N}]+""")
    private val artistSeparators = Regex("""\s*(/|;|,|&|\bfeat\.?|\bft\.?|\bx\b|\band\b)\s*""", RegexOption.IGNORE_CASE)

    data class Candidate(val key: String, val title: String, val artist: String, val albumArtist: String, val durationMs: Long, val album: String = "")

    fun normalize(value: String): String {
        val decomposed = Normalizer.normalize(value.lowercase(), Normalizer.Form.NFKD)
        return decomposed
            .replace(featParens, "")
            .replace(featTail, "")
            .replace(marks, "")
            .replace(nonWord, "")
    }

    /**
     * Two tracks are known to be from DIFFERENT releases: both name an album and the albums differ
     * (after the same normalization titles use). A blank album on either side is never "different"
     * — we can't prove it, so such a pair is still allowed to match. Used to stop sync pairing a
     * song to a same-titled copy on another album (e.g. King of the Mischievous South Vol. 2 ↔ the
     * later King of the Mischievous South), which would otherwise bleed one release's loves/ratings
     * onto the other. Matches the desktop stream-love `sameAlbum` rule, kept release-scoped.
     */
    fun differentAlbum(a: String, b: String): Boolean {
        val x = normalize(a)
        val y = normalize(b)
        return x.isNotEmpty() && y.isNotEmpty() && x != y
    }

    /** Lower-cased individual artist names, split on the separators taggers use. */
    fun artistParts(value: String): Set<String> =
        value.split(artistSeparators)
            .map { normalize(it) }
            .filter { it.isNotEmpty() }
            .toSet()

    class Index(pcTracks: List<Candidate>) {
        private class Entry(val candidate: Candidate, val artists: Set<String>)

        // Each PC track is normalized once, not once per phone track.
        private val byTitle: Map<String, List<Entry>> = pcTracks.groupBy(
            { normalize(it.title) },
            { Entry(it, artistParts(it.artist) + artistParts(it.albumArtist)) },
        )

        /**
         * [album]: when several copies fit (a single and the same song on its album, often the same
         * length), the one on the same album is taken.
         */
        fun match(title: String, artist: String, albumArtist: String, durationMs: Long, album: String = "", strictAlbum: Boolean = false): Candidate? {
            val entries = byTitle[normalize(title)].orEmpty()
            if (entries.isEmpty()) return null
            val mine = artistParts(artist) + artistParts(albumArtist)
            val sameArtist = entries.filter { e ->
                val theirs = e.artists
                mine.isEmpty() || theirs.isEmpty() || mine.any { it in theirs } ||
                    mine.any { m -> theirs.any { t -> m.contains(t) || t.contains(m) } }
            }.map { it.candidate }
                // Sync pairing (strictAlbum): never pair across a KNOWN-different album, so a song's
                // love/rating stays on its own release. Blank album on either side still pairs.
                .filter { !strictAlbum || !differentAlbum(album, it.album) }
            if (sameArtist.isEmpty()) return null
            if (sameArtist.size == 1) return sameArtist[0].takeIf { durationOk(it.durationMs, durationMs) }
            val mineAlbum = normalize(album)
            return sameArtist
                .filter { durationOk(it.durationMs, durationMs) }
                .minWithOrNull(compareBy<Candidate>({ if (mineAlbum.isNotEmpty() && normalize(it.album) == mineAlbum) 0 else 1 }, { abs(it.durationMs - durationMs) }))
        }

        /** Every candidate that is this song, closest in length first (a song kept in several versions or copies). */
        fun matches(title: String, artist: String, albumArtist: String, durationMs: Long, album: String = "", strictAlbum: Boolean = false): List<Candidate> {
            val mine = artistParts(artist) + artistParts(albumArtist)
            return byTitle[normalize(title)].orEmpty().filter { e ->
                val theirs = e.artists
                mine.isEmpty() || theirs.isEmpty() || mine.any { it in theirs } ||
                    mine.any { m -> theirs.any { t -> m.contains(t) || t.contains(m) } }
            }.map { it.candidate }
                .filter { durationOk(it.durationMs, durationMs) }
                // Sync pairing (strictAlbum): drop copies on a KNOWN-different album (release-scoped).
                .filter { !strictAlbum || !differentAlbum(album, it.album) }
                .sortedBy { abs(it.durationMs - durationMs) }
        }

        private fun durationOk(pc: Long, phone: Long) =
            pc <= 0 || phone <= 0 || abs(pc - phone) <= DURATION_TOLERANCE_MS
    }
}
