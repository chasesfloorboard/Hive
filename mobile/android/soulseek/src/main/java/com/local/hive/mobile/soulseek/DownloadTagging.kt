package com.local.hive.mobile.soulseek

import org.jaudiotagger.tag.FieldKey

/**
 * What a finished download should be tagged with, given what the file already carries and what the user
 * actually picked (the album from Apple Music / Spotify).
 *
 * The problem this solves: a Soulseek file arrives with whoever-uploaded-it's tags — which are often a
 * DIFFERENT release of the same songs (e.g. a stranger's "Vol. 2" copy when the user asked for the deluxe
 * "King of the Mischievous South"). Filling only blank fields keeps the stranger's tags and quietly
 * mislabels the album.
 *
 * So the RELEASE identity — album, album artist, year, track number — is taken from the user's pick when
 * [authoritative] is true (an album/track they chose off a streaming service, whose recording the
 * downloader already matched by duration, so it IS the right song): the pick overwrites a stranger's tag.
 * The song's own title/artist stay as the file has them when present (a Soulseek file's title often carries
 * the featured artists); they're filled from the pick only when the file left them blank.
 *
 * Pure and side-effect-free: returns the FieldKey -> value pairs to SET on the tag, leaving out every field
 * that should keep its current value. [YouTubeFallback.cleanAndTagDownload] applies the result to the file.
 */
object DownloadTagging {
    data class Pick(
        val title: String = "",
        val artist: String = "",
        val album: String = "",
        val albumArtist: String = "",
        val year: String = "",
        val trackNumber: Int = 0,
    )

    fun plan(current: Map<FieldKey, String>, pick: Pick, authoritative: Boolean): Map<FieldKey, String> {
        val out = LinkedHashMap<FieldKey, String>()
        fun cur(k: FieldKey) = current[k]?.trim().orEmpty()
        // The song's own identity: keep what the file has (it may name featured artists); fill only when blank.
        fun fillIfBlank(k: FieldKey, v: String) { if (v.isNotBlank() && cur(k).isBlank()) out[k] = v.trim() }
        // The release identity: the user's pick wins when authoritative, overwriting a stranger's tag.
        fun release(k: FieldKey, v: String) {
            if (v.isBlank()) return
            if (authoritative) { if (cur(k) != v.trim()) out[k] = v.trim() } else if (cur(k).isBlank()) out[k] = v.trim()
        }
        fillIfBlank(FieldKey.TITLE, pick.title)
        fillIfBlank(FieldKey.ARTIST, pick.artist)
        release(FieldKey.ALBUM, pick.album)
        release(FieldKey.ALBUM_ARTIST, pick.albumArtist)
        release(FieldKey.YEAR, pick.year)
        if (pick.trackNumber > 0) release(FieldKey.TRACK, pick.trackNumber.toString())
        return out
    }

    /**
     * Should the chosen album's cover art replace what the file already carries? When the file has no art,
     * always (there is nothing to lose). When it does, only for an [authoritative] pick — the user asked for
     * THIS album, so its cover is the right one, not the uploader's stray or wrong-release art.
     */
    fun shouldWriteCover(fileHasCover: Boolean, haveNewCover: Boolean, authoritative: Boolean) =
        haveNewCover && (!fileHasCover || authoritative)
}
