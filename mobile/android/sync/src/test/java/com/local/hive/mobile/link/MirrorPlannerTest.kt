package com.local.hive.mobile.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrorPlannerTest {
    private fun f(size: Long, modified: Long) = FileStat(size, modified)
    private fun plan(phone: Map<String, FileStat>, pc: Map<String, FileStat>, ledger: Map<String, Agreed> = emptyMap(), left: Set<String> = emptySet(), unreadable: List<String> = emptyList()) =
        MirrorPlanner.plan(phone, pc, ledger, left, unreadable)

    @Test fun aPcFolderThatCouldNotBeReadIsNeitherDeletedNorCopied() {
        val was = mapOf("Locked/a.mp3" to Agreed(f(10, 1), f(10, 1)), "Open/b.mp3" to Agreed(f(20, 1), f(20, 1)))
        // The PC listed nothing under Locked (it couldn't read it): its song isn't gone from the PC.
        val p = plan(mapOf("Locked/a.mp3" to f(10, 1), "Locked/new.mp3" to f(5, 1), "Open/b.mp3" to f(20, 1)), mapOf("Open/b.mp3" to f(20, 1)), was, unreadable = listOf("Locked"))
        assertTrue(p.goneFromPc.isEmpty() && p.toPc.isEmpty() && p.toPhone.isEmpty())
        // Without the PC saying so, it would have read as a deletion.
        assertEquals(listOf("Locked/a.mp3"), plan(mapOf("Locked/a.mp3" to f(10, 1), "Open/b.mp3" to f(20, 1)), mapOf("Open/b.mp3" to f(20, 1)), was).goneFromPc)
        // "Locked" covers what's inside it, not "Locked Out".
        assertTrue(MirrorPlanner.under("locked/a.mp3", listOf("Locked")) && !MirrorPlanner.under("locked out/a.mp3", listOf("Locked")))
    }

    @Test fun pathsThatWouldLeaveTheMusicFolderAreNeverActedOn() {
        val p = plan(emptyMap(), mapOf("../Download/x.apk" to f(5, 1), "/etc/x" to f(5, 1), "A/./b.mp3" to f(5, 1), "A//b.mp3" to f(5, 1), "ok/song.mp3" to f(5, 1)))
        assertEquals(listOf("ok/song.mp3"), p.toPhone)
        for (bad in listOf("..", "a/../b", "", "a\\b", "/abs")) assertTrue(bad, !MirrorPlanner.safe(bad))
        assertTrue(MirrorPlanner.safe("Artist/Album/01 Song.flac"))
        assertTrue(MirrorPlanner.safe("...And So It Was.mp3"))
    }

    @Test fun aSongRenamedOnThePcIsRenamedOnThePhoneNotDeletedAndCopied() {
        val was = mapOf("Old Artist/Song.flac" to Agreed(f(900, 50_000), f(900, 70_000)))
        val p = plan(mapOf("Old Artist/Song.flac" to f(900, 50_000)), mapOf("New Artist/Album/01 Song.flac" to f(900, 70_000)), was)
        assertEquals(mapOf("Old Artist/Song.flac" to "New Artist/Album/01 Song.flac"), p.renames)
        assertTrue(p.goneFromPc.isEmpty() && p.toPhone.isEmpty())
        // A new file that only looks alike (another modified time) is a deletion and a new song, as before.
        val other = plan(mapOf("Old Artist/Song.flac" to f(900, 50_000)), mapOf("Other.flac" to f(900, 99_000)), was)
        assertTrue(other.renames.isEmpty())
        assertEquals(listOf("Old Artist/Song.flac"), other.goneFromPc)
        // The phone's copy changed since: not a plain rename, so nothing is guessed.
        assertTrue(plan(mapOf("Old Artist/Song.flac" to f(950, 60_000)), mapOf("New/Song.flac" to f(900, 70_000)), was).renames.isEmpty())
    }

    @Test fun meetingFirstTheSameSizeIsTakenAsTheSameFile() {
        val p = plan(mapOf("A/song.mp3" to f(100, 5)), mapOf("A/song.mp3" to f(100, 9)))
        assertTrue(p.toPhone.isEmpty() && p.toPc.isEmpty())
        assertEquals(Agreed(f(100, 5), f(100, 9)), p.agreed["A/song.mp3"])
    }

    @Test fun meetingFirstDifferentTheNewerWinsAndALosingPhoneCopyIsKept() {
        val pcNewer = plan(mapOf("s.mp3" to f(100, 5)), mapOf("s.mp3" to f(120, 9)))
        assertEquals(listOf("s.mp3"), pcNewer.toPhone)
        assertTrue("s.mp3" in pcNewer.keepPhoneFirst)
        val phoneNewer = plan(mapOf("s.mp3" to f(100, 9)), mapOf("s.mp3" to f(120, 5)))
        assertEquals(listOf("s.mp3"), phoneNewer.toPc)
    }

    @Test fun theSideThatChangedSinceTheyAgreedIsCopiedEvenAtTheSameSize() {
        val was = mapOf("s.mp3" to Agreed(f(100, 5_000), f(100, 5_000)))
        // A play count going from 1 to 2 changes no size: the modified time tells.
        val pcChanged = plan(mapOf("s.mp3" to f(100, 5_000)), mapOf("s.mp3" to f(100, 80_000)), was)
        assertEquals(listOf("s.mp3"), pcChanged.toPhone)
        assertTrue(pcChanged.keepPhoneFirst.isEmpty())
        val phoneChanged = plan(mapOf("s.mp3" to f(130, 80_000)), mapOf("s.mp3" to f(100, 5_000)), was)
        assertEquals(listOf("s.mp3"), phoneChanged.toPc)
        val neither = plan(mapOf("s.mp3" to f(100, 5_000)), mapOf("s.mp3" to f(100, 5_000)), was)
        assertTrue(neither.toPhone.isEmpty() && neither.toPc.isEmpty())
    }

    @Test fun bothChangedTheNewerWins() {
        val was = mapOf("s.mp3" to Agreed(f(100, 5), f(100, 5)))
        val p = plan(mapOf("s.mp3" to f(110, 20)), mapOf("s.mp3" to f(120, 10)), was)
        assertEquals(listOf("s.mp3"), p.toPc)
        val q = plan(mapOf("s.mp3" to f(110, 10)), mapOf("s.mp3" to f(120, 20)), was)
        assertEquals(listOf("s.mp3"), q.toPhone)
        assertTrue("s.mp3" in q.keepPhoneFirst)
    }

    @Test fun newFilesAreCopiedButFilesGoneFromOneSideAreOnlyAskedAbout() {
        val was = mapOf("old.mp3" to Agreed(f(1, 1), f(1, 1)), "gone.mp3" to Agreed(f(2, 2), f(2, 2)))
        val p = plan(
            phone = mapOf("new on phone.flac" to f(3, 3), "gone.mp3" to f(2, 2)),
            pc = mapOf("new on pc.txt" to f(4, 4), "old.mp3" to f(1, 1)),
            ledger = was,
        )
        assertEquals(listOf("new on pc.txt"), p.toPhone)
        assertEquals(listOf("new on phone.flac"), p.toPc)
        assertEquals(listOf("old.mp3"), p.goneFromPhone)
        assertEquals(listOf("gone.mp3"), p.goneFromPc)
        assertEquals(3L, p.bytesToPc)
        assertEquals(4L, p.bytesToPhone)
    }

    @Test fun filesTheUserLeftOnOneSideStayThere() {
        val p = plan(mapOf("Kept/x.mp3" to f(1, 1)), emptyMap(), mapOf("kept/X.mp3" to Agreed(f(1, 1), f(1, 1))), left = setOf("kept/x.mp3"))
        assertTrue(p.goneFromPc.isEmpty() && p.toPc.isEmpty())
    }

    @Test fun letterCaseDoesNotMakeTwoFiles() {
        val p = plan(mapOf("artist/song.mp3" to f(100, 1)), mapOf("Artist/Song.mp3" to f(100, 2)))
        assertTrue(p.toPhone.isEmpty() && p.toPc.isEmpty())
        assertEquals(setOf("Artist/Song.mp3"), p.agreed.keys)
    }

    @Test fun songsNamedWithALeadingDotAreUnhiddenOnThePhoneOnly() {
        assertEquals("A/_..And So It Was.mp3", MirrorPlanner.phonePath("A/...And So It Was.mp3"))
        assertEquals("_Exe.mp3", MirrorPlanner.phonePath(".Exe.mp3"))
        // Not songs: Android's own marker files keep their names.
        assertEquals("Soulseek/.nomedia", MirrorPlanner.phonePath("Soulseek/.nomedia"))
        val pcKeys = setOf("a/...and so it was.mp3", ".exe.mp3", "_.mp3", ". . . ..mp3")
        assertEquals("A/...And So It Was.mp3", MirrorPlanner.pcPath("A/_..And So It Was.mp3", pcKeys))
        assertEquals(".Exe.mp3", MirrorPlanner.pcPath("_Exe.mp3", pcKeys))
        assertEquals(". . . ..mp3", MirrorPlanner.pcPath("_ . . ..mp3", pcKeys))
        // A song really called "_.mp3" is itself, and "_notes.txt" isn't a song.
        assertEquals("_.mp3", MirrorPlanner.pcPath("_.mp3", pcKeys))
        assertEquals("_notes.txt", MirrorPlanner.pcPath("_notes.txt", pcKeys))
        val p = plan(mapOf("_Exe.mp3" to f(5, 1), "_.mp3" to f(6, 1)), mapOf(".Exe.mp3" to f(5, 1), "_.mp3" to f(6, 1)))
        assertTrue(p.toPhone.isEmpty() && p.toPc.isEmpty())
        assertEquals(setOf(".Exe.mp3", "_.mp3"), p.agreed.keys)
    }

    @Test fun anSdCardRoundingTheTimeIsNoChange() {
        // The PC said 21:03:06.870; the card keeps 21:03:06.000.
        val was = mapOf("s.mp3" to Agreed(f(100, 1_793_246_586_870), f(100, 1_793_246_586_870)))
        val p = plan(mapOf("s.mp3" to f(100, 1_793_246_586_000)), mapOf("s.mp3" to f(100, 1_793_246_586_870)), was)
        assertTrue(p.toPhone.isEmpty() && p.toPc.isEmpty())
    }

    @Test fun aFileAlreadyOnThePhoneInAnotherFolderIsMovedNotCopied() {
        // Song sync filed the PC's song as Artist/Album/ before the mirror took over.
        val p = plan(
            phone = mapOf("Artist A/First Album/01 Opening.mp3" to f(500, 1), "Phone Song.mp3" to f(70, 1)),
            pc = mapOf("Artist A - Albums/01 Opening.mp3" to f(500, 9), "Other.mp3" to f(70, 9)),
        )
        assertEquals("Artist A - Albums/01 Opening.mp3", p.moves["Artist A/First Album/01 Opening.mp3"])
        assertTrue("Artist A - Albums/01 Opening.mp3" in p.agreed)
        // Another name, but the only unmatched file of that type and size on each side: the same file.
        assertEquals("Other.mp3", p.moves["Phone Song.mp3"])
        // With two of that size on a side, nothing is guessed: copied, not moved.
        val two = plan(mapOf("A.mp3" to f(70, 1), "B.mp3" to f(70, 1)), mapOf("C.mp3" to f(70, 9)))
        assertTrue(two.moves.isEmpty())
        assertEquals(listOf("C.mp3"), two.toPhone)
        // Once on both sides (in the ledger), nothing is ever moved.
        val was = mapOf("Artist A - Albums/01 Opening.mp3" to Agreed(f(500, 9), f(500, 9)))
        assertTrue(plan(mapOf("Elsewhere/01 Opening.mp3" to f(500, 1)), mapOf("Artist A - Albums/01 Opening.mp3" to f(500, 9)), was).moves.isEmpty())
    }

    @Test fun aHalfFileLeftByAStoppedCopyGoesButOneStillBeingWrittenStays() {
        val root = kotlin.io.path.createTempDirectory("mirror").toFile()
        try {
            java.io.File(root, "A").mkdirs()
            val song = java.io.File(root, "A/song.mp3").apply { writeBytes(ByteArray(10)) }
            val stale = java.io.File(root, "A/.old.mp3.hive-mirror-part").apply { writeBytes(ByteArray(5)); setLastModified(System.currentTimeMillis() - 10 * 60_000L) }
            val fresh = java.io.File(root, "A/.new.mp3.hive-mirror-part").apply { writeBytes(ByteArray(5)) }
            val files = FileMirror.phoneFiles(root)
            assertEquals(setOf("A/song.mp3"), files.keys)
            assertTrue("a song stays", song.exists())
            assertTrue("a half file from a stopped copy goes", !stale.exists())
            assertTrue("a half file being written stays", fresh.exists())
        } finally { root.deleteRecursively() }
    }

    @Test fun phoneFilesWalkSkipsExcludedFoldersAndPreservesRelativePaths() {
        val root = kotlin.io.path.createTempDirectory("mirror-walk").toFile()
        try {
            java.io.File(root, "Artist/Album").mkdirs()
            java.io.File(root, FileMirror.DELETED_FOLDER).mkdirs()
            java.io.File(root, "Soulseek Incomplete").mkdirs()
            java.io.File(root, ".thumbnails").mkdirs()
            java.io.File(root, "root-song.mp3").writeBytes(ByteArray(123))
            java.io.File(root, "Artist/Album/track.flac").writeBytes(ByteArray(456))
            java.io.File(root, "${FileMirror.DELETED_FOLDER}/deleted.mp3").writeBytes(ByteArray(99))
            java.io.File(root, "Soulseek Incomplete/partial.mp3").writeBytes(ByteArray(99))
            java.io.File(root, ".thumbnails/thumb.jpg").writeBytes(ByteArray(99))
            java.io.File(root, ".pending-123-song.mp3").writeBytes(ByteArray(99))
            val files = FileMirror.phoneFiles(root)
            assertEquals(setOf("root-song.mp3", "Artist/Album/track.flac"), files.keys)
            assertEquals(123L, files.getValue("root-song.mp3").size)
            assertEquals(456L, files.getValue("Artist/Album/track.flac").size)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun thePhoneWinsPassDeletesACleanupButNotAnUnreadMusicFolder() {
        // The download cleanup: hundreds of singles gone out of thousands shared -- deleted on the PC.
        org.junit.Assert.assertTrue(MirrorPlanner.phoneWinsSafe(gone = 600, agreed = 6_000))
        // A handful is always fine.
        org.junit.Assert.assertTrue(MirrorPlanner.phoneWinsSafe(gone = 30, agreed = 10))
        // Most of the library "gone" at once is a folder that didn't read: never deleted unasked.
        org.junit.Assert.assertFalse(MirrorPlanner.phoneWinsSafe(gone = 6_000, agreed = 100))
        org.junit.Assert.assertFalse(MirrorPlanner.phoneWinsSafe(gone = 3_000, agreed = 3_000))
    }

    @Test
    fun theOneTimeExactMirrorMakesThePcACopyOfThePhone() {
        val plan = MirrorPlan(
            toPhone = listOf("PC only/new.flac", "Both/changed on pc.flac"),
            toPc = listOf("Phone/new.flac"),
            keepPhoneFirst = setOf("Both/changed on pc.flac"),
            goneFromPc = listOf("Deleted on pc/still on phone.flac"),
            goneFromPhone = listOf("Deleted on phone/single.flac"),
            agreed = emptyMap(),
        )
        val phone = listOf("Both/changed on pc.flac", "Phone/new.flac", "Deleted on pc/still on phone.flac")
        val (mirrored, pcOnly) = MirrorPlanner.phoneWins(plan, phone)
        // Only on the PC: deleted there, not copied to the phone.
        assertEquals(listOf("PC only/new.flac"), pcOnly)
        assertEquals(emptyList<String>(), mirrored.toPhone)
        // On the phone but not (or no longer) on the PC: copied up, never deleted from the phone.
        assertEquals(setOf("Phone/new.flac", "Deleted on pc/still on phone.flac"), mirrored.toPc.toSet())
        assertEquals(emptyList<String>(), mirrored.goneFromPc)
        // Deleted on the phone: still there for the caller to delete on the PC.
        assertEquals(listOf("Deleted on phone/single.flac"), mirrored.goneFromPhone)
    }
}
