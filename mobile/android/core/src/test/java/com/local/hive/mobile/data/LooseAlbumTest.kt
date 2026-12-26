package com.local.hive.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LooseAlbumTest {

    @Test fun folderLeafIsTheLastPathSegment() {
        assertEquals("mixes", LooseAlbum.folderLeaf("Music/mixes/"))
        assertEquals("mixes", LooseAlbum.folderLeaf("Music/mixes"))
        assertEquals("Second Album", LooseAlbum.folderLeaf("Music/some folder/Some Artist/Second Album/"))
        assertEquals("mixes", LooseAlbum.folderLeaf("mixes"))
        assertEquals("Music", LooseAlbum.folderLeaf("Music/"))
        assertNull(LooseAlbum.folderLeaf(null))
        assertNull(LooseAlbum.folderLeaf(""))
        assertNull(LooseAlbum.folderLeaf("   "))
        assertNull(LooseAlbum.folderLeaf("/"))
    }

    @Test fun unlabelledAlbumsAreAlwaysLoose() {
        assertTrue(LooseAlbum.isUnlabeled(null))
        assertTrue(LooseAlbum.isUnlabeled(""))
        assertTrue(LooseAlbum.isUnlabeled("   "))
        assertTrue(LooseAlbum.isUnlabeled("<unknown>"))
        assertTrue(LooseAlbum.isUnlabeled("<UNKNOWN>"))
        assertFalse(LooseAlbum.isUnlabeled("Real Album"))
    }

    @Test fun anUntaggedSongFiledUnderItsFolderNameIsLoose() {
        // The hallmark case: MediaStore lumped untagged songs under a folder-named pseudo-album,
        // with no album-artist tag. These must show their own per-song art, not a shared cover.
        assertTrue(LooseAlbum.isLoose("some mixes folder", "Music/some mixes folder", null))
        assertTrue(LooseAlbum.isLoose("some mixes folder", "Music/some mixes folder/", ""))
        // Case-insensitive, and tolerant of surrounding whitespace.
        assertTrue(LooseAlbum.isLoose(" Some Mixes Folder ", "Music/some mixes folder", null))
    }

    @Test fun aRealAlbumWithAnAlbumArtistKeepsItsSharedCover() {
        // Folder named exactly after the album, but a real album-artist tag => a real album.
        assertFalse(LooseAlbum.isLoose("Night Drive", "Music/Aurora Band/Night Drive", "Aurora Band"))
        assertFalse(LooseAlbum.isLoose("Second Album", "Music/Some Artist/Second Album", "Some Artist"))
    }

    @Test fun aTaggedAlbumSittingInsideALooseFolderIsNotLoose() {
        // A properly-tagged album whose files happen to live in a grab-bag folder: its album name
        // differs from that folder's leaf, so it is never mistaken for the folder-named pseudo-album.
        assertFalse(LooseAlbum.isLoose("Tagged Record", "Music/some mixes folder", "Tagged Artist"))
        assertFalse(LooseAlbum.isLoose("Tagged Record", "Music/some mixes folder", ""))
    }

    @Test fun aSongWithNoFolderFallsBackToTheLabelTest() {
        // Without a folder we cannot detect the pseudo-album shape; only the label test applies.
        assertFalse(LooseAlbum.isLoose("Real Album", null, null))
        assertTrue(LooseAlbum.isLoose("<unknown>", null, null))
        assertTrue(LooseAlbum.isLoose("", null, null))
    }
}
