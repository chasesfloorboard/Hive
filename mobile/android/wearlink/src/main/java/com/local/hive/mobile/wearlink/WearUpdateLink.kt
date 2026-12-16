package com.local.hive.mobile.wearlink

/**
 * The phone keeps Hive on the watch up to date: the watch says which version it runs (a DataItem at
 * [VERSION_PATH], written each time Hive opens there); when GitHub has a newer watch build, the phone
 * downloads it and sends it over a channel at [apkPath], which names the version, size and SHA-256 so the
 * watch can check what arrived before installing it.
 */
object WearUpdateLink {
    const val VERSION_PATH = "/hive/wear/version"
    const val VERSION_KEY = "code"
    const val APK_PATH_PREFIX = "/hive/wear/apk/"
    /** Don't send the same build again sooner than this (the watch may be installing it, or the user hasn't confirmed). */
    const val RETRY_MS = 30 * 60_000L

    data class Apk(val code: Long, val size: Long, val sha256: String)

    fun apkPath(apk: Apk) = "$APK_PATH_PREFIX${apk.code}/${apk.size}/${apk.sha256}"

    fun parseApkPath(path: String): Apk? {
        if (!path.startsWith(APK_PATH_PREFIX)) return null
        val parts = path.removePrefix(APK_PATH_PREFIX).split('/')
        if (parts.size != 3) return null
        val code = parts[0].toLongOrNull() ?: return null
        val size = parts[1].toLongOrNull() ?: return null
        val sha = parts[2].lowercase().takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } } ?: return null
        return if (code > 0 && size > 0) Apk(code, size, sha) else null
    }

    /** Whether the phone should send [latest] to a watch running [watchCode]. */
    fun shouldSend(watchCode: Long, latest: Long, lastSent: Long, lastSentAt: Long, now: Long): Boolean =
        latest > watchCode && (lastSent != latest || now - lastSentAt >= RETRY_MS)
}
