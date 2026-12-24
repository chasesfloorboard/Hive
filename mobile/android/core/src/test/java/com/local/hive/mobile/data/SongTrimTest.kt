package com.local.hive.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SongTrimTest {

    // ---- parseMs ----

    @Test fun blankIsZeroNotAnError() {
        assertEquals(0L, SongTrim.parseMs(""))
        assertEquals(0L, SongTrim.parseMs("   "))
        assertEquals(0L, SongTrim.parseMs(null))
    }

    @Test fun plainSecondsParse() {
        assertEquals(83_000L, SongTrim.parseMs("83"))
        assertEquals(83_500L, SongTrim.parseMs("83.5"))
    }

    @Test fun colonFormsParse() {
        assertEquals(83_000L, SongTrim.parseMs("1:23"))
        assertEquals(3_723_000L, SongTrim.parseMs("1:02:03"))
        assertEquals(90_250L, SongTrim.parseMs("1:30.25"))
    }

    @Test fun garbageIsNull() {
        assertNull(SongTrim.parseMs("abc"))
        assertNull(SongTrim.parseMs("1:2:3:4"))
        assertNull(SongTrim.parseMs("1::2"))
        assertNull(SongTrim.parseMs("-5"))
    }

    // ---- round-trip with the tag value ----

    @Test fun tagValueRoundTripsThroughParse() {
        for (ms in listOf(0L, 83_000L, 83_500L, 3_723_000L, 500L)) {
            val tag = SongTrim.tagValue(ms)
            if (ms <= 0L) assertEquals("", tag) else assertEquals(ms, SongTrim.parseMs(tag))
        }
    }

    @Test fun displayIsHumanReadable() {
        assertEquals("", SongTrim.display(0))
        assertEquals("1:23", SongTrim.display(83_000L))
        assertEquals("1:02:03", SongTrim.display(3_723_000L))
        assertEquals("0:05", SongTrim.display(5_000L))
    }

    // ---- validate (mirrors desktop messages) ----

    @Test fun validTrimPasses() {
        assertNull(SongTrim.validate("5", "1:40", durationMs = 200_000L))
        assertNull(SongTrim.validate("", "", durationMs = 200_000L))
        assertNull(SongTrim.validate("10", "", durationMs = 200_000L)) // start only
    }

    @Test fun malformedTimeRejected() {
        val e = SongTrim.validate("oops", "", 200_000L)
        assertEquals("Start/stop time must be seconds or m:ss / h:mm:ss.", e)
    }

    @Test fun stopBeforeStartRejected() {
        assertEquals("Stop time must be later than start time.", SongTrim.validate("1:40", "5", 200_000L))
        assertEquals("Stop time must be later than start time.", SongTrim.validate("30", "30", 200_000L))
    }

    @Test fun startPastEndRejected() {
        val e = SongTrim.validate("5:00", "", durationMs = 200_000L)
        assertEquals("Start time must be before the song ends (3:20).", e)
    }

    @Test fun stopPastEndRejected() {
        val e = SongTrim.validate("5", "4:00", durationMs = 200_000L)
        assertEquals("Stop time is past the end of the song (3:20).", e)
    }

    @Test fun aStopAHairPastTheEndIsTolerated() {
        // desktop allows end <= duration + 0.5s
        assertNull(SongTrim.validate("5", "3:20.3", durationMs = 200_000L))
    }

    @Test fun unknownDurationSkipsLengthChecks() {
        assertNull(SongTrim.validate("5:00", "9:00", durationMs = 0L))
    }

    // ---- normalize / from ----

    @Test fun noTrimIsNull() {
        assertNull(SongTrim.normalize(0, 0, 200_000L))
        assertNull(SongTrim.from("", "", 200_000L))
        assertNull(SongTrim.from("0", "", 200_000L))
    }

    @Test fun startOnlyTrim() {
        assertEquals(SongTrim.Trim(5_000L, 0L), SongTrim.from("5", "", 200_000L))
    }

    @Test fun startAndStopTrim() {
        assertEquals(SongTrim.Trim(5_000L, 100_000L), SongTrim.from("5", "1:40", 200_000L))
    }

    @Test fun aStopAtOrPastTheRealEndMeansNoStop() {
        // end == duration -> play to the natural end (endMs 0), not a redundant clip
        assertEquals(SongTrim.Trim(5_000L, 0L), SongTrim.normalize(5_000L, 200_000L, 200_000L))
        assertEquals(SongTrim.Trim(5_000L, 0L), SongTrim.normalize(5_000L, 250_000L, 200_000L))
    }

    @Test fun startIsClampedToTheSongLength() {
        assertEquals(190_000L, SongTrim.normalize(300_000L, 0L, 190_000L)!!.startMs)
    }

    @Test fun aStopThatIsNotAfterTheStartIsDropped() {
        assertEquals(SongTrim.Trim(10_000L, 0L), SongTrim.normalize(10_000L, 8_000L, 200_000L))
    }
}
