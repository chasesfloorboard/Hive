package com.local.hive.mobile.ui

import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.HideImage
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.local.hive.mobile.data.TagEdit
import com.local.hive.mobile.data.TagWriter
import com.local.hive.mobile.data.Track
import com.local.hive.mobile.ui.theme.Hive
import com.local.hive.mobile.ui.theme.HiveShape
import com.local.hive.mobile.ui.theme.HiveText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Hive's library editing on the phone: the tag editor, Change cover and
 * Auto-tag, opened from a song's menu, an album page or picked songs. Each
 * one asks Android once for leave to change the files, then writes them (see
 * [MainViewModel.saveEdits]).
 */
class Editor(
    val editTags: (List<Track>) -> Unit,
    val changeCover: (List<Track>) -> Unit,
    val autoTag: (List<Track>) -> Unit,
    val setStartStop: (List<Track>) -> Unit = {},
)

val LocalEditor = staticCompositionLocalOf { Editor({}, {}, {}) }

/** What HiveRoot has open: one of the sheets, for these songs. */
sealed class EditSheet(val tracks: List<Track>) {
    class Tags(tracks: List<Track>) : EditSheet(tracks)
    class Cover(tracks: List<Track>) : EditSheet(tracks)
    class AutoTag(tracks: List<Track>) : EditSheet(tracks)
    class Trim(tracks: List<Track>) : EditSheet(tracks)
}

@Composable
fun EditSheets(vm: MainViewModel, sheet: EditSheet?, onDismiss: () -> Unit, onToast: (String) -> Unit) {
    when (sheet) {
        is EditSheet.Tags -> TagEditorSheet(vm, sheet.tracks, onDismiss, onToast)
        is EditSheet.Cover -> CoverSheet(vm, sheet.tracks, onDismiss, onToast)
        is EditSheet.AutoTag -> AutoTagSheet(vm, sheet.tracks, onDismiss, onToast)
        is EditSheet.Trim -> sheet.tracks.firstOrNull()?.let { TrimSheet(vm, it, onDismiss, onToast) }
        null -> {}
    }
}

/**
 * Set a song's start and stop time, so it plays only the slice between them (Hive's per-song trim; the
 * mobile side of desktop's START_TIME/END_TIME). Blank either field for "from the start" / "to the end";
 * clearing both plays the whole song again. Validated by [com.local.hive.mobile.data.SongTrim].
 */
@Composable
fun TrimSheet(vm: MainViewModel, track: Track, onDismiss: () -> Unit, onToast: (String) -> Unit) {
    val c = Hive.colors
    var start by remember(track) { mutableStateOf("") }
    var end by remember(track) { mutableStateOf("") }
    var loaded by remember(track) { mutableStateOf(false) }
    LaunchedEffect(track) { val (s, e) = vm.trimText(track.id); start = s; end = e; loaded = true }
    val error = com.local.hive.mobile.data.SongTrim.validate(start, end, track.durationMs)
    var saving by remember { mutableStateOf(false) }

    EditSheet(onDismiss) {
        EditHeader("Start & stop time", listOf(track))
        Text(
            "Play only part of this song. Leave a field blank for the song's own start or end. " +
                "Song length ${com.local.hive.mobile.data.SongTrim.display(track.durationMs).ifBlank { "unknown" }}.",
            style = HiveText.small, color = c.textDim,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HiveField(start, { start = it }, "Start (m:ss)", Modifier.weight(1f), type = KeyboardType.Text, capitalization = KeyboardCapitalization.None)
            HiveField(end, { end = it }, "Stop (m:ss)", Modifier.weight(1f), type = KeyboardType.Text, capitalization = KeyboardCapitalization.None)
        }
        if (error != null && loaded) Text(error, style = HiveText.small, color = Color(0xFFFF7A7A))
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            HiveButton("Cancel") { onDismiss() }
            HiveButton(if (saving) "Saving…" else "Save", primary = true, enabled = !saving && error == null && loaded) {
                saving = true
                vm.setTrim(track, start, end) { onToast(it); onDismiss() }
            }
        }
    }
}

/**
 * Android's "Allow Hive to modify these files?" for [tracks], then [onAllowed]
 * with the songs Hive can write into. Songs whose format Hive can't write are
 * left out, and said so.
 */
@Composable
fun rememberWriteAccess(onToast: (String) -> Unit): (List<Track>, (List<Track>) -> Unit) -> Unit {
    val context = LocalContext.current
    var waiting by remember { mutableStateOf<Pair<List<Track>, (List<Track>) -> Unit>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val w = waiting
        waiting = null
        if (result.resultCode == android.app.Activity.RESULT_OK && w != null) w.second(w.first)
    }
    return { tracks, onAllowed ->
        val writable = tracks.filter(TagWriter::canWrite)
        when {
            writable.isEmpty() -> onToast("Hive can't write tags into ${tracks.firstOrNull()?.fileName?.substringAfterLast('.')?.let { ".$it" } ?: "these"} files")
            Build.VERSION.SDK_INT < Build.VERSION_CODES.R -> onAllowed(writable)
            // With All files access (given for song sync), Android lets Hive change the files without asking each time.
            android.os.Environment.isExternalStorageManager() -> {
                if (writable.size < tracks.size) onToast("${countOf(tracks.size - writable.size, "song")} can't be edited (format)")
                onAllowed(writable)
            }
            else -> {
                if (writable.size < tracks.size) onToast("${countOf(tracks.size - writable.size, "song")} can't be edited (format)")
                waiting = writable to onAllowed
                val request = MediaStore.createWriteRequest(context.contentResolver, writable.map { it.uri })
                launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val c = Hive.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = c.control, contentColor = c.text,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), scrimColor = Color.Black.copy(alpha = 0.45f),
        dragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(36.dp, 4.dp).clip(HiveShape.pill).background(c.text.copy(alpha = 0.22f))) },
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

/** The songs being edited: a cover, a title and how many. */
@Composable
private fun EditHeader(label: String, tracks: List<Track>) {
    val c = Hive.colors
    val first = tracks.first()
    val oneAlbum = tracks.all { it.albumId == first.albumId }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Artwork(first.artworkUri, Modifier.size(56.dp), HiveShape.art, Icons.Rounded.LibraryMusic)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            HiveLabel(label)
            Text(if (tracks.size == 1) first.title else if (oneAlbum) first.album.ifBlank { "Unknown album" } else countOf(tracks.size, "song"), style = HiveText.year, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (tracks.size == 1) first.artist else countOf(tracks.size, "song") + if (oneAlbum) " · " + first.displayAlbumArtist else "", style = HiveText.small, color = c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---- the tag editor ----

/**
 * Hive's tag editor for the phone. One song shows all its fields; several
 * show what they share, and a field left as "Keep each song's" isn't touched.
 */
@Composable
fun TagEditorSheet(vm: MainViewModel, tracks: List<Track>, onDismiss: () -> Unit, onToast: (String) -> Unit) {
    val c = Hive.colors
    val write = rememberWriteAccess(onToast)
    val single = tracks.size == 1
    // Each field starts as the songs' shared value, or blank with a "Keep each song's" hint when they differ.
    fun shared(of: (Track) -> String): String? = tracks.map(of).distinct().singleOrNull()
    val start = remember(tracks) {
        linkedMapOf(
            "Title" to shared { it.title }, "Artist" to shared { it.artist }, "Album" to shared { it.album },
            "Album artist" to shared { it.albumArtist }, "Genre" to shared { it.genre },
            "Year" to shared { if (it.year > 0) it.year.toString() else "" },
            "Track" to shared { if (it.trackNumber > 0) it.trackNumber.toString() else "" },
            "Disc" to shared { if (it.discNumber > 0) it.discNumber.toString() else "" },
        )
    }
    val values = remember(tracks) { androidx.compose.runtime.mutableStateMapOf<String, String>().apply { start.forEach { (k, v) -> put(k, v.orEmpty()) } } }
    var saving by remember { mutableStateOf(false) }
    // A field counts as changed when it differs from where it started (for mixed fields: when typed in).
    fun changed(k: String): String? = values[k]?.takeIf { v -> start[k]?.let { it != v } ?: v.isNotEmpty() }
    val edit = TagEdit(
        title = changed("Title"), artist = changed("Artist"), album = changed("Album"), albumArtist = changed("Album artist"),
        genre = changed("Genre"), year = changed("Year"), track = changed("Track"), disc = changed("Disc"),
    )

    EditSheet(onDismiss) {
        EditHeader(if (single) "Edit tags" else "Edit tags of ${countOf(tracks.size, "song")}", tracks)
        val fields = if (single) start.keys.toList() else start.keys.filter { it != "Title" && it != "Track" }
        fields.chunked(2).forEach { row ->
            // Short fields share a line; names get their own.
            if (row.all { it in setOf("Year", "Track", "Disc") }) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { k -> Field(values, start, k, Modifier.weight(1f)) }
            } else row.forEach { k -> Field(values, start, k, Modifier.fillMaxWidth()) }
        }
        if (!single) Text("Fields left as “Keep each song's” stay as they are in each song.", style = HiveText.small, color = c.textDim)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            HiveButton("Cancel") { onDismiss() }
            HiveButton(if (saving) "Saving…" else "Save", primary = true, enabled = !saving && !edit.isEmpty) {
                write(tracks) { allowed ->
                    saving = true
                    vm.saveEdits(allowed.associateWith { edit }) { onToast(it); onDismiss() }
                }
            }
        }
    }
}

@Composable
private fun Field(values: MutableMap<String, String>, start: Map<String, String?>, key: String, modifier: Modifier) {
    val number = key in setOf("Year", "Track", "Disc")
    val mixed = start[key] == null && values[key].isNullOrEmpty()
    HiveField(
        values[key].orEmpty(), { values[key] = if (number) it.filter(Char::isDigit).take(4) else it },
        if (mixed) "$key · keep each song's" else key, modifier,
        type = if (number) KeyboardType.Number else KeyboardType.Text,
        capitalization = if (number) KeyboardCapitalization.None else KeyboardCapitalization.Words,
    )
}

// ---- Change cover ----

/** Re-encodes a picture as a JPEG of at most 1600 px, as Hive keeps covers sensible in size. */
private suspend fun coverJpeg(bytes: ByteArray): ByteArray? = withContext(Dispatchers.Default) {
    runCatching {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
        if (bounds.outWidth <= 0) return@runCatching null
        val jpeg = bytes.size > 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
        if (jpeg && maxOf(bounds.outWidth, bounds.outHeight) <= 1600) return@runCatching bytes
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1600) sample *= 2
        val decoded = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@runCatching null
        val scale = minOf(1f, 1600f / maxOf(decoded.width, decoded.height))
        val sized = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt(), (decoded.height * scale).toInt(), true) else decoded
        java.io.ByteArrayOutputStream().also { sized.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
    }.getOrNull()
}

/** Apple's covers come as any size asked for: the largest Hive keeps. */

/**
 * One picture place in the cover editor: the front cover ([back] -1) or a back
 * cover, by its place among the back covers. [now] is what the file holds.
 */
private class CoverSlot(val back: Int, val now: Any?)

/** A slot's change: a new picture (a phone photo's Uri or an online cover's address), or [Removed]. */
private object Removed

/**
 * Covers: the front cover and the back covers, as Hive's artwork editor on the
 * PC has them. Tap a cover, then pick a photo from the phone or a cover found
 * online for it. For one song, every back cover shows and more can be added
 * (a single's own art beside the album's, say); for an album's songs, the
 * front and back cover go into every song, each song keeping any other
 * pictures of its own.
 */
@Composable
fun CoverSheet(vm: MainViewModel, tracks: List<Track>, onDismiss: () -> Unit, onToast: (String) -> Unit) {
    val c = Hive.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val write = rememberWriteAccess(onToast)
    val first = tracks.first()
    val oneSong = tracks.size == 1
    val defaultQuery = remember(first) {
        val a = first.displayAlbumArtist.ifBlank { first.artist }
        val al = com.local.hive.mobile.discovery.ITunesCoverSearch.cleanBrackets(first.album).ifBlank { first.title }
        listOf(a, al).filter { it.isNotBlank() }.joinToString(" - ")
    }
    var query by remember { mutableStateOf(defaultQuery) }
    var results by remember { mutableStateOf<List<com.local.hive.mobile.discovery.CoverChoice>?>(null) }
    var slots by remember { mutableStateOf(listOf(CoverSlot(-1, first.artworkUri))) }
    val changes = remember { androidx.compose.runtime.mutableStateMapOf<Int, Any>() }
    var selected by remember { mutableStateOf(-1) }
    var busy by remember { mutableStateOf(false) }
    var tagUpdates by remember { mutableStateOf<TagEdit?>(null) }
    var pendingTagOffer by remember { mutableStateOf<com.local.hive.mobile.discovery.CoverChoice?>(null) }
    LaunchedEffect(Unit) {
        results = vm.searchCovers(first.displayAlbumArtist.ifBlank { first.artist }, first.album, first.title)
    }
    LaunchedEffect(Unit) {
        // The back covers now: a song's own, or for an album, the first back cover its songs have.
        val backs = if (oneSong) vm.pictures(first).filter { it.back }.map { it.data }
        else tracks.take(30).firstNotNullOfOrNull { t -> vm.pictures(t).firstOrNull { it.back }?.data }?.let(::listOf) ?: listOf(null)
        slots = listOf(slots.first()) + backs.mapIndexed { i, b -> CoverSlot(i, b) }
    }
    fun pick(choice: Any) { changes[selected] = choice }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) pick(uri) }

    fun save() {
        if (changes.isEmpty() && tagUpdates == null) return
        busy = true
        scope.launch {
            suspend fun jpeg(choice: Any): ByteArray? {
                val raw = when (choice) {
                    is android.net.Uri -> withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(choice)?.use { it.readBytes() } }.getOrNull() }
                    is String -> vm.download(choice)
                    else -> null
                }
                return raw?.let { coverJpeg(it) }
            }
            val pictures = changes.filterValues { it !== Removed }.mapValues { (_, v) -> jpeg(v) }
            if (pictures.values.any { it == null }) { busy = false; onToast("Couldn't read that picture"); return@launch }
            val removeFront = changes[-1] === Removed
            val edit = if (changes.isNotEmpty()) com.local.hive.mobile.data.CoverEdit(
                front = pictures[-1],
                removeFront = removeFront,
                // A back cover added and taken off again before saving changes nothing.
                backs = changes.keys.filter { it >= 0 && (changes[it] !== Removed || slots.any { s -> s.back == it && s.now != null }) }.associateWith { pictures[it] },
            ) else null
            val tags = tagUpdates ?: TagEdit()
            write(tracks) { allowed ->
                vm.saveEdits(allowed.associateWith { tags }, edit) {
                    onToast(if (tagUpdates != null) "Saved cover and updated tags" else if (it.startsWith("Saved")) "Covers changed" else it)
                    onDismiss()
                }
            }
        }
    }

    // The album's online cover when it shows a different picture from the embedded one: one tap puts
    // it on the songs as a back cover, so both versions travel with the files.
    val alternate = remember(first.albumId) { com.local.hive.mobile.data.EmbeddedPictures.onlineAlternate(context, first.albumId) }
    EditSheet(onDismiss) {
        EditHeader("Covers", tracks)
        if (alternate != null) {
            val altUri = remember(alternate) { android.net.Uri.fromFile(alternate) }
            val added = changes.values.any { it == altUri }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.text.copy(alpha = 0.05f)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(alternate, Modifier.size(56.dp), HiveShape.thumb, Icons.Rounded.Album)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Another cover of this album", style = HiveText.rowStrong, color = c.text)
                    Text(if (added) "Added as a back cover. Save to write it." else "Found online, different from the one in your files.", style = HiveText.small, color = c.textDim)
                }
                if (!added) HiveButton("Add as back cover") {
                    // An empty back slot takes it; else a new one after the others.
                    val empty = slots.firstOrNull { it.back >= 0 && it.now == null && changes[it.back] == null }
                    val place = empty?.back ?: (slots.maxOf { it.back } + 1).coerceAtLeast(0)
                    if (empty == null) slots = slots + CoverSlot(place, null)
                    changes[place] = altUri
                    selected = place
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            slots.forEach { slot ->
                val change = changes[slot.back]
                val label = when {
                    slot.back < 0 -> "Front"
                    oneSong && slots.count { it.back >= 0 } > 1 -> "Back ${slot.back + 1}"
                    else -> "Back"
                }
                Column(Modifier.width(104.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(104.dp).clip(HiveShape.art).clickable { selected = slot.back }
                            .then(if (selected == slot.back) Modifier.border(2.dp, c.accent, HiveShape.art) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        val shown = if (change === Removed) null else change ?: slot.now
                        if (shown != null) Artwork(shown, Modifier.size(104.dp).graphicsLayer { alpha = if (change === Removed) 0.3f else 1f }, HiveShape.art, Icons.Rounded.Album)
                        else Box(Modifier.size(104.dp).background(c.text.copy(alpha = 0.06f)), contentAlignment = Alignment.Center) {
                            Icon(if (change === Removed) Icons.Rounded.HideImage else Icons.Rounded.Add, null, tint = c.textDim, modifier = Modifier.size(26.dp))
                        }
                    }
                    Text(
                        when { change === Removed -> "$label · off"; change != null -> "$label · new"; else -> label },
                        style = HiveText.small, color = if (selected == slot.back) c.accent else c.textDim, maxLines = 1, modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
            // One song can carry more back covers than its album: a single's own art, say.
            if (oneSong) Column(Modifier.width(104.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(104.dp).clip(HiveShape.art).border(1.dp, c.text.copy(alpha = 0.18f), HiveShape.art).clickable {
                        val place = (slots.maxOf { it.back } + 1).coerceAtLeast(0)
                        slots = slots + CoverSlot(place, null); selected = place
                    },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Add, null, tint = c.text, modifier = Modifier.size(28.dp)) }
                Text("Add a back cover", style = HiveText.small, color = c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            }
        }
        val slot = slots.firstOrNull { it.back == selected }
        val what = if (selected < 0) "front cover" else "back cover"
        Text(
            if (oneSong) "Pick a new $what below, or a photo from your phone."
            else "Pick a new $what below, or a photo from your phone. It goes into all ${countOf(tracks.size, "song")}; any other pictures a song has stay.",
            style = HiveText.small, color = c.textDim,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HiveButton("Choose a photo") { photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            if (slot != null) when {
                changes[selected] === Removed -> HiveButton("Keep it") { changes.remove(selected) }
                slot.now != null -> HiveButton("Remove") { changes[selected] = Removed }
                changes[selected] != null -> HiveButton("Remove") { changes.remove(selected); if (selected >= 0 && oneSong) { slots = slots - slot; selected = -1 } }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HiveField(query, { query = it }, "Search covers online", Modifier.weight(1f), onDone = { results = null; scope.launch { results = vm.searchCovers(query) } })
            HiveButton("Search") { results = null; scope.launch { results = vm.searchCovers(query) } }
        }
        val found = results
        when {
            found == null -> Busy("Looking for covers…")
            found.isEmpty() -> Text("No covers found. Try other words, or choose a photo.", style = HiveText.small, color = c.textDim)
            else -> LazyVerticalGrid(GridCells.Fixed(3), Modifier.heightIn(max = 380.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(found.filter { it.thumbUrl.isNotBlank() }, key = { it.id }) { a ->
                    // The grid shows the ~300px thumb; the saved copy is the ~1200px cover.
                    val big = a.fullUrl
                    Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable {
                        pick(big)
                        if (selected < 0) {
                            fun norm(s: String) = s.lowercase().replace(Regex("""\s*[(\[].*?[)\]]"""), "").replace(Regex("[^a-z0-9]+"), " ").trim()
                            val curAlbum = norm(first.album)
                            val newAlbum = norm(a.title)
                            val curArtist = norm(first.displayAlbumArtist.ifBlank { first.artist })
                            val newArtist = norm(a.artist)
                            val albumDiffers = newAlbum.isNotEmpty() && newAlbum != curAlbum
                            val artistDiffers = newArtist.isNotEmpty() && curArtist.isNotEmpty() && newArtist != curArtist
                            if (albumDiffers || artistDiffers) {
                                pendingTagOffer = a
                            } else {
                                tagUpdates = null
                            }
                        }
                    }) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).then(if (changes[selected] == big) Modifier.border(2.dp, c.accent, HiveShape.art) else Modifier)) {
                            Artwork(a.thumbUrl, Modifier.fillMaxWidth().aspectRatio(1f), HiveShape.art, Icons.Rounded.Image)
                        }
                        Text(a.title, style = HiveText.small, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                        Text(a.artist, style = HiveText.small, color = c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        pendingTagOffer?.let { offer ->
            val curAlbumDisplay = first.album.ifBlank { "None" }
            val curArtistDisplay = first.displayAlbumArtist.ifBlank { first.artist }.ifBlank { "None" }
            ConfirmDialog(
                title = "Replace tags to match cover?",
                body = buildString {
                    append("This cover is for “${offer.title}”")
                    if (offer.artist.isNotBlank()) append(" by ${offer.artist}")
                    append(".\n\n")
                    append("Current album: $curAlbumDisplay\n")
                    if (offer.artist.isNotBlank() && offer.artist != curArtistDisplay) {
                        append("Current artist: $curArtistDisplay\n")
                    }
                    append("\nDo you want to update the album tags to match?")
                },
                confirm = "Replace tags",
                onDismiss = { pendingTagOffer = null },
                onConfirm = {
                    tagUpdates = TagEdit(
                        album = offer.title,
                        albumArtist = offer.artist.ifBlank { null },
                        artist = if (oneSong && offer.artist.isNotBlank()) offer.artist else null,
                        year = offer.year,
                    )
                    pendingTagOffer = null
                    onToast("Tags will update to “${offer.title}” on Save")
                }
            )
        }
        tagUpdates?.let { tags ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.accent.copy(alpha = 0.12f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Tags will update to match cover:", style = HiveText.small, color = c.accent)
                    Text(
                        listOfNotNull(tags.album, tags.albumArtist ?: tags.artist).joinToString(" · "),
                        style = HiveText.rowStrong,
                        color = c.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "Cancel tag update",
                    tint = c.textDim,
                    modifier = Modifier.size(20.dp).clickable {
                        tagUpdates = null
                        onToast("Tag replacement cancelled")
                    }
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            HiveButton("Cancel") { onDismiss() }
            HiveButton(if (busy) "Saving…" else "Save", primary = true, enabled = (changes.isNotEmpty() || tagUpdates != null) && !busy) { save() }
        }
    }
}

// ---- Auto-tag ----

/**
 * The songs of an album matched to a release's songs: by track number when
 * the album has them, else by title, else in order.
 */
/**
 * The track and disc numbers to tag a matched song with. The album's own numbers win when it has them (so a
 * multi-disc set numbers each disc from 1, not continuously); otherwise the track falls back to its match
 * position and no disc is written. Disc is only set for a genuinely multi-disc release.
 */
internal fun autoTagNumbering(trackNumber: Int, discNumber: Int, matchIndex: Int, multiDisc: Boolean): Pair<String, String?> =
    (trackNumber.takeIf { it > 0 } ?: (matchIndex + 1)).toString() to discNumber.takeIf { multiDisc && it > 0 }?.toString()

internal fun <T> matchRelease(tracks: List<Track>, release: List<T>, title: (T) -> String): List<Pair<Track, Int>> {
    fun norm(s: String) = s.lowercase().replace(Regex("""\s*[(\[].*?[)\]]"""), "").replace(Regex("[^a-z0-9]+"), "")
    if (tracks.size == 1) {
        val t = tracks.first()
        val exact = release.indices.firstOrNull { norm(title(release[it])) == norm(t.title) }
        val partial = release.indices.firstOrNull {
            val rNorm = norm(title(release[it]))
            val tNorm = norm(t.title)
            rNorm.isNotBlank() && tNorm.isNotBlank() && (rNorm.contains(tNorm) || tNorm.contains(rNorm))
        }
        val idx = exact ?: partial
        if (idx != null) return listOf(t to idx)
        if (t.trackNumber in 1..release.size) return listOf(t to t.trackNumber - 1)
        return listOf(t to 0)
    }
    val numbered = tracks.all { it.trackNumber in 1..release.size } && tracks.map { it.discNumber to it.trackNumber }.distinct().size == tracks.size && tracks.map { it.discNumber }.distinct().size == 1
    if (numbered) return tracks.map { it to it.trackNumber - 1 }
    val left = release.indices.toMutableList()
    val byTitle = tracks.map { t -> t to left.firstOrNull { norm(title(release[it])) == norm(t.title) }?.also { left.remove(it) } }
    if (byTitle.count { it.second != null } * 2 >= tracks.size) return byTitle.mapNotNull { (t, i) -> i?.let { t to it } }
    return tracks.sortedWith(compareBy({ it.discNumber }, { it.trackNumber }, { it.fileName })).take(release.size).mapIndexed { i, t -> t to i }
}

/** Auto-tag: pick the album on Apple Music, check the matches, and every song gets the release's tags (and cover). */
@Composable
fun AutoTagSheet(vm: MainViewModel, tracks: List<Track>, onDismiss: () -> Unit, onToast: (String) -> Unit) {
    val c = Hive.colors
    val scope = rememberCoroutineScope()
    val write = rememberWriteAccess(onToast)
    val first = tracks.first()
    val oneSong = tracks.size == 1
    val defaultQuery = remember(first) {
        val a = first.displayAlbumArtist.ifBlank { first.artist }
        val al = com.local.hive.mobile.discovery.ITunesCoverSearch.cleanBrackets(first.album).ifBlank { if (oneSong) first.title else "" }
        listOf(a, al).filter { it.isNotBlank() }.joinToString(" ")
    }
    var query by remember { mutableStateOf(defaultQuery) }
    var results by remember { mutableStateOf<List<com.local.hive.mobile.discovery.AlbumHit>?>(null) }
    var release by remember { mutableStateOf<com.local.hive.mobile.discovery.AlbumMeta?>(null) }
    var loading by remember { mutableStateOf(false) }
    var withCover by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    // The first look-up is a precise fielded search from the songs' own artist + album tags, so a common
    // album (e.g. "OCTANE" by Don Toliver) is found directly instead of being buried under unrelated
    // same-titled releases. Typing in the box below still does a plain free-text search.
    LaunchedEffect(Unit) {
        val a = first.displayAlbumArtist.ifBlank { first.artist }
        val cleanAl = com.local.hive.mobile.discovery.ITunesCoverSearch.cleanBrackets(first.album)
        var hits = vm.searchAlbums(a, cleanAl)
        if (hits.isEmpty() && oneSong && first.title.isNotBlank()) {
            hits = vm.searchAlbums("$a ${first.title}".trim())
        }
        results = hits
    }

    EditSheet(onDismiss) {
        EditHeader("Auto-tag", tracks)
        val r = release
        if (r == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HiveField(query, { query = it }, "Find the album", Modifier.weight(1f), onDone = { results = null; scope.launch { results = vm.searchAlbums(query) } })
                HiveButton("Search") { results = null; scope.launch { results = vm.searchAlbums(query) } }
            }
            val found = results
            when {
                loading || found == null -> Busy(if (loading) "Opening the album…" else "Looking for the album…")
                found.isEmpty() -> Text("Nothing found. Try the album's name alone.", style = HiveText.small, color = c.textDim)
                else -> found.take(12).forEach { a ->
                    Row(Modifier.fillMaxWidth().clip(HiveShape.row).clickable {
                        loading = true
                        scope.launch {
                            release = runCatching { vm.albumDetails(a.id) }.getOrNull()
                            loading = false
                            if (release == null) onToast("Couldn't open that album")
                        }
                    }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(a.coverUrl.ifBlank { null }, Modifier.size(52.dp), HiveShape.thumb, Icons.Rounded.Album)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a.title, style = HiveText.rowStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(a.artist.ifBlank { null }, a.year.ifBlank { null }, countOf(a.trackCount, "song").takeIf { a.trackCount > 0 }).joinToString(" · "), style = HiveText.small, color = c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        } else {
            val matches = remember(r) { matchRelease(tracks, r.tracks) { it.title } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Artwork(r.coverUrl.ifBlank { null }, Modifier.size(64.dp), HiveShape.art, Icons.Rounded.Album)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.title, style = HiveText.rowStrong, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(r.artist.ifBlank { null }, r.year.ifBlank { null }, countOf(r.tracks.size, "song")).joinToString(" · "), style = HiveText.small, color = c.textDim)
                }
                Text("Change", style = HiveText.rowStrong, color = c.accent, modifier = Modifier.clip(HiveShape.pill).clickable { release = null }.padding(10.dp))
            }
            HiveLabel("Your songs become")
            matches.sortedBy { it.second }.forEach { (t, i) ->
                val s = r.tracks[i]
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", style = HiveText.numbers, color = c.textDim, modifier = Modifier.width(28.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.title, style = HiveText.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (s.title != t.title) Text("was “${t.title}”", style = HiveText.small, color = c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            val unmatched = tracks.size - matches.size
            if (unmatched > 0) Text("${countOf(unmatched, "song")} didn't match a song of this album and stay as they are.", style = HiveText.small, color = c.textDim)
            Row(Modifier.fillMaxWidth().clip(HiveShape.row).clickable { withCover = !withCover }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Use the album's cover too", style = HiveText.body, color = c.text, modifier = Modifier.weight(1f))
                HiveToggle(listOf("No", "Yes"), if (withCover) 1 else 0, { withCover = it == 1 })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                HiveButton("Cancel") { onDismiss() }
                HiveButton(if (busy) "Saving…" else "Apply", primary = true, enabled = matches.isNotEmpty() && !busy) {
                    busy = true
                    scope.launch {
                        // Embed the cover at the resolution the editor keeps (not the smaller row-thumbnail
                        // size the look-up returns), so an auto-tagged song carries a crisp cover.
                        val coverUrl = com.local.hive.mobile.discovery.appleArtworkUrl(r.coverUrl, com.local.hive.mobile.discovery.AUTO_TAG_COVER_PX)
                        val cover = if (withCover && r.coverUrl.isNotBlank()) vm.download(coverUrl)?.let { coverJpeg(it) } else null
                        val year = r.year.take(4).ifBlank { null }
                        // Apple's catalogue gives the album's genre; keep each song's own when it has none.
                        val genre = r.genre.ifBlank { null }
                        val multiDisc = r.tracks.any { it.discNumber > 1 }
                        val edits = matches.associate { (t, i) ->
                            val s = r.tracks[i]
                            val (track, disc) = autoTagNumbering(s.trackNumber, s.discNumber, i, multiDisc)
                            t to TagEdit(
                                title = s.title, artist = s.artist.ifBlank { r.artist }, album = r.title,
                                albumArtist = r.artist, year = year, genre = genre, track = track, disc = disc,
                            )
                        }
                        write(edits.keys.toList()) { allowed -> vm.saveEdits(edits.filterKeys { it in allowed }, cover?.let { com.local.hive.mobile.data.CoverEdit(front = it) }) { onToast(it); onDismiss() } }
                        busy = false
                    }
                }
            }
        }
    }
}
