package com.local.hive.mobile.ui

import android.content.Context
import android.net.Uri

/**
 * Android's "allow Hive to delete these?" request, made safely. createDeleteRequest throws when any of the
 * songs is no longer in Android's media library (deleted a moment ago, by the download clean-up or another
 * app, while Hive's list still showed it), and that crashed Hive when deleting a big selection. Songs already
 * gone are left out; if none are left, or Android refuses anyway, this returns null with the reason.
 */
object DeleteRequest {
    data class Ready(val sender: android.content.IntentSender, val count: Int)

    fun make(context: Context, uris: List<Uri>): Result<Ready?> = runCatching {
        val here = uris.distinct().filter { stillThere(context, it) }
        if (here.isEmpty()) null
        else Ready(android.provider.MediaStore.createDeleteRequest(context.contentResolver, here).intentSender, here.size)
    }

    private fun stillThere(context: Context, uri: Uri): Boolean = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() } == true
    }.getOrDefault(false)
}
