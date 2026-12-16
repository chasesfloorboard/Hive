package com.local.hive.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.local.hive.mobile.data.PlaylistMixUp
import com.local.hive.mobile.data.Track
import com.local.hive.mobile.ui.theme.Hive
import com.local.hive.mobile.ui.theme.HiveText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → Library details → "Songs the Dec 11 download bug added": finds the unliked playlist songs the
 * 3.0.152 bug downloaded (see [PlaylistMixUp]) and lets the user delete them after reviewing the list.
 * Android confirms before any file goes.
 */
@Composable
internal fun PlaylistMixUpRow(vm: MainViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var looking by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<Pair<Track, String>>?>(null) }
    var status by remember { mutableStateOf("Unliked playlist songs downloaded by mistake on Dec 11–14, to review and delete") }
    SettingRow("Songs the Dec 11 download bug added", status) {
        HiveButton(if (looking) "Looking…" else "Review", enabled = !looking) {
            looking = true
            scope.launch {
                val list = runCatching { mixUpSongs(context, vm) }.getOrDefault(emptyList())
                looking = false
                if (list.isEmpty()) status = "None found: nothing left from that download"
                else found = list
            }
        }
    }
    found?.let { list ->
        MixUpDialog(list, onDismiss = { found = null }, onDeleted = { n -> found = null; status = "Deleted ${countOf(n, "song")}"; vm.rescan() })
    }
}

/** Each song the bug brought in, with the playlist it came from. */
private suspend fun mixUpSongs(context: android.content.Context, vm: MainViewModel): List<Pair<Track, String>> = withContext(Dispatchers.Default) {
    val dao = (context.applicationContext as com.local.hive.mobile.HiveAppBase).database.dao()
    val library = vm.tracks.value
    // Every library song in a playlist (not Favorites), and which playlist: as itself, or as the streamed song
    // it was downloaded from.
    val from = HashMap<Long, String>()
    for (p in dao.allPlaylistsOnce()) {
        if (p.name.trim().equals("Favorites", ignoreCase = true)) continue
        val entries = dao.entriesOnce(p.id)
        entries.filter { it.trackId != 0L }.forEach { from.putIfAbsent(it.trackId, p.name) }
        val keys = entries.mapNotNull { it.streamKey.ifBlank { null } }
        if (keys.isNotEmpty()) dao.streamTracks(keys).forEach { s -> vm.localMatch(s)?.let { from.putIfAbsent(it.id, p.name) } }
    }
    PlaylistMixUp.candidates(library, vm.lovedIds.value, from.keys).map { it to from[it.id].orEmpty() }
}

@Composable
private fun MixUpDialog(list: List<Pair<Track, String>>, onDismiss: () -> Unit, onDeleted: (Int) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val c = Hive.colors
    var keep by remember { mutableStateOf(emptySet<Long>()) }
    val chosen = list.map { it.first }.filter { it.id !in keep }
    var deleting by remember { mutableStateOf(0) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK) onDeleted(deleting)
    }
    HiveDialog(onDismiss = onDismiss) {
        Text("Songs the download bug added", style = HiveText.year, color = c.text)
        Text("Unliked songs from your playlists, downloaded by mistake. Untick any you want to keep.", style = HiveText.small, color = c.textDim, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
            items(list, key = { it.first.id }) { (t, playlist) ->
                val ticked = t.id !in keep
                Row(Modifier.fillMaxWidth().clickable { keep = if (ticked) keep + t.id else keep - t.id }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(ticked, { keep = if (ticked) keep + t.id else keep - t.id })
                    Column(Modifier.weight(1f)) {
                        Text(t.title, style = HiveText.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${t.artist} · from $playlist", style = HiveText.small, color = c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            HiveButton("Cancel") { onDismiss() }
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            HiveButton("Delete ${countOf(chosen.size, "song")}", primary = true, enabled = chosen.isNotEmpty()) {
                deleting = chosen.size
                val request = android.provider.MediaStore.createDeleteRequest(context.contentResolver, chosen.map { it.uri })
                launcher.launch(androidx.activity.result.IntentSenderRequest.Builder(request.intentSender).build())
            }
        }
    }
}
