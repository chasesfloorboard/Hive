package com.local.hive.mobile.soulseek

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * A permanent record of every file Soulseek saved: when, what it was, and the batch it came from (one tap of
 * Download: an album, a single, a playlist's songs, Favorites). Never trimmed, unlike the Downloads list,
 * which keeps only the last 30. It lives in the app's own files, so it's in the phone backup. With it a wrong
 * download can be undone exactly: a batch's own files, nothing else (Settings > Accounts > Download history).
 */
class DownloadLog(context: Context) {
    private val file = File(context.filesDir, "download-log.jsonl")

    @Serializable
    data class Entry(
        val batch: String,
        val batchLabel: String,
        val kind: String,
        val artist: String,
        val album: String,
        val title: String,
        val uri: String,
        val path: String,
        val at: Long,
    )

    data class Batch(val id: String, val label: String, val at: Long, val entries: List<Entry>)

    @Synchronized fun add(entry: Entry) {
        runCatching { file.appendText(json.encodeToString(Entry.serializer(), entry) + "\n") }
    }

    fun batches(): List<Batch> = group(entries())

    fun entries(): List<Entry> = runCatching {
        file.readLines().mapNotNull { line -> runCatching { json.decodeFromString(Entry.serializer(), line) }.getOrNull() }
    }.getOrDefault(emptyList())

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** One batch per tap of Download, newest first; its files in the order they came in. */
        fun group(entries: List<Entry>): List<Batch> =
            entries.groupBy { it.batch }.map { (id, list) ->
                Batch(id, list.first().batchLabel, list.maxOf { it.at }, list.sortedBy { it.at })
            }.sortedByDescending { it.at }

        /** A batch id for one tap of Download. */
        fun newBatch(): String = "b" + System.currentTimeMillis().toString(36) + (0..999).random()
    }
}
