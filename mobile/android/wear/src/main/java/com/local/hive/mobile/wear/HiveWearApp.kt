package com.local.hive.mobile.wear

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.produceState
import androidx.compose.runtime.collectAsState
import com.local.hive.mobile.wear.data.HiveAccent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CircularProgressIndicator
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
import com.local.hive.mobile.wearlink.WearLink
import com.local.hive.mobile.wearlink.WearPrediction
import com.local.hive.mobile.wearlink.WearTap
import com.local.hive.mobile.wearlink.WearSong
import com.local.hive.mobile.wearlink.WearState
import kotlinx.coroutines.delay

private object Routes {
    const val NOW_PLAYING = "now_playing"
    const val UP_NEXT = "up_next"
}

/** A locally-predicted state (and the cover to show) applied the instant a control is tapped, until the phone's real push reconciles it. */
private data class Optimistic(val tap: WearTap, val before: WearState, val state: WearState, val artwork: Bitmap?)

@Composable
fun HiveWearApp(ambient: Boolean = false) {
    val context = LocalContext.current
    val link = remember { PhoneLink(context) }
    DisposableEffect(Unit) {
        link.start()
        onDispose { link.stop() }
    }
    // Optimistic overlay: a control tap updates the watch instantly from a locally-predicted state, so the
    // UI never waits on the phone round-trip. The moment the phone's authoritative push lands, it clears.
    var optimistic by remember { mutableStateOf<Optimistic?>(null) }

    // `ambient` is a parameter that flips as the watch dozes. A NavHost builds its graph once (remembered), so
    // a destination that read `ambient` — or the collected state below — from this enclosing scope would
    // capture the *first* value and freeze. rememberUpdatedState keeps a stable State we read INSIDE each
    // destination, and the song/cover StateFlows are likewise collected INSIDE the destinations, so they
    // actually recompose when the phone publishes. (This was the "app stuck on Nothing playing" bug.)
    val currentAmbient by rememberUpdatedState(ambient)

    HiveWearTheme {
        val nav = rememberSwipeDismissableNavController()
        SwipeDismissableNavHost(navController = nav, startDestination = Routes.NOW_PLAYING) {
            composable(Routes.NOW_PLAYING) {
                // Plain collectAsState (not ...WithLifecycle) so the song + cover keep updating while the watch
                // dozes in ambient — the lifecycle drops below STARTED there, which would freeze the last frame.
                // Collected HERE, inside the destination, so these reads are tracked and the screen recomposes.
                val realState by link.state.collectAsState()
                val reachable by link.reachable.collectAsState()
                val realArtwork by link.artwork.collectAsState()
                // The tap's result stays on screen until the phone's state agrees with it -- not until the
                // phone's next update, which can predate the tap and flick the screen back for a moment.
                LaunchedEffect(realState) {
                    val o = optimistic ?: return@LaunchedEffect
                    if (WearPrediction.settled(o.tap, o.before, o.state, realState)) optimistic = null
                }
                // Safety net: if a command is lost and the phone never pushes back, don't strand on a guess.
                LaunchedEffect(optimistic) { if (optimistic != null) { delay(WearPrediction.GIVE_UP_MS); optimistic = null } }
                val state = optimistic?.state ?: realState
                val artwork = optimistic?.artwork ?: realArtwork
                NowPlayingScreen(
                    title = state.title,
                    artist = state.artist,
                    isPlaying = state.isPlaying,
                    hasSong = state.hasSong,
                    reachable = reachable,
                    positionMs = state.positionMs,
                    durationMs = state.durationMs,
                    artwork = artwork,
                    isAmbient = currentAmbient,
                    accentArgb = state.accentArgb,
                    upNextCount = state.upNext.size,
                    onToggle = {
                        val base = optimistic?.state ?: realState
                        optimistic = Optimistic(WearTap.TOGGLE, base, base.copy(isPlaying = !base.isPlaying), optimistic?.artwork ?: realArtwork)
                        link.toggle()
                    },
                    onNext = {
                        val base = optimistic?.state ?: realState
                        // Show the next song and its prefetched cover at once; accent falls back to the cover. A
                        // second quick skip has no prefetched cover yet (the phone prefetched only the one after
                        // the real song), so it shows none rather than the wrong one.
                        val art = if (optimistic == null) link.nextArtwork.value else null
                        optimistic = Optimistic(WearTap.NEXT, base, WearLink.advanceToNext(base), art)
                        link.next()
                    },
                    onPrevious = {
                        val base = optimistic?.state ?: realState
                        optimistic = Optimistic(WearTap.PREVIOUS, base, base.copy(positionMs = 0L), optimistic?.artwork ?: realArtwork)
                        link.previous()
                    },
                    onUpNext = { nav.navigate(Routes.UP_NEXT) },
                )
            }
            composable(Routes.UP_NEXT) {
                val state by link.state.collectAsState()
                UpNextScreen(state.upNext, onPlay = { song ->
                    if (song.index >= 0) link.playAt(song.index)
                    nav.popBackStack()
                })
            }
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
    positionMs: Long,
    durationMs: Long,
    artwork: Bitmap?,
    isAmbient: Boolean,
    accentArgb: Int,
    upNextCount: Int,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onUpNext: () -> Unit,
) {
    when {
        !reachable -> MessageScreen("Phone out of reach", "Hive plays from your phone and the watch drives it in the background — it reconnects when your phone's nearby.")
        !hasSong -> MessageScreen("Nothing playing", "Start a song in Hive and control it from here — no need to open the app.")
        else -> if (isAmbient) {
            // Dozing: just the cover and the time. Controls return on tap / wrist-lift (which exits ambient).
            AmbientNowPlaying(artwork)
        } else {
            // The ring ticks forward locally between phone updates (position is a snapshot at publish time).
            var progress by remember { mutableFloatStateOf(0f) }
            LaunchedEffect(positionMs, durationMs, isPlaying) {
                if (durationMs <= 0L) {
                    progress = 0f
                } else {
                    var p = positionMs
                    progress = (p.toFloat() / durationMs).coerceIn(0f, 1f)
                    while (isPlaying && p < durationMs) {
                        delay(1000)
                        p += 1000
                        progress = (p.toFloat() / durationMs).coerceIn(0f, 1f)
                    }
                }
            }
            // Wear the EXACT accent the phone app is showing (published in the state). Until that arrives —
            // on an older phone, or for the instant after an optimistic skip — derive the colour from the
            // cover that's actually on screen, computed off the in-memory bitmap so it tracks immediately.
            val localAccent by produceState(Color(HiveAccent.AMBER), artwork) {
                val art = artwork
                value = if (art == null) Color(HiveAccent.AMBER)
                else withContext(Dispatchers.Default) { Color(HiveAccent.fromBitmap(art)) }
            }
            val accent = if (accentArgb != 0) Color(accentArgb) else localAccent
            // A dark glyph on a light accent, a light glyph on a dark one — the play button stays legible.
            val onAccent = Color(HiveAccent.onAccent(accent.toArgb()))
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                // Cover art, sharp and full-bleed, as the backdrop — the song's art is the point. A gentle
                // top/bottom gradient keeps it visible in the middle while the time, title and buttons stay
                // legible over it (text also carries a shadow).
                if (artwork != null) {
                    // The cover is shown sharp — it's the point of the screen. The controls stay legible over
                    // it with the gradient scrim below and a shadow on the text (no cover blur: it read as poor
                    // cover quality, which is the opposite of what this screen is for).
                    Image(
                        bitmap = artwork.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(
                                0.0f to Color.Black.copy(alpha = 0.45f),
                                0.32f to Color.Black.copy(alpha = 0.12f),
                                0.60f to Color.Black.copy(alpha = 0.12f),
                                1.0f to Color.Black.copy(alpha = 0.58f),
                            ),
                        ),
                    )
                }
                // Progress ring hugging the bezel.
                CircularProgressIndicator(
                    progress = progress,
                    modifier = Modifier.fillMaxSize().padding(2.dp),
                    strokeWidth = 4.dp,
                    indicatorColor = accent,
                    trackColor = Color.White.copy(alpha = 0.18f),
                )
                // Nudged down so the time clears the progress ring at 12 o'clock.
                TimeText(modifier = Modifier.padding(top = 10.dp))
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    val textShadow = Shadow(color = Color.Black.copy(alpha = 0.85f), offset = Offset(0f, 1f), blurRadius = 8f)
                    Text(
                        text = title,
                        style = MaterialTheme.typography.title3.copy(shadow = textShadow),
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = artist,
                        style = MaterialTheme.typography.body2.copy(shadow = textShadow),
                        color = Color.White.copy(alpha = 0.85f),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(onClick = onPrevious, colors = ButtonDefaults.secondaryButtonColors()) {
                            Icon(IconSkipPrevious, contentDescription = "Previous")
                        }
                        Button(
                            onClick = onToggle,
                            modifier = Modifier.size(56.dp),
                            colors = ButtonDefaults.buttonColors(backgroundColor = accent, contentColor = onAccent),
                        ) {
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
                        Spacer(Modifier.height(8.dp))
                        CompactChip(
                            onClick = onUpNext,
                            label = { Text("Queue") },
                            colors = ChipDefaults.secondaryChipColors(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UpNextScreen(upNext: List<WearSong>, onPlay: (WearSong) -> Unit) {
    if (upNext.isEmpty()) {
        MessageScreen("Queue", "Nothing queued after this song.")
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
                    text = "Queue",
                    style = MaterialTheme.typography.title3,
                    color = MaterialTheme.colors.primary,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            items(upNext) { song ->
                Chip(
                    onClick = { onPlay(song) },
                    label = { Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = { Text(song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** The dozing (ambient) view: the cover art dimmed for power/burn-in, with the time. No controls. */
@Composable
private fun AmbientNowPlaying(artwork: Bitmap?) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        if (artwork != null) {
            Image(
                bitmap = artwork.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            // Heavier scrim than the interactive screen — lower brightness while always-on.
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)))
        }
        TimeText()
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
