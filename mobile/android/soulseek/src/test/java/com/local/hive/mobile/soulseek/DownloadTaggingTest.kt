package com.local.hive.mobile.soulseek

import org.jaudiotagger.tag.FieldKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadTaggingTest {
    // What the user picked off Apple Music: the 2024 deluxe.
    private val pick = DownloadTagging.Pick(
        title = "HOT ONE", artist = "Denzel Curry, TiaCorine, A\$AP Ferg",
        album = "KING OF THE MISCHIEVOUS SOUTH", albumArtist = "Denzel Curry", year = "2024", trackNumber = 4,
    )
    // What a stranger's Soulseek copy arrived tagged as: a DIFFERENT release of the same song.
    private val strangers = mapOf(
        FieldKey.TITLE to "Hot One (feat. TiaCorine & A\$AP Ferg)", FieldKey.ARTIST to "Denzel Curry",
        FieldKey.ALBUM to "King Of The Mischievous South Vol. 2", FieldKey.ALBUM_ARTIST to "Denzel Curry",
        FieldKey.YEAR to "2024-07-19", FieldKey.TRACK to "4/15",
    )

    @Test fun authoritativeOverwritesAllTheStrangersTagsIncludingTitleAndArtist() {
        val plan = DownloadTagging.plan(strangers, pick, authoritative = true)
        // The release the user chose wins over the uploader's wrong one.
        assertEquals("KING OF THE MISCHIEVOUS SOUTH", plan[FieldKey.ALBUM])
        assertEquals("2024", plan[FieldKey.YEAR])
        assertEquals("4", plan[FieldKey.TRACK])
        // The chosen release's own title/artist now win too, so the download reads the same as the streaming
        // album (and a streamed Like, keyed by artist+title, lands on the file).
        assertEquals(pick.title, plan[FieldKey.TITLE])
        assertEquals(pick.artist, plan[FieldKey.ARTIST])
    }

    @Test fun aBlankPickTitleOrArtistKeepsTheFiles() {
        // Authoritative, but the pick names no title/artist for this track: keep what the file carries.
        val partial = DownloadTagging.Pick(album = "KING OF THE MISCHIEVOUS SOUTH", year = "2024", trackNumber = 4)
        val plan = DownloadTagging.plan(strangers, partial, authoritative = true)
        assertNull("blank pick title never erases the file's", plan[FieldKey.TITLE])
        assertNull("blank pick artist never erases the file's", plan[FieldKey.ARTIST])
        assertEquals("KING OF THE MISCHIEVOUS SOUTH", plan[FieldKey.ALBUM])
    }

    @Test fun nonAuthoritativeOnlyFillsBlanks() {
        val plan = DownloadTagging.plan(strangers, pick, authoritative = false)
        // A non-authoritative pass must never clobber a tag the file already has.
        assertTrue("nothing overwritten when not authoritative", plan.isEmpty())
    }

    @Test fun fillsBlankFieldsEvenWhenNotAuthoritative() {
        val bare = mapOf(FieldKey.TITLE to "", FieldKey.ARTIST to "", FieldKey.ALBUM to "", FieldKey.YEAR to "", FieldKey.TRACK to "")
        val plan = DownloadTagging.plan(bare, pick, authoritative = false)
        assertEquals("HOT ONE", plan[FieldKey.TITLE])
        assertEquals("KING OF THE MISCHIEVOUS SOUTH", plan[FieldKey.ALBUM])
        assertEquals("4", plan[FieldKey.TRACK])
    }

    @Test fun authoritativeDoesNotRewriteAFieldThatAlreadyMatches() {
        val already = strangers.toMutableMap().apply { put(FieldKey.ALBUM, "KING OF THE MISCHIEVOUS SOUTH"); put(FieldKey.YEAR, "2024") }
        val plan = DownloadTagging.plan(already, pick, authoritative = true)
        assertFalse("no redundant album write", plan.containsKey(FieldKey.ALBUM))
        assertFalse("no redundant year write", plan.containsKey(FieldKey.YEAR))
        assertEquals("but the wrong track number is still corrected", "4", plan[FieldKey.TRACK])
    }

    @Test fun blankPickValuesNeverEraseExistingTags() {
        val emptyPick = DownloadTagging.Pick(album = "", year = "", trackNumber = 0)
        val plan = DownloadTagging.plan(strangers, emptyPick, authoritative = true)
        assertTrue("an empty pick writes nothing", plan.isEmpty())
    }

    @Test fun coverReplacedOnlyWhenAuthoritativeOrFileHasNone() {
        // No existing art: always take the chosen cover.
        assertTrue(DownloadTagging.shouldWriteCover(fileHasCover = false, haveNewCover = true, authoritative = false))
        // Existing art + authoritative: the chosen album's cover replaces it.
        assertTrue(DownloadTagging.shouldWriteCover(fileHasCover = true, haveNewCover = true, authoritative = true))
        // Existing art + not authoritative: leave the file's cover alone.
        assertFalse(DownloadTagging.shouldWriteCover(fileHasCover = true, haveNewCover = true, authoritative = false))
        // No cover to write: never touch artwork.
        assertFalse(DownloadTagging.shouldWriteCover(fileHasCover = false, haveNewCover = false, authoritative = true))
    }
}
