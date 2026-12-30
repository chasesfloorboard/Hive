package com.local.hive.mobile.wearlink

import java.security.MessageDigest

/**
 * The watch's cover cache: the phone sends full-quality covers for the current song and the next few in the
 * queue ahead of time, one DataItem each at [path] (synced in the background, open or not), and the watch keeps
 * them on its storage, fisheye done. A song's cover is found by [key] (its title and artist), so a skip shows a
 * sharp cover at once instead of waiting for a small one over Bluetooth.
 */
object WearCovers {
    const val PATH_PREFIX = "/hive/cover/"
    const val ART_KEY = "art"

    fun key(title: String, artist: String): String {
        val text = title.trim().lowercase() + "\u0000" + artist.trim().lowercase()
        return MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    fun path(key: String) = PATH_PREFIX + key

    /** The key in a cover DataItem's path, or null for any other path. */
    fun keyOf(path: String?): String? = path?.takeIf { it.startsWith(PATH_PREFIX) }?.removePrefix(PATH_PREFIX)?.takeIf { it.length == 40 }
}
