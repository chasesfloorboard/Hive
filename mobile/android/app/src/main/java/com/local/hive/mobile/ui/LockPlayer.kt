package com.local.hive.mobile.ui

import androidx.compose.ui.graphics.luminance
import com.local.hive.mobile.ui.theme.HiveIcons
import com.local.hive.mobile.ui.theme.LocalHiveColors
import com.local.hive.mobile.ui.theme.withAccent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.CompositionLocalProvider
import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.local.hive.mobile.ui.theme.Hive
import com.local.hive.mobile.ui.theme.HiveAmbient
import com.local.hive.mobile.ui.theme.HiveShape
import com.local.hive.mobile.ui.theme.HiveText
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/**
 * Hive over the lock screen while music plays, as Samsung Music's lock
 * player: the time and date, the cover lit and blurred behind (swipe it to
 * change songs, tap it for the lyrics, tap the lyrics for the cover again),
 * the song, the seek bar, and the controls with shuffle and repeat. Swiping
 * up hands over to the phone's own unlock.
 */
@Composable
fun LockPlayer(vm: MainViewModel, onUnlock: () -> Unit) {
    val c = Hive.colors
    val themeName by vm.themeName.collectAsStateWithLifecycle()
    val isCoverTheme = themeName == com.local.hive.mobile.ui.theme.ThemeStore.COVER_ART
    val isLightBg = c.bg.luminance() > 0.4f
    val now by vm.nowPlaying.collectAsStateWithLifecycle()
    val nowArt by vm.nowArtworkUri.collectAsStateWithLifecycle()
    val aura by vm.aura.collectAsStateWithLifecycle()
    val frame = rotatingCover(nowArt, now.trackId)
    val activeAura = frame.aura ?: aura
    val animatedPrimary by com.local.hive.mobile.ui.theme.animateUiColorAsState(
        if (isCoverTheme || isLightBg) c.ambientA else (activeAura?.primary?.copy(alpha = 0.7f) ?: c.ambientA),
        spec = tween(400),
        label = "lockAmbientA"
    )
    val animatedSecondary by com.local.hive.mobile.ui.theme.animateUiColorAsState(
        if (isCoverTheme || isLightBg) c.ambientB else (activeAura?.secondary?.copy(alpha = 0.6f) ?: c.ambientB),
        spec = tween(400),
        label = "lockAmbientB"
    )
    val animatedAccent by com.local.hive.mobile.ui.theme.animateUiColorAsState(
        if (isCoverTheme) c.accent else (activeAura?.accent ?: c.accent),
        spec = tween(400),
        label = "lockAccent"
    )
    val animatedGlow by com.local.hive.mobile.ui.theme.animateUiColorAsState(
        if (isCoverTheme || isLightBg) c.accentGlow else (activeAura?.primary ?: c.accentGlow),
        spec = tween(400),
        label = "lockGlow"
    )
    val lockColors = remember(c, isCoverTheme, animatedAccent) { if (isCoverTheme) c else c.withAccent(animatedAccent) }

    CompositionLocalProvider(LocalHiveColors provides lockColors) {
        val clock by produceState(LocalDateTime.now()) { while (true) { value = LocalDateTime.now(); kotlinx.coroutines.delay(1_000) } }
        val swipe = remember { Animatable(0f) }
        val scope = rememberCoroutineScope()
        var lift by remember { mutableFloatStateOf(0f) }
        var showLyrics by remember { mutableStateOf(false) }
        var showQueue by remember { mutableStateOf(false) }

        Box(
            Modifier.fillMaxSize().background(c.bg).pointerInput(Unit) {
                // A swipe up from anywhere below the cover opens the phone's unlock.
                detectVerticalDragGestures(onDragEnd = { if (lift < -size.height * 0.12f) onUnlock(); lift = 0f }, onDragCancel = { lift = 0f }) { change, dy ->
                    change.consume(); lift = (lift + dy).coerceAtMost(0f)
                }
            },
        ) {
            HiveAmbient(animatedPrimary, animatedSecondary, Modifier.fillMaxSize(), intensity = 1.25f)
            // Blur a fifth-size copy of the active rotating cover and scale it up: crossfading smoothly!
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // Blur a quarter-size copy of the active rotating cover and scale it up from the center to cover edge-to-edge
                Crossfade(frame.current ?: nowArt, modifier = Modifier.fillMaxSize(), animationSpec = tween(600), label = "lockBackdrop") { artModel ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        BlurredBackdropArt(artModel, Modifier.fillMaxSize(0.25f).graphicsLayer { scaleX = 4.5f; scaleY = 4.5f; alpha = 0.3f }.blur(24.dp))
                    }
                }
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to c.bg.copy(alpha = 0.35f), 0.5f to Color.Transparent, 1f to c.bg.copy(alpha = 0.8f))))

            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                    .graphicsLayer { translationY = lift * 0.35f; alpha = 1f - (abs(lift) / 900f).coerceIn(0f, 0.5f) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // The phone's own choice of 12- or 24-hour time, as its lock screen shows it.
                val context = androidx.compose.ui.platform.LocalContext.current
                val pattern = if (android.text.format.DateFormat.is24HourFormat(context)) "H:mm" else "h:mm"
                Text(clock.format(DateTimeFormatter.ofPattern(pattern)), style = HiveText.heroTitle.copy(fontSize = 76.sp, lineHeight = 80.sp, fontWeight = FontWeight.Light), color = c.text, modifier = Modifier.padding(top = 28.dp))
                Text(clock.format(DateTimeFormatter.ofPattern("EEEE, MMMM d")), style = HiveText.rowStrong, color = c.text.copy(alpha = 0.85f))
                Spacer(Modifier.weight(1f))
                // The cover and the lyrics share one place; a tap on either shows the other. The cover's
                // shadow fades faster than the cover, so it never shows through the half-faded picture.
                val coverShown by androidx.compose.animation.core.animateFloatAsState(if (showLyrics) 0f else 1f, label = "lockCover")
                Box(Modifier.fillMaxWidth(0.82f).aspectRatio(1f), contentAlignment = Alignment.Center) {
                    // Tapping a synced line jumps the song there; a tap on the empty space goes back to the cover.
                    if (coverShown < 1f) LyricsBody(vm, Modifier.fillMaxSize().graphicsLayer { alpha = 1f - coverShown }.clip(HiveShape.art).background(c.bg.copy(alpha = 0.35f)), onLine = { vm.player.seekTo(it) }, onTap = { showLyrics = false }, compact = true)
                    if (coverShown > 0f) {
                        // The next and previous songs' covers peek in from the side the drag heads toward, one
                        // cover-width out so they sit flush off-screen at rest and slide in with the swipe.
                        LockNeighbourCover(now.nextArtworkUri, 1, swipe, coverShown)      // right: revealed by a left drag
                        LockNeighbourCover(now.previousArtworkUri, -1, swipe, coverShown) // left: revealed by a right drag
                        Artwork(
                            frame.current,
                            Modifier.fillMaxWidth(0.95f).aspectRatio(1f)
                                .graphicsLayer { alpha = coverShown }
                                .songSwipe(swipe, scope, onNext = { vm.player.next() }, onPrevious = { vm.player.previousTrack() }, onPan = { vm.player.setBalance(it) })
                                .pointerInput(Unit) { detectTapGestures { showLyrics = true } }
                                .graphicsLayer { translationX = swipe.value; alpha = 1f - (abs(swipe.value) / size.width).coerceIn(0f, 0.9f) },
                            HiveShape.art, Icons.Rounded.MusicNote, glow = animatedGlow, elevation = 34.dp * (coverShown * coverShown * coverShown),
                            replacing = frame.previous,
                            highQuality = true,
                        )
                    }
                }
                TrackMetaTransition(
                    now = now,
                    wentBack = { vm.player.wentBack() },
                    centered = true,
                    artistColor = c.textDim,
                    modifier = Modifier.padding(top = 26.dp, start = 8.dp, end = 8.dp),
                )
                // The heart where the player has it: centred under the song.
                NowHeart(vm, now.mediaId)
                // Hold-to-scrub only while the phone is still locked: the Pixel's fingerprint sensor sits
                // behind this bar, so a press to unlock must never register as a tap/drag and jump the
                // song's time. Once unlocked (the player lingers after a face/fingerprint unlock), that
                // risk is gone, so the bar goes back to normal tap-and-drag scrubbing — no long press.
                val locked by rememberKeyguardLocked()
                SeekBar(now, vm.position, onSeek = { vm.player.seekTo(it) }, tapToSeek = !locked, holdToSeek = locked)
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(96.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                // As in the player: shuffle and repeat mean nothing to a live station, but keep their places.
                if (now.isLive) Spacer(Modifier.size(48.dp)) else ShuffleButton(now.shuffle) { vm.player.toggleShuffle() }
                TransportButton(HiveIcons.Previous, "Previous", 38.dp) { vm.player.previous() }
                AccentPlayButton(now.isPlaying, { vm.player.togglePlay() }, size = 74.dp)
                TransportButton(HiveIcons.Next, "Next", 38.dp) { vm.player.next() }
                if (now.isLive) Spacer(Modifier.size(48.dp)) else RepeatButton(now.repeatMode) { vm.player.cycleRepeat() }
            }
            Spacer(Modifier.weight(0.5f))
            Icon(Icons.Rounded.KeyboardArrowUp, null, tint = c.textDim, modifier = Modifier.size(22.dp))
            Text("Swipe up to unlock", style = HiveText.small, color = c.textDim, modifier = Modifier.padding(bottom = 18.dp))
        }

            // The queue reaches the lock screen too: a button in the top corner opens it, and it
            // slides up over the player as its own panel. Tapping a song jumps to it; the chevron closes.
            Box(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 10.dp, end = 10.dp)) {
                BarIcon(Icons.AutoMirrored.Rounded.QueueMusic, "Show the queue", { showQueue = true }, tint = c.textDim)
            }
            AnimatedVisibility(
                showQueue,
                enter = slideInVertically(tween(260)) { it } + fadeIn(tween(260)),
                exit = slideOutVertically(tween(220)) { it } + fadeOut(tween(220)),
            ) {
                Column(
                    Modifier.fillMaxSize().background(c.bg.copy(alpha = 0.97f)).statusBarsPadding().navigationBarsPadding()
                        // Swallow vertical drags on the panel's own chrome so they never reach the
                        // swipe-up-to-unlock gesture behind it; the queue list keeps its own scroll.
                        .pointerInput(Unit) { detectVerticalDragGestures(onDragEnd = {}, onDragCancel = {}) { change, _ -> change.consume() } },
                ) {
                    Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 10.dp, top = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Up next", style = HiveText.rowStrong.copy(fontWeight = FontWeight.SemiBold), color = c.text, modifier = Modifier.weight(1f))
                        BarIcon(Icons.Rounded.KeyboardArrowDown, "Close the queue", { showQueue = false }, tint = c.textDim)
                    }
                    QueueList(vm, Modifier.weight(1f).fillMaxWidth(), onOpenAlbum = {}, onOpenArtist = {}, onAddToPlaylist = {})
                }
            }
    }
    }
}

/**
 * A neighbouring song's cover peeking beside the lock-player cover during a sideways swipe: [slot] -1 sits
 * it one cover-width to the left (revealed by a right drag, toward the previous song), +1 to the right
 * (revealed by a left drag, toward the next). It rides the same [swipe] as the cover and fades in with the
 * drag, so at rest it sits flush off-screen. [swipe] is read inside graphicsLayer so dragging never recomposes.
 */
@Composable
private fun LockNeighbourCover(uri: String?, slot: Int, swipe: Animatable<Float, *>, coverShown: Float) {
    if (uri == null) return
    Artwork(
        uri,
        Modifier.fillMaxWidth(0.95f).aspectRatio(1f).graphicsLayer {
            translationX = swipe.value + slot * (size.width + 16.dp.toPx())
            alpha = (abs(swipe.value) / (size.width * 0.5f)).coerceIn(0f, 1f) * coverShown
        },
        HiveShape.art, Icons.Rounded.MusicNote,
        highQuality = true,
    )
}
