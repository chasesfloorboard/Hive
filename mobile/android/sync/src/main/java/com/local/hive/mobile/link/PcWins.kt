package com.local.hive.mobile.link

/**
 * The user's rule for an edit made on both sides before a sync: the PC wins. When a phone edit is queued, the
 * PC's value of that field at the time is noted (its "base"); at the next sync, if the PC's value has changed
 * since, the PC edited the same thing too, so the phone's edit of that field is dropped and the PC's version
 * comes to the phone. Edits of different fields (a cover on the phone, an album title on the PC) both stick.
 */
object PcWins {
    /** A PC song's value of a queued tag field ([PcEdits]' keys); null for a field the PC doesn't report (lyrics). */
    fun field(t: PcTrack, key: String): String? = when (key) {
        "title" -> t.title
        "artist" -> t.artist
        "album" -> t.album
        "albumArtist" -> t.albumArtist
        "genre" -> t.genre
        "year" -> t.year
        "track" -> t.track.takeIf { it > 0 }?.toString().orEmpty()
        "disk" -> t.disc.takeIf { it > 0 }?.toString().orEmpty()
        "startTime" -> t.startTime
        "endTime" -> t.endTime
        else -> null
    }

    /** The PC changed this value since the phone's edit was queued: the PC wins it. Unknown either way: the phone's stands. */
    fun pcChanged(base: String?, now: String?): Boolean = base != null && now != null && base.trim() != now.trim()

    /** The tag edits still to send: those whose field the PC hasn't changed since they were queued. */
    fun keep(tags: Map<String, String>, base: Map<String, String>, now: PcTrack?): Map<String, String> =
        if (now == null) tags else tags.filterKeys { key -> !pcChanged(base[key], field(now, key)) }
}
