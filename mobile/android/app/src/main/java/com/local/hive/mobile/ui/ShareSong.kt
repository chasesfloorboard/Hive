package com.local.hive.mobile.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Share
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import com.local.hive.mobile.data.StreamTrack
import com.local.hive.mobile.data.Track
import com.local.hive.mobile.ui.theme.Hive
import com.local.hive.mobile.ui.theme.HiveText
import java.net.URLEncoder
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue

/**
 * Ask-once Share for a song in the library. Tapping Share opens a small sheet with
 * the song's real Apple Music and Spotify pages, found on the web (so a friend can
 * open it on their own service), plus "Send file", the normal Android file share
 * of the audio. Albums get the same sheet (ShareAlbumDialog). Streamed songs
 * (Apple Music / Spotify) get only the two links.
 *
 * Provided once near the app root ([ShareSongHost]); every Share button just
 * calls [LocalShareSong]`.current(track)`, so there is one dialog, not one per
 * screen.
 */
val LocalShareSong = staticCompositionLocalOf<(Track) -> Unit> { {} }

/** Renders the Share sheet when [track] is non-null. Host near the app root beside the other overlays. */
@Composable
fun ShareSongOverlay(track: Track?, onDismiss: () -> Unit) {
    if (track != null) ShareSongDialog(track, onDismiss)
}

/**
 * Share for a streamed song (Apple Music / Spotify) that isn't downloaded: just
 * the two service links — no "Send file", since there is no file.
 */
val LocalShareStream = staticCompositionLocalOf<(StreamTrack) -> Unit> { {} }

@Composable
fun ShareStreamOverlay(stream: StreamTrack?, onDismiss: () -> Unit) {
    if (stream != null) ShareStreamDialog(stream, onDismiss)
}

/** A link to a service's search, used when the song or album itself can't be found there. */
private fun searchLink(base: String, artist: String, title: String): String {
    val q = listOf(artist, title).filter { it.isNotBlank() }.joinToString(" ")
    return base + URLEncoder.encode(q, "UTF-8")
}

private fun spotifySearch(artist: String, name: String) = searchLink("https://open.spotify.com/search/", artist, name)
private fun appleSearch(artist: String, name: String) = searchLink("https://music.apple.com/us/search?term=", artist, name)

private fun linkFinder(context: android.content.Context) = (context.applicationContext as com.local.hive.mobile.HiveAppBase).musicLinks

@Composable
private fun ShareSongDialog(track: Track, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val who = track.artist.ifBlank { track.albumArtist }
    ShareLinksDialog(
        title = "Share “${track.title}”",
        find = { linkFinder(context).song(who, track.title, track.album, track.durationMs) },
        appleFallback = appleSearch(who, track.title),
        spotifyFallback = spotifySearch(who, track.title),
        sendLabel = "Send file",
        onSend = { Share.tracks(context, listOf(track)) },
        onDismiss = onDismiss,
    )
}

/**
 * Share for an album in the library: its Apple Music and Spotify pages, found on the web, and "Send files"
 * (the album's own audio files, the normal Android share).
 */
@Composable
fun ShareAlbumDialog(tracks: List<Track>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val first = tracks.firstOrNull() ?: return
    val who = first.albumArtist.ifBlank { first.artist }
    ShareLinksDialog(
        title = "Share “${first.album}”",
        find = { linkFinder(context).album(who, first.album) },
        appleFallback = appleSearch(who, first.album),
        spotifyFallback = spotifySearch(who, first.album),
        sendLabel = if (tracks.size == 1) "Send file" else "Send ${tracks.size} files",
        onSend = { Share.tracks(context, tracks) },
        onDismiss = onDismiss,
    )
}

@Composable
private fun ShareStreamDialog(stream: StreamTrack, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // Its own service's link where it has one (the other service's found from it), else found by name.
    val own = when {
        "open.spotify.com" in stream.url || "music.apple.com" in stream.url -> stream.url
        stream.url.startsWith("spotify:") -> "https://open.spotify.com/" + stream.url.removePrefix("spotify:").replace(':', '/')
        else -> null
    }
    ShareLinksDialog(
        title = "Share “${stream.title}”",
        find = {
            if (own == null) linkFinder(context).song(stream.artist, stream.title, stream.album, stream.durationMs)
            else linkFinder(context).fromLink(own).let { found ->
                if ("spotify" in own) found.copy(spotify = own) else found.copy(apple = own)
            }
        },
        appleFallback = if (own != null && "apple" in own) own else appleSearch(stream.artist, stream.title),
        spotifyFallback = if (own != null && "spotify" in own) own else spotifySearch(stream.artist, stream.title),
        sendLabel = null,
        onSend = {},
        onDismiss = onDismiss,
    )
}

/**
 * The Share sheet: Apple Music link, Spotify link, and (for files) the normal file share. The links are looked
 * up as the sheet opens; tapping one before the lookup is done shares it the moment it's found. A song or album
 * the service doesn't have gets a search link there instead, and the sheet says so.
 */
@Composable
private fun ShareLinksDialog(
    title: String,
    find: suspend () -> com.local.hive.mobile.discovery.MusicLinks,
    appleFallback: String,
    spotifyFallback: String,
    sendLabel: String?,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val c = Hive.colors
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val lookup = androidx.compose.runtime.remember {
        scope.async { runCatching { find() }.getOrDefault(com.local.hive.mobile.discovery.MusicLinks()) }
    }
    val found by androidx.compose.runtime.produceState<com.local.hive.mobile.discovery.MusicLinks?>(null, lookup) { value = lookup.await() }
    fun share(pick: (com.local.hive.mobile.discovery.MusicLinks) -> String?, fallback: String) {
        scope.launch {
            Share.text(context, pick(lookup.await()) ?: fallback, title)
            onDismiss()
        }
    }

    HiveDialog(onDismiss = onDismiss, padding = PaddingValues(14.dp), spacing = 2.dp) {
        Text(
            title,
            style = HiveText.year,
            color = c.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 2.dp),
        )
        val note = when (val f = found) {
            null -> "Finding it on Apple Music and Spotify…"
            else -> listOfNotNull(if (f.apple == null) "Apple Music" else null, if (f.spotify == null) "Spotify" else null)
                .takeIf { it.isNotEmpty() }?.let { "Not found on ${it.joinToString(" or ")}: that link opens a search there." }
        }
        if (note != null) Text(note, style = HiveText.small, color = c.textDim, modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp))
        HiveMenuItem("Apple Music link", Icons.Rounded.Link) { share({ it.apple }, appleFallback) }
        HiveMenuItem("Spotify link", Icons.Rounded.Link) { share({ it.spotify }, spotifyFallback) }
        if (sendLabel != null) {
            HiveMenuDivider()
            HiveMenuItem(sendLabel, Icons.Rounded.LibraryMusic) {
                onSend()
                onDismiss()
            }
        }
    }
}
