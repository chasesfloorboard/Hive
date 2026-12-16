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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first

/**
 * The one-time cleanup of the songs the 3.0.152 download bug added (see [PlaylistMixUp]). Shown once, the
 * first time this update opens and the library has loaded: the list of matching songs, all ticked (untick to
 * keep), and one Delete. Android confirms before any file goes. Never shown again, whatever the answer.
 */
@Composable
internal fun PlaylistMixUpOnce(vm: MainViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE) }
    if (prefs.getBoolean(DONE, false)) return
    val library by vm.tracks.collectAsStateWithLifecycle()
    // However it ends, the next PC sync makes the PC match this phone's deletions, unasked (the user's
    // choice: the phone is the source of truth for that one sync).
    fun finish() {
        prefs.edit().putBoolean(DONE, true).apply()
        (context.applicationContext as com.local.hive.mobile.HiveAppBase).songSync.phoneWinsNextSync()
    }
    var found by remember { mutableStateOf<List<Pair<Track, String>>?>(null) }
    androidx.compose.runtime.LaunchedEffect(library.isNotEmpty()) {
        if (library.isEmpty() || found != null) return@LaunchedEffect
        val list = runCatching { mixUpSongs(context, vm) }.getOrNull() ?: return@LaunchedEffect
        if (list.isEmpty()) {
            android.widget.Toast.makeText(context, "Download clean-up: nothing left to remove", android.widget.Toast.LENGTH_LONG).show()
            finish()
        } else found = list
    }
    val done = { finish(); found = null }
    found?.let { list ->
        MixUpDialog(list, onDismiss = done, onDeleted = { done(); vm.rescan() })
    }
}

// "-2": 3.0.183/184 wrongly left out every song PC sync had copied (the bad downloads had already gone to
// the PC), found nothing and marked itself done; this shows the list again, once.
// "-3": in 3.0.185 a tap outside the list counted as "Keep them all" and marked it done unseen; it now ignores
// outside taps, and this shows it once more.
// "-4": 3.0.187 grouped albums by folder, so an artist's downloaded singles (all in Artist/Singles) were kept
// as a "whole album"; it groups by album tag now and shows the rest once more.
private const val DONE = "mixup-cleanup-done-4"

/** Each song the rule picks out, with its album. */
private suspend fun mixUpSongs(context: android.content.Context, vm: MainViewModel): List<Pair<Track, String>> = withContext(Dispatchers.IO) {
    // Straight from the database, not the screen's lists, so nothing runs on half-loaded likes.
    val dao = (context.applicationContext as com.local.hive.mobile.HiveAppBase).database.dao()
    val library = dao.allTracks()
    val loved = dao.loveStates().first().filter { it.loved }.mapTo(HashSet()) { it.trackId }
    PlaylistMixUp.candidates(library, loved).map { it to it.album }
}

@Composable
private fun MixUpDialog(list: List<Pair<Track, String>>, onDismiss: () -> Unit, onDeleted: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val c = Hive.colors
    var keep by remember { mutableStateOf(emptySet<Long>()) }
    val chosen = list.map { it.first }.filter { it.id !in keep }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK) onDeleted()
    }
    // Only the buttons close it: a stray tap outside (or Back) mustn't count as an answer.
    HiveDialog(onDismiss = {}) {
        Text("Clean up the download mix-up", style = HiveText.year, color = c.text)
        Text("On Dec 11 a bug downloaded every playlist\u2019s songs. These are the ones you haven\u2019t liked (whole albums, and albums with a liked song, are kept). Untick any to keep. Your next PC sync deletes the same songs there (to its Trash). This is shown only once.", style = HiveText.small, color = c.textDim, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
            items(list, key = { it.first.id }) { (t, album) ->
                val ticked = t.id !in keep
                Row(Modifier.fillMaxWidth().clickable { keep = if (ticked) keep + t.id else keep - t.id }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(ticked, { keep = if (ticked) keep + t.id else keep - t.id })
                    Column(Modifier.weight(1f)) {
                        Text(t.title, style = HiveText.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${t.artist} · $album", style = HiveText.small, color = c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            HiveButton("Keep them all") { onDismiss() }
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            HiveButton("Delete ${countOf(chosen.size, "song")}", primary = true, enabled = chosen.isNotEmpty()) {
                DeleteRequest.make(context, chosen.map { it.uri }).getOrNull()?.let { ready ->
                    launcher.launch(androidx.activity.result.IntentSenderRequest.Builder(ready.sender).build())
                } ?: onDeleted() // already gone, or Android refused: nothing to ask about
            }
        }
    }
}
