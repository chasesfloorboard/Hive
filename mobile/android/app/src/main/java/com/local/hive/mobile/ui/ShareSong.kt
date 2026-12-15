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

/**
 * Ask-once Share for a downloaded song. Tapping Share opens a small sheet with a
 * Spotify link and an Apple Music link (so a friend can open the song on their
 * own service), plus "Send file" — the normal Android file share of the audio,
 * the way Samsung Music shares a track. Streamed songs (Apple Music / Spotify)
 * get only the two links; see their own menus.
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

/** A deep link to a service's search for this exact song — opens the song on that service. */
private fun searchLink(base: String, artist: String, title: String): String {
    val q = listOf(artist, title).filter { it.isNotBlank() }.joinToString(" ")
    return base + URLEncoder.encode(q, "UTF-8")
}

@Composable
private fun ShareSongDialog(track: Track, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = Hive.colors
    val who = track.artist.ifBlank { track.albumArtist }
    val spotifyUrl = searchLink("https://open.spotify.com/search/", who, track.title)
    val appleUrl = searchLink("https://music.apple.com/us/search?term=", who, track.title)
    val shareTitle = "Share “${track.title}”"

    HiveDialog(onDismiss = onDismiss, padding = PaddingValues(14.dp), spacing = 2.dp) {
        Text(
            shareTitle,
            style = HiveText.year,
            color = c.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp),
        )
        HiveMenuItem("Spotify link", Icons.Rounded.Link) {
            Share.text(context, spotifyUrl, shareTitle)
            onDismiss()
        }
        HiveMenuItem("Apple Music link", Icons.Rounded.Link) {
            Share.text(context, appleUrl, shareTitle)
            onDismiss()
        }
        HiveMenuDivider()
        HiveMenuItem("Send file", Icons.Rounded.LibraryMusic) {
            Share.tracks(context, listOf(track))
            onDismiss()
        }
    }
}

/** The Spotify and Apple Music links for a streamed song: its own service URL where we have it, else a search. */
private fun streamLinks(s: StreamTrack): Pair<String, String> {
    val spotify = when {
        "open.spotify.com" in s.url -> s.url
        s.url.startsWith("spotify:") -> "https://open.spotify.com/" + s.url.removePrefix("spotify:").replace(':', '/')
        else -> searchLink("https://open.spotify.com/search/", s.artist, s.title)
    }
    val apple = if ("music.apple.com" in s.url) s.url
        else searchLink("https://music.apple.com/us/search?term=", s.artist, s.title)
    return spotify to apple
}

@Composable
private fun ShareStreamDialog(stream: StreamTrack, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = Hive.colors
    val (spotifyUrl, appleUrl) = streamLinks(stream)
    val shareTitle = "Share “${stream.title}”"

    HiveDialog(onDismiss = onDismiss, padding = PaddingValues(14.dp), spacing = 2.dp) {
        Text(
            shareTitle,
            style = HiveText.year,
            color = c.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp),
        )
        HiveMenuItem("Spotify link", Icons.Rounded.Link) {
            Share.text(context, spotifyUrl, shareTitle)
            onDismiss()
        }
        HiveMenuItem("Apple Music link", Icons.Rounded.Link) {
            Share.text(context, appleUrl, shareTitle)
            onDismiss()
        }
    }
}
