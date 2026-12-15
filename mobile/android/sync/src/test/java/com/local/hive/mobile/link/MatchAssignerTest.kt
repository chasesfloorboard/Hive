package com.local.hive.mobile.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchAssignerTest {
    private fun pc(id: String, title: String = "", artist: String = "", durationMs: Long = 200_000, size: Long = 0, file: String = "", albumArtist: String = "", album: String = "") =
        PcTrack(id = id, title = title, artist = artist, albumArtist = albumArtist, duration = durationMs, file = file, size = size, album = album)

    private fun phone(trackId: Long, title: String = "", artist: String = "", durationMs: Long = 200_000, size: Long = 0, fileName: String = "", albumArtist: String = "", album: String = "") =
        MatchAssigner.Phone(trackId, size, durationMs, fileName, title, artist, albumArtist, album)

    private fun assignMap(phone: List<MatchAssigner.Phone>, pc: List<PcTrack>) =
        MatchAssigner.assign(phone, pc).associate { it.trackId to it.pcId }

    @Test fun noPcTrackIsClaimedByTwoPhoneTracks() {
        // The real-world failure: several phone tracks all landed on one PC track ("Bugs Life"),
        // so their Loves mis-routed. Here two phone files would both match pcBugs by size.
        val pc = listOf(pc("bugs", title = "Bugs Life", durationMs = 200_000, size = 1_000))
        val result = MatchAssigner.assign(
            listOf(phone(1, size = 1_000, durationMs = 200_000), phone(2, size = 1_000, durationMs = 200_000)),
            pc,
        )
        assertEquals("only one phone track may claim the single PC track", 1, result.size)
        assertEquals(1, result.map { it.pcId }.distinct().size)
    }

    @Test fun duplicatePhoneFilesEachTakeTheirOwnPcCopy() {
        // Two real PC copies -> both phone copies match, one-to-one (never both onto the same copy).
        val pc = listOf(
            pc("copyA", title = "Song", durationMs = 200_000, size = 5_000),
            pc("copyB", title = "Song", durationMs = 200_000, size = 5_000),
        )
        val result = assignMap(listOf(phone(1, size = 5_000, durationMs = 200_000), phone(2, size = 5_000, durationMs = 200_000)), pc)
        assertEquals(2, result.size)
        assertEquals("each phone copy claims a different PC copy", 2, result.values.distinct().size)
    }

    @Test fun aByteMatchBeatsAFuzzyMatchForTheSamePcTrack() {
        // pX is the right file (by size) for p1; p2 would only fuzzy-match it by title. The size
        // match must win the claim so the weak match can't steal it.
        val pc = listOf(pc("pX", title = "Shared Title", artist = "A", durationMs = 100_000, size = 777))
        val result = assignMap(
            listOf(
                phone(1, title = "unrelated", artist = "zzz", durationMs = 100_000, size = 777),
                phone(2, title = "Shared Title", artist = "A", durationMs = 100_000, size = 0),
            ),
            pc,
        )
        assertEquals("pX", result[1])
        assertNull("the fuzzy competitor gets nothing, not a wrong claim", result[2])
    }

    @Test fun blankArtistFuzzyMatchesStillNeverCollide() {
        // Blank artists make TrackMatcher's artist-overlap pass; two same-titled phone tracks would
        // both fuzzy-match one PC track. Only one may claim it.
        val pc = listOf(pc("one", title = "Interlude", artist = "", durationMs = 60_000))
        val result = MatchAssigner.assign(
            listOf(phone(1, title = "Interlude", durationMs = 60_000), phone(2, title = "Interlude", durationMs = 60_000)),
            pc,
        )
        assertEquals(1, result.size)
    }

    @Test fun distinctTracksMatchTheirOwnPcTrack() {
        // Regression: ordinary one-to-one matching by size still pairs each track to the right song.
        val pc = listOf(
            pc("a", title = "Alpha", durationMs = 180_000, size = 100),
            pc("b", title = "Beta", durationMs = 240_000, size = 200),
        )
        val result = assignMap(
            listOf(
                phone(1, title = "Alpha", durationMs = 180_000, size = 100),
                phone(2, title = "Beta", durationMs = 240_000, size = 200),
            ),
            pc,
        )
        assertEquals("a", result[1])
        assertEquals("b", result[2])
    }

    @Test fun aDurationTieGoesToTheCopyOnTheSameRelease() {
        // "A song keeps its release": a re-rip (no byte/name match -> pass 3) of the single must pair to
        // the single on the PC, never the album copy, even when both are the same length.
        val pc = listOf(
            pc("single", title = "Music", artist = "underscores", durationMs = 180_000, album = "Music - Single"),
            pc("albumU", title = "Music", artist = "underscores", durationMs = 180_000, album = "U"),
        )
        assertEquals("single", assignMap(listOf(phone(1, title = "Music", artist = "underscores", durationMs = 180_000, album = "Music - Single")), pc)[1])
        assertEquals("albumU", assignMap(listOf(phone(2, title = "Music", artist = "underscores", durationMs = 180_000, album = "U")), pc)[2])
    }

    @Test fun amongEqualSizeCopiesTheClosestDurationWins() {
        // Two PC tracks share a byte size; the phone track must claim the one closest in length,
        // not whichever happens to come first in the PC list.
        val pc = listOf(
            pc("x", title = "S", durationMs = 200_000, size = 1_000),
            pc("y", title = "S", durationMs = 201_500, size = 1_000),
        )
        assertEquals("y", assignMap(listOf(phone(1, durationMs = 201_500, size = 1_000)), pc)[1])
    }

    @Test fun matchesByNameWhenSizeIsMissing() {
        val pc = listOf(pc("n", title = "X", durationMs = 200_000, file = "07 - Song.mp3"))
        val result = assignMap(listOf(phone(1, durationMs = 200_000, fileName = "07 - Song.mp3")), pc)
        assertEquals("n", result[1])
    }

    @Test fun unmatchablePhoneTrackIsLeftOut() {
        val result = MatchAssigner.assign(listOf(phone(1, title = "Nowhere", artist = "Nobody", size = 9)), listOf(pc("x", title = "Else", artist = "Other", size = 1)))
        assertTrue(result.isEmpty())
    }
}
