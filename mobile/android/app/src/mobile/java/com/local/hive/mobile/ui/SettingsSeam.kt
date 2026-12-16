package com.local.hive.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.local.hive.mobile.ui.theme.Hive
import com.local.hive.mobile.ui.theme.HiveText
import kotlinx.coroutines.launch

/**
 * Hive Mobile's Settings → Accounts page: Scrobbling (shared, see ScrobbleSettings.kt) and Soulseek
 * (Mobile only). Apple Music and Spotify are browse-and-search only — no account sign-in — so they have no
 * row here. Hive Clean's page has Scrobbling alone.
 */

/** Whether the Accounts settings page has anything to show (both editions have Scrobbling). */
fun streamingAccountsAvailable(): Boolean = true

/** The Settings → Accounts sections. */
fun LazyListScope.accountsSettings(vm: MainViewModel) {
    item { Section("Scrobbling", "Send what you play to ListenBrainz or Last.fm.") { ScrobbleRows() } }
    item { Section("Soulseek", "Download albums from Apple Music and Spotify pages. Hive shares nothing.") { SoulseekRows() } }
}

@Composable
private fun SoulseekRows() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings = remember { com.local.hive.mobile.soulseek.SoulseekSettings(context) }
    var signedIn by remember { mutableStateOf(settings.configured) }
    var signIn by remember { mutableStateOf(false) }
    var quality by remember { mutableStateOf(settings.quality) }
    if (signedIn) SettingRow("Signed in as ${settings.username}", "Downloads use this account. Soulseek signs it out of any other app while Hive downloads.") {
        HiveButton("Sign out") { settings.password = ""; signedIn = false }
    } else SettingRow("Not signed in", "Downloads come from Soulseek, a peer-to-peer network. Pick any username and password — a new one is created on first sign-in. Hive only downloads, never shares.") { HiveButton("Sign in", primary = true) { signIn = true } }
    if (signIn) SoulseekSignInDialog(onDismiss = { signIn = false }, onSignedIn = { signIn = false; signedIn = true }, confirm = "Sign in")
    SettingRow("Prefer", if (quality == com.local.hive.mobile.soulseek.Quality.Lossless) "FLAC when someone shares it, else MP3 320." else "MP3 320 (smaller), else FLAC.") {
        HiveToggle(listOf("FLAC", "MP3"), quality.ordinal, { i -> quality = com.local.hive.mobile.soulseek.Quality.entries[i]; settings.quality = quality })
    }
    val storages = remember { com.local.hive.mobile.soulseek.SoulseekSettings.storages(context) }
    var volume by remember { mutableStateOf(settings.volumeNow(context)) }
    var folder by remember { mutableStateOf(settings.folder) }
    SettingRow("Save to", if (storages.size > 1) "Downloads go on ${storages.firstOrNull { it.first == volume }?.second ?: "the phone"}." else "This phone (no SD card in).") {
        if (storages.size > 1) HiveToggle(storages.map { it.second }, storages.indexOfFirst { it.first == volume }.coerceAtLeast(0), { i -> volume = storages[i].first; settings.volume = volume })
    }
    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
        HiveField(folder, { folder = it; settings.folder = it }, "Folder in Music (blank: Music itself)", type = KeyboardType.Text, modifier = Modifier.fillMaxWidth())
        Text("Saved as Music/${folder.trim().trim('/').let { if (it.isBlank()) "" else "$it/" }}Artist/Album", style = HiveText.small, color = Hive.colors.textDim, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
    }
    var list by remember { mutableStateOf(false) }
    SettingRow("Downloads", "Albums coming in, song by song, and the latest done.") { HiveButton("Open") { list = true } }
    var history by remember { mutableStateOf(false) }
    var removed by remember { mutableStateOf<String?>(null) }
    SettingRow("Download history", removed ?: "Every download, by when you tapped Download. Undo one exactly.") { HiveButton("Open") { history = true } }
    if (history) DownloadHistoryDialog(onDismiss = { history = false }, onRemoved = { n ->
        removed = "Removed ${countOf(n, "song")}"
        (context.applicationContext as com.local.hive.mobile.HiveApp).requestRescan(delayMs = 0)
    })
    if (list) DownloadsSheet(onDismiss = { list = false })
}

