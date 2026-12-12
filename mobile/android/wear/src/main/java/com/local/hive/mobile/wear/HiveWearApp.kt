package com.local.hive.mobile.wear

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.local.hive.mobile.wearlink.WearSong

private object Routes {
    const val NOW_PLAYING = "now_playing"
    const val UP_NEXT = "up_next"
}

@Composable
fun HiveWearApp() {
    val context = LocalContext.current
    val link = remember { PhoneLink(context) }
    DisposableEffect(Unit) {
        link.start()
        onDispose { link.stop() }
    }
    val state by link.state.collectAsStateWithLifecycle()
    val reachable by link.reachable.collectAsStateWithLifecycle()

    HiveWearTheme {
        val nav = rememberSwipeDismissableNavController()
        SwipeDismissableNavHost(navController = nav, startDestination = Routes.NOW_PLAYING) {
            composable(Routes.NOW_PLAYING) {
                NowPlayingScreen(
                    title = state.title,
                    artist = state.artist,
                    isPlaying = state.isPlaying,
                    hasSong = state.hasSong,
                    reachable = reachable,
                    upNextCount = state.upNext.size,
                    onToggle = link::toggle,
                    onNext = link::next,
                    onPrevious = link::previous,
                    onUpNext = { nav.navigate(Routes.UP_NEXT) },
                )
            }
            composable(Routes.UP_NEXT) { UpNextScreen(state.upNext) }
        }
    }
}

@Composable
private fun NowPlayingScreen(
    title: String,
    artist: String,
    isPlaying: Boolean,
    hasSong: Boolean,
    reachable: Boolean,
    upNextCount: Int,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onUpNext: () -> Unit,
) {
    when {
        // The phone (not the app) is out of reach — off, Bluetooth off, or too far. No need to open Hive:
        // once the phone's nearby, the watch drives it in the background.
        !reachable -> MessageScreen("Phone out of reach", "Hive plays from your phone and the watch drives it in the background — it reconnects when your phone's nearby.")
        !hasSong -> MessageScreen("Nothing playing", "Start a song in Hive and control it from here — no need to open the app.")
        else -> Scaffold(timeText = { TimeText() }) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.title3,
                    color = MaterialTheme.colors.onBackground,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = artist,
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(onClick = onPrevious, colors = ButtonDefaults.secondaryButtonColors()) {
                        Icon(IconSkipPrevious, contentDescription = "Previous")
                    }
                    Button(onClick = onToggle, modifier = Modifier.size(56.dp)) {
                        Icon(
                            imageVector = if (isPlaying) IconPause else IconPlay,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                        )
                    }
                    Button(onClick = onNext, colors = ButtonDefaults.secondaryButtonColors()) {
                        Icon(IconSkipNext, contentDescription = "Next")
                    }
                }
                if (upNextCount > 0) {
                    Spacer(Modifier.height(10.dp))
                    CompactChip(
                        onClick = onUpNext,
                        label = { Text("Up next · $upNextCount") },
                        colors = ChipDefaults.secondaryChipColors(),
                    )
                }
            }
        }
    }
}

@Composable
private fun UpNextScreen(upNext: List<WearSong>) {
    if (upNext.isEmpty()) {
        MessageScreen("Up next", "Nothing queued after this song.")
        return
    }
    val listState = rememberScalingLazyListState()
    Scaffold(
        timeText = { TimeText() },
        vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            item {
                Text(
                    text = "Up next",
                    style = MaterialTheme.typography.title3,
                    color = MaterialTheme.colors.primary,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            items(upNext) { song ->
                Chip(
                    onClick = {},
                    label = { Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = { Text(song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** A centered title + explanatory line — Hive's honest state for a screen with no data yet. */
@Composable
private fun MessageScreen(title: String, body: String) {
    Scaffold(timeText = { TimeText() }) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.title3,
                color = MaterialTheme.colors.primary,
                textAlign = TextAlign.Center,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onBackground,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}
