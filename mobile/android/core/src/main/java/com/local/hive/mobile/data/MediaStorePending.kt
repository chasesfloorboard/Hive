package com.local.hive.mobile.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import java.io.File

/**
 * Makes sure a song Hive writes through MediaStore actually becomes visible.
 *
 * A file is written as a *pending* MediaStore item (IS_PENDING=1), the bytes are streamed in, then the flag
 * is cleared (IS_PENDING=0) to publish it. On some devices that clear silently fails to finalize the item:
 * the bytes are fully on disk but the row stays pending, which hides it from every query — so Hive's library
 * never sees the song (observed: hundreds of synced/downloaded files invisible, their rows stuck pending with
 * no date_modified). Re-scanning the finished file from disk is the reliable finalize, so [finalize] falls
 * back to a scan, and [recover] heals any that already slipped through.
 */
object MediaStorePending {

    /**
     * Publishes a just-written item: clears IS_PENDING, then rescans the file from disk as a reliable
     * finalize (a no-op when the clear already took). Call once, after the bytes are fully written and the
     * output stream is closed. Never throws.
     */
    fun finalize(context: Context, uri: Uri) {
        val resolver = context.contentResolver
        runCatching {
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        }
        val path = pathOf(resolver, uri) ?: return
        // Rescan from disk: the reliable finalize when clearing IS_PENDING alone doesn't publish the item.
        runCatching { MediaScannerConnection.scanFile(context, arrayOf(path), null, null) }
    }

    /**
     * Finds Hive's own audio files whose MediaStore entry is stuck pending (invisible though complete on
     * disk) and finalizes each by rescanning it. Safe to call repeatedly; returns how many it recovered.
     */
    fun recover(context: Context): Int {
        val resolver = context.contentResolver
        var recovered = 0
        for (volume in runCatching { MediaStore.getExternalVolumeNames(context) }.getOrDefault(emptySet())) {
            val collection = MediaStore.Audio.Media.getContentUri(volume)
            runCatching {
                queryOwnPending(resolver, collection).use { c ->
                    val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val dataCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                    val ownerCol = c.getColumnIndex(MediaStore.Audio.Media.OWNER_PACKAGE_NAME)
                    while (c.moveToNext()) {
                        val owner = if (ownerCol >= 0) c.getString(ownerCol) else null
                        val path = c.getString(dataCol) ?: continue
                        val file = File(path)
                        if (!shouldRecover(owner, context.packageName, file.isFile, file.length())) continue
                        val uri = ContentUris.withAppendedId(collection, c.getLong(idCol))
                        finalize(context, uri)
                        recovered++
                    }
                }
            }
        }
        return recovered
    }

    /**
     * Whether a stuck-pending row is ours to heal: owned by us (or ownership unknown, on API 29 where the
     * query can't pre-filter), and backed by a real, non-empty file on disk (so we never "finalize" a half
     * or missing download into the library). Pure, so it is unit-tested.
     */
    internal fun shouldRecover(owner: String?, myPackage: String, fileExists: Boolean, length: Long): Boolean =
        (owner == null || owner == myPackage) && fileExists && length > 0L

    /** The on-disk path of a MediaStore item, or null. */
    private fun pathOf(resolver: ContentResolver, uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()

    /** A cursor over our pending audio items — pending items are hidden unless explicitly included. */
    private fun queryOwnPending(resolver: ContentResolver, collection: Uri): android.database.Cursor {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.OWNER_PACKAGE_NAME,
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val args = Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_EXCLUDE)
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.Audio.Media.IS_PENDING} = 1")
            }
            resolver.query(collection, projection, args, null)
        } else {
            @Suppress("DEPRECATION")
            val includePending = MediaStore.setIncludePending(collection)
            resolver.query(includePending, projection, "${MediaStore.Audio.Media.IS_PENDING} = 1", null, null)
        } ?: throw java.io.IOException("MediaStore query for pending audio returned no cursor")
    }
}
