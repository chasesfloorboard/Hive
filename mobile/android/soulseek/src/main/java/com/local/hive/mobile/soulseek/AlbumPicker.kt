package com.local.hive.mobile.soulseek

import com.local.hive.mobile.data.hasCleanKeywords
import com.local.hive.mobile.data.hasCompilationKeywords
import com.local.hive.mobile.data.hasDerivativeKeywords
import com.local.hive.mobile.data.hasExplicitKeywords
import com.local.hive.mobile.data.isCleanMismatch
import com.local.hive.mobile.data.isDerivativeMismatch
import com.local.hive.mobile.data.maskedTitleRegex
import com.local.hive.mobile.data.wantsCleanEdit
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.ln

/** A song to find: its title and length (0 when unknown). */
data class WantedTrack(val title: String, val durationMs: Long = 0)

/** Which files to prefer when an album is shared in several formats. */
enum class Quality { Lossless, Mp3 }

/** One peer's folder that holds the album (or song): which of its files is which wanted track. */
data class Pick(val user: String, val folder: String, val files: Map<Int, SharedFile>, val score: Double, val freeSlot: Boolean, val format: String)

/**
 * Picks where to download an album from, out of everyone's search results:
 * each peer's album folder (CD1/CD2 subfolders counted together, one format
 * at a time), matched against the album's tracklist by title and length.
 * Folders missing much of the album are left out; the rest are ranked by how
 * much of it they have, the format, and how soon the peer can send.
 */
object AlbumPicker {
    private val audio = setOf("flac", "mp3", "m4a", "aac", "ogg", "opus", "wav", "aiff", "aif", "alac")
    private val disc = Regex("""^(cd|disc|disk)\s*\d+.*$""", RegexOption.IGNORE_CASE)
    private val leadingNumber = Regex("""^\s*(\d{1,3}[\s._-]+|\d-\d{1,2}[\s._-]+|[a-d]\d{1,2}[\s._-]+)""", RegexOption.IGNORE_CASE)
    private val featuring = Regex("""[(\[](feat\.?|ft\.?|with)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)

    fun norm(v: String) = Normalizer.normalize(v.lowercase(), Normalizer.Form.NFKD)
        .replace(Regex("[̀-ͯ]"), "").replace(featuring, " ").replace(Regex("[^a-z0-9]+"), "")

    /** A file's song title as its name gives it: no extension, track number or artist prefix. */
    fun titleOf(fileName: String, artist: String): String {
        var t = fileName.substringBeforeLast('.')
        t = t.replace(leadingNumber, "")
        val a = norm(artist)
        val dash = Regex("""\s[-–]\s""").find(t)
        if (dash != null && a.isNotEmpty() && norm(t.substring(0, dash.range.first)).let { it.contains(a) || a.contains(it) && it.length >= 3 }) t = t.substring(dash.range.last + 1)
        return t.replace(leadingNumber, "")
    }

    /** How far a folder that is the song's own album is lifted above every other folder (format, speed, free slot). */
    private const val ALBUM_MATCH_BONUS = 500.0

    /** Does a folder named (or pathed) [folderAlbum] hold the specific [album] the song was picked off? */
    fun albumMatches(folderAlbum: String, album: String): Boolean {
        val a = norm(album)
        if (a.length < 3) return false
        val f = norm(folderAlbum)
        return f.isNotEmpty() && (f == a || f.contains(a) || (a.contains(f) && f.length >= 4))
    }

    fun candidates(artist: String, wanted: List<WantedTrack>, results: List<SearchResult>, quality: Quality = Quality.Lossless, album: String = ""): List<Pick> {
        if (wanted.isEmpty()) return emptyList()
        val single = wanted.size == 1
        val wantedDerivative = hasDerivativeKeywords(album) || wanted.any { hasDerivativeKeywords(it.title) } || hasDerivativeKeywords(artist)
        // Only a deliberate "(Clean)"/"radio edit" in the wanted release turns off clean-rejection — a
        // symbol-masked title ("Rich N****z") in the user's own library entry must NOT (see [wantsCleanEdit]),
        // or the whole album silently accepts censored copies.
        val wantedClean = wantsCleanEdit(album) || wanted.any { wantsCleanEdit(it.title) } || wantsCleanEdit(artist)
        // The song has a proper album of its own (and the user isn't deliberately downloading a compilation):
        // prefer the folder that IS that album, and keep compilations as a last resort — a song keeps its release.
        val albumKnown = album.isNotBlank() && !hasCompilationKeywords(album)
        val picks = mutableListOf<Pick>()
        val compPicks = mutableListOf<Pick>()
        for (r in results) {
            val groups = r.files.filter { it.extension in audio }.groupBy { f ->
                val folder = f.folder
                val folderAlbum = if (disc.matches(folder.substringAfterLast('\\'))) folder.substringBeforeLast('\\', folder) else folder
                folderAlbum to formatOf(f)
            }
            for ((key, files) in groups) {
                val albumLeaf = key.first.substringAfterLast('\\')
                val folderText = key.first.replace('\\', ' ')
                if (!wantedDerivative && (hasDerivativeKeywords(albumLeaf) || hasDerivativeKeywords(folderText))) continue
                if (!wantedClean && (hasCleanKeywords(albumLeaf) || hasCleanKeywords(folderText))) continue
                val matched = match(artist, wanted, files, wantedDerivative, wantedClean)
                val coverage = matched.size.toDouble() / wanted.size
                if (single && matched.isEmpty()) continue
                if (!single && (coverage < 0.75 || matched.size < minOf(wanted.size, 2))) continue
                // Prefer the explicit cut: a release tagged (Explicit)/[E] is nudged above an unmarked one
                // (clean copies are already turned away above, as the user's rule requires).
                val explicit = hasExplicitKeywords(albumLeaf) || hasExplicitKeywords(folderText) || matched.values.any { hasExplicitKeywords(it.name) }
                // Is this the song's own album, or a compilation it merely also appears on? (Only when the
                // song has a proper album of its own — see [albumKnown].)
                val matchesAlbum = albumKnown && albumMatches(folderText, album)
                val isComp = albumKnown && !matchesAlbum && (hasCompilationKeywords(albumLeaf) || hasCompilationKeywords(folderText))
                val score = coverage * 100 + formatScore(key.second, quality) +
                    (if (r.freeSlot) 25 else 0) + (ln(1.0 + r.speed / 1024.0) * 1.2).coerceAtMost(12.0) - (r.queue.coerceAtMost(50) / 5.0) -
                    // A whole discography shared as one folder is slower to sift and often mislabelled.
                    (if (!single && files.size > wanted.size * 3) 10 else 0) +
                    (if (explicit) 8 else 0) +
                    (if (matchesAlbum) ALBUM_MATCH_BONUS else 0.0)
                val pick = Pick(r.user, key.first, matched, score, r.freeSlot, key.second)
                if (isComp) compPicks += pick else picks += pick
            }
        }
        // A song keeps its release: fall back to a compilation only when no proper release is being shared.
        return (if (picks.isNotEmpty()) picks else compPicks).sortedByDescending { it.score }
    }

    private fun formatOf(f: SharedFile): String = when (f.extension) {
        "flac", "wav", "aiff", "aif" -> if (f.bitDepth > 16) "lossless-hi" else "lossless"
        // ALAC is lossless like FLAC but needs a decoder many Android devices don't ship (a Pixel has none),
        // so it is kept as a genuine last resort — never chosen over a playable FLAC/MP3/AAC, only when a
        // track is shared in no other format. FLAC is the equivalent lossless that plays everywhere.
        "alac" -> "lossless-alac"
        "mp3" -> when { f.bitrate >= 315 && !f.vbr -> "mp3-320"; f.bitrate >= 220 -> "mp3-v0"; f.bitrate >= 190 -> "mp3-256"; f.bitrate == 0 -> "mp3"; else -> "mp3-low" }
        "m4a", "aac" -> if (f.bitrate in 1..200) "aac-low" else "aac"
        else -> "other"
    }

    private fun formatScore(format: String, quality: Quality) = when (quality) {
        // "lossless-alac" sits far below every playable format (−40) so a fast, free ALAC folder still loses
        // to a slow, queued FLAC/MP3 — the ~47-point availability swing (free slot + speed − queue) can't lift
        // it past one. Coverage (×100) still keeps a sole-ALAC folder a valid pick when nothing else is shared.
        Quality.Lossless -> when (format) { "lossless" -> 30; "lossless-hi" -> 27; "mp3-320" -> 22; "mp3-v0" -> 20; "aac" -> 16; "mp3-256" -> 15; "mp3" -> 10; "lossless-alac" -> -40; else -> 0 }
        // MP3 chosen: a good MP3 always beats FLAC, however fast its sharer; FLAC only when nobody has the MP3.
        Quality.Mp3 -> when (format) { "mp3-320" -> 30; "mp3-v0" -> 28; "mp3-256" -> 22; "mp3" -> 12; "aac" -> 8; "lossless" -> -60; "lossless-hi" -> -65; "lossless-alac" -> -68; else -> -70 }
    }

    /** Which file is which wanted track: by title (and length when both are known), else, for a folder of exactly the album, in order by length. */
    fun match(artist: String, wanted: List<WantedTrack>, files: List<SharedFile>, wantedDerivative: Boolean = false, wantedClean: Boolean = false): Map<Int, SharedFile> {
        val names = files.map { norm(titleOf(it.name, artist)) }
        val used = BooleanArray(files.size)
        val out = HashMap<Int, SharedFile>()
        fun lengthOk(w: WantedTrack, f: SharedFile) = w.durationMs <= 0 || f.lengthSec <= 0 || abs(w.durationMs / 1000.0 - f.lengthSec) <= 4.0
        wanted.forEachIndexed { i, w ->
            val t = norm(w.title)
            if (t.isEmpty()) return@forEachIndexed
            // A masked wanted title ("Rich N****z" -> "richnz") won't substring-match the real uncensored file
            // ("Rich Niggaz" -> "richniggaz"), so the mask becomes a wildcard ("richn.*z"). The clean copy is
            // already turned away by the hasCleanKeywords filter below, so this only ever lands on the explicit.
            val maskRe = maskedTitleRegex(w.title)
            val best = files.indices.filter { j ->
                !used[j] && lengthOk(w, files[j]) &&
                !isDerivativeMismatch(w.title, files[j].name, wantedAllowed = wantedDerivative) &&
                (wantedDerivative || !hasDerivativeKeywords(files[j].folder.substringAfterLast('\\')) || hasDerivativeKeywords(w.title)) &&
                (wantedClean || !hasCleanKeywords(files[j].name)) &&
                names[j].isNotEmpty() &&
                (names[j] == t || names[j].contains(t) || (t.contains(names[j]) && names[j].length >= 4) || (maskRe != null && maskRe.matches(names[j])))
            }.minByOrNull { j -> (if (names[j] == t) 0 else 1000) + abs(names[j].length - t.length) + (if (w.durationMs > 0 && files[j].lengthSec > 0) abs(w.durationMs / 1000 - files[j].lengthSec).toInt() else 0) - (if (hasExplicitKeywords(files[j].name)) 1 else 0) }
            if (best != null) { used[best] = true; out[i] = files[best] }
        }
        if (out.size < wanted.size && files.size == wanted.size && wanted.all { it.durationMs > 0 }) {
            val ordered = files.sortedBy { it.path.lowercase() }
            if (ordered.indices.all { i ->
                ordered[i].lengthSec > 0 && abs(wanted[i].durationMs / 1000.0 - ordered[i].lengthSec) <= 2.0 &&
                !isDerivativeMismatch(wanted[i].title, ordered[i].name, wantedAllowed = wantedDerivative) &&
                (wantedDerivative || !hasDerivativeKeywords(ordered[i].folder.substringAfterLast('\\')) || hasDerivativeKeywords(wanted[i].title)) &&
                // ...and never fall back onto a clean cut (the title match above already turns them away).
                (wantedClean || !hasCleanKeywords(ordered[i].name))
            }) return wanted.indices.associateWith { ordered[it] }
        }
        return out
    }
}
