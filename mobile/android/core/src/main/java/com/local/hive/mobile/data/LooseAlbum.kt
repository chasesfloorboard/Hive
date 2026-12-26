package com.local.hive.mobile.data

/**
 * Decides when a song belongs to a "loose" collection rather than a real album.
 *
 * A loose collection is a folder of untagged songs that MediaStore lumps under a single
 * folder-named pseudo-album (its "album" is just the folder's own name, with no album-artist
 * tag). The shared album-art URI for such a pseudo-album would paint one neighbour's cover on
 * every song in it, so a loose song shows its OWN embedded picture instead.
 *
 * Pure and unit-tested; no personal folder names are baked in — the folder-named-pseudo-album
 * shape is detected generically from the song's own album / folder / album-artist.
 */
object LooseAlbum {
    /** The last path segment of a MediaStore RELATIVE_PATH (e.g. "Music/mixes/" -> "mixes"). */
    fun folderLeaf(folder: String?): String? =
        folder?.trim()?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() }

    /** No real album label at all: blank, or MediaStore's "<unknown>" placeholder. */
    fun isUnlabeled(album: String?): Boolean =
        album.isNullOrBlank() || album.trim().equals("<unknown>", ignoreCase = true)

    /**
     * A per-song test used on the player / now-playing side. The song is loose if it has no real
     * album, or its "album" is simply the name of the folder it sits in AND it carries no
     * album-artist tag — the fingerprint of an untagged song MediaStore filed under its folder.
     *
     * Safe to over-apply here: a real album's song caught by the folder-name rule then shows its
     * own embedded cover, which is the album cover anyway. (The album-art fetcher, which decides
     * whether a shared album cover exists at all, uses the stricter [isUnlabeled] so real albums
     * organised one-per-folder are never denied their cover.)
     */
    fun isLoose(album: String?, folder: String?, albumArtist: String?): Boolean {
        if (isUnlabeled(album)) return true
        val leaf = folderLeaf(folder) ?: return false
        return leaf.equals(album?.trim(), ignoreCase = true) && albumArtist.isNullOrBlank()
    }
}
