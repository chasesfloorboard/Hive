package com.local.hive.mobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.local.hive.mobile.soulseek.DownloadLog
import com.local.hive.mobile.ui.theme.Hive
import com.local.hive.mobile.ui.theme.HiveText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Settings > Accounts > Download history: every tap of Download (an album, a single, a playlist's songs), from
 * the permanent DownloadLog, with Remove to undo one -- exactly the files it saved that are still on the phone.
 * Android confirms before any file goes; song sync then deletes them on the PC too.
 */
@Composable
internal fun DownloadHistoryDialog(onDismiss: () -> Unit, onRemoved: (Int) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val c = Hive.colors
    var refresh by remember { mutableStateOf(0) }
    // Each batch with the files it saved that are still here.
    val batches by produceState<List<Pair<DownloadLog.Batch, List<android.net.Uri>>>?>(null, refresh) {
        value = withContext(Dispatchers.IO) {
            DownloadLog(context).batches().map { b -> b to b.entries.map { android.net.Uri.parse(it.uri) }.filter { stillThere(context, it) } }
        }
    }
    var removing by remember { mutableStateOf(0) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK) { onRemoved(removing); refresh++ }
    }
    HiveDialog(onDismiss = onDismiss) {
        Text("Download history", style = HiveText.year, color = c.text)
        Text("Every time you tapped Download, newest first. Remove deletes only the files that download saved.", style = HiveText.small, color = c.textDim, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
        val list = batches
        when {
            list == null -> Text("Reading…", style = HiveText.body, color = c.textDim)
            list.isEmpty() -> Text("Nothing downloaded yet since this history began.", style = HiveText.body, color = c.textDim)
            else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                items(list, key = { it.first.id }) { (b, here) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(b.label.ifBlank { "Download" }, style = HiveText.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val day = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(b.at))
                            Text("$day · ${countOf(b.entries.size, "file")}${if (here.size < b.entries.size) ", ${here.size} still here" else ""}", style = HiveText.small, color = c.textDim, maxLines = 1)
                        }
                        if (here.isNotEmpty()) HiveButton("Remove") {
                            DeleteRequest.make(context, here).getOrNull()?.let { ready ->
                                removing = ready.count
                                launcher.launch(androidx.activity.result.IntentSenderRequest.Builder(ready.sender).build())
                            } ?: run { refresh++ }
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            HiveButton("Close") { onDismiss() }
        }
    }
}

private fun stillThere(context: android.content.Context, uri: android.net.Uri): Boolean = runCatching {
    context.contentResolver.query(uri, arrayOf(android.provider.MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() } == true
}.getOrDefault(false)
