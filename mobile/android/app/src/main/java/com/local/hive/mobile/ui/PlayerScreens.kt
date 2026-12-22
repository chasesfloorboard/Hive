package com.local.hive.mobile.ui

import androidx.compose.ui.graphics.luminance
import com.local.hive.mobile.ui.theme.HiveIcons
import com.local.hive.mobile.ui.theme.LocalHiveColors
import com.local.hive.mobile.ui.theme.withAccent
import androidx.compose.runtime.CompositionLocalProvider
import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import com.local.hive.mobile.ui.theme.hiveGlass
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Download
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.local.hive.mobile.data.StreamTrack
import com.local.hive.mobile.data.Track
import com.local.hive.mobile.playback.NowPlaying
import com.local.hive.mobile.ui.theme.Hive
import com.local.hive.mobile.ui.theme.HiveAmbient
import com.local.hive.mobile.ui.theme.HiveGlassLayers
import com.local.hive.mobile.ui.theme.HiveShape
import com.local.hive.mobile.ui.theme.HiveText
import com.local.hive.mobile.ui.theme.Motion
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.animation.core.animateFloat
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import com.local.hive.mobile.playback.SleepTimer
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Album
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.hazeEffect
import com.local.hive.mobile.ui.theme.LocalHiveHaze
import com.local.hive.mobile.ui.theme.mix
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.unit.lerp as lerpDp
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics

private val MiniHeight = 68.dp
private val MiniMargin = 8.dp
private val MiniArt = 46.dp

/**
 * The player as one surface that grows from Hive's glass playbar into Now
 * Playing: the bar widens to the screen, the ambient backdrop comes up, and
 * the cover flies from the bar's thumbnail to the large cover. Drag it by
 * hand; it settles in 350 ms, quicker for a harder flick.
 */
@Composable
fun PlayerSheet(
    vm: MainViewModel,
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    queueOpen: Boolean,
    onQueueChange: (Boolean) -> Unit,
    onOpenAlbum: (Track) -> Unit,
    onOpenArtist: (Track) -> Unit,
    onInfo: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenEqualiser: () -> Unit,
    onOpenVisualizer: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onToast: (String) -> Unit = {},
) {
    AllowLandscape(open)
    val c = Hive.colors
    // The cover follows a sideways swipe on Now Playing; let go far or fast enough and the song changes.
    val swipe = remember { Animatable(0f) }
    val now by vm.nowPlaying.collectAsStateWithLifecycle()
    val nowArt by vm.nowArtworkUri.collectAsStateWithLifecycle()
    val aura by vm.aura.collectAsStateWithLifecycle()
    val frame = rotatingCover(nowArt, now.trackId)
    val activeAura = frame.aura ?: aura
    val density = LocalDensity.current
    val progress = remember { Animatable(if (open) 1f else 0f) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    var dragStart by remember { mutableFloatStateOf(0f) }
    var settleMs by remember { mutableStateOf<Int?>(null) }
    var artTarget by remember { mutableStateOf<Rect?>(null) }
    // True only while a finger is dragging the cover sideways — so the pan and the peeking neighbour
    // covers answer the drag, not the button-skip slide that also animates [swipe].
    var coverDragging by remember { mutableStateOf(false) }
    // A song changed by the buttons (or anything but a swipe) slides its cover in from the side it
    // comes from, as a swipe does; a swipe already animates itself, so it's left alone.
    val screenPx = with(density) { androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp.toPx() }
    var lastIndex by remember { mutableIntStateOf(now.queueIndex) }
    var lastId by remember { mutableStateOf(now.mediaId) }
    // The slide runs in its own job, not in the effect: a second change while it runs (quick skips,
    // or a skip during a crossfade, which moves on twice at once) used to cancel it halfway, and the
    // next change took the cover left off to the side for a swipe and left it there.
    val slideScope = rememberCoroutineScope()
    var slide by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // A crossfade's song comes in as its cover (below): it peeks in at the right edge while the
    // songs fade, and pops into place when the fade is done. cardPos: 2 off the screen, 1 peeking, 0 in place.
    var card by remember { mutableStateOf<com.local.hive.mobile.playback.Incoming?>(null) }
    val carded = remember { ArrayDeque<String>() }
    val cardPos = remember { Animatable(2f) }
    LaunchedEffect(now.incoming?.mediaId, now.incoming?.startedAt) {
        val inc = now.incoming ?: return@LaunchedEffect
        card = inc
        carded.addLast(inc.mediaId); while (carded.size > 4) carded.removeFirst()
        cardPos.snapTo(2f)
        cardPos.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 700f))
    }
    LaunchedEffect(now.incoming == null, now.mediaId) {
        val c0 = card ?: return@LaunchedEffect
        if (now.incoming != null) return@LaunchedEffect
        if (now.mediaId == c0.mediaId) cardPos.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = 520f))
        card = null
    }
    LaunchedEffect(now.mediaId) {
        val from = lastIndex
        val changed = lastId != null && lastId != now.mediaId
        lastIndex = now.queueIndex; lastId = now.mediaId
        if (!changed || now.mediaId in carded) return@LaunchedEffect
        val ownSlide = slide?.isActive == true
        if (!ownSlide && (swipe.isRunning || abs(swipe.value) > 1f)) return@LaunchedEffect
        slide?.cancel()
        // Forward comes in from the right, back from the left: by the button pressed, since in
        // shuffle the queue's order isn't the order songs play in.
        val dir = if (vm.player.wentBack()) -1 else 1
        slide = slideScope.launch {
            swipe.snapTo(dir * screenPx * 0.3f)
            swipe.animateTo(0f, spring(dampingRatio = 0.82f, stiffness = 420f))
        }
    }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val glass by com.local.hive.mobile.ui.theme.animateUiColorAsState(mix(c.accent, c.panelStrong.copy(alpha = 0.78f), 0.09f), tween(400), label = "barGlass")
    // Frosted like Hive's player bar: what scrolls under the bar is blurred, not just tinted.
    val haze = LocalHiveHaze.current
    val edge by com.local.hive.mobile.ui.theme.animateUiColorAsState(mix(c.accent, c.border, 0.14f), tween(400), label = "barEdge")

    LaunchedEffect(open) {
        val spec = settleMs?.let { tween<Float>(it, easing = Motion.Open) } ?: if (open) Motion.open() else Motion.close()
        settleMs = null
        progress.animateTo(if (open) 1f else 0f, spec)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val fullW = constraints.maxWidth
        val fullH = constraints.maxHeight
        val p = if (dragging) dragValue else progress.value
        val margin = with(density) { MiniMargin.toPx() }
        val miniH = with(density) { MiniHeight.toPx() }
        val miniTop = fullH - with(density) { navBottom.toPx() } - miniH - with(density) { 6.dp.toPx() }
        val travel = fullH - miniH
        val left = margin * (1 - p)
        val top = miniTop * (1 - p)
        val width = fullW - 2 * left
        val height = miniH + travel * p
        val corner = lerpDp(20.dp, 0.dp, p)

        val scope = rememberCoroutineScope()
        val dragModifier = Modifier.screenVerticalDrag(
            onStart = {
                dragStart = progress.value
                dragValue = progress.value
                dragging = true
                scope.launch { progress.stop() }
            },
            onDelta = { dy -> dragValue = (dragValue - dy / travel).coerceIn(0f, 1f) },
            onStop = { velocity ->
                // A clear flick wins; otherwise the direction of travel decides
                // once the sheet has moved 15% of the way.
                val moved = dragValue - dragStart
                val target = when {
                    velocity < -900f -> true
                    velocity > 900f -> false
                    moved > 0.15f -> true
                    moved < -0.15f -> false
                    else -> dragStart > 0.5f
                }
                scope.launch {
                    progress.snapTo(dragValue)
                    dragging = false
                    if (target != open) {
                        settleMs = Motion.settleMs(velocity)
                        onOpenChange(target)
                    } else {
                        progress.animateTo(if (target) 1f else 0f, tween(Motion.settleMs(velocity), easing = Motion.Open))
                    }
                }
            },
        )

        Box(
            Modifier
                .offset { IntOffset(left.roundToInt(), top.roundToInt()) }
                .requiredSize(with(density) { width.toDp() }, with(density) { height.toDp() })
                .shadow(lerpDp(18.dp, 0.dp, p), RoundedCornerShape(corner), ambientColor = c.accentGlow, spotColor = Color.Black)
                .clip(RoundedCornerShape(corner))
                .then(if (haze != null) Modifier.hazeEffect(haze, HazeStyle(backgroundColor = c.bg, tint = HazeTint(Color.Transparent), blurRadius = 28.dp, noiseFactor = 0.03f)) { inputScale = HazeInputScale.Auto } else Modifier)
                .background(lerp(glass, c.bg, p))
                .border(1.dp, edge.copy(alpha = edge.alpha * (1 - p)), RoundedCornerShape(corner)),
        ) {
            // One layer pinned to the screen holds the bar's controls and Now
            // Playing; the drag on it reads the finger against the screen.
            Box(
                Modifier
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(Constraints.fixed(fullW, fullH))
                        layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-left.roundToInt(), -top.roundToInt()) }
                    }
                    .then(dragModifier),
            ) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = Motion.SineInOut60.transform(((p - 0.15f) / 0.85f).coerceIn(0f, 1f)) }) {
                    FullPlayerContent(
                        vm, now, aura, frame,
                        onClose = { onOpenChange(false) },
                        queueOpen = queueOpen,
                        onQueueChange = onQueueChange,
                        swipe = swipe,
                        onOpenAlbum = onOpenAlbum,
                        onInfo = onInfo,
                        onAddToPlaylist = onAddToPlaylist,
                        onOpenLyrics = onOpenLyrics,
                        onOpenEqualiser = onOpenEqualiser,
                        onOpenVisualizer = onOpenVisualizer,
                        onOpenSettings = onOpenSettings,
                        onOpenArtist = onOpenArtist,
                        onToast = onToast,
                        onArtPlaced = { artTarget = it },
                        onCoverDrag = { coverDragging = it },
                    )
                }
                if (p < 0.3f) {
                    Playbar(
                        vm, now,
                        showArt = p == 0f,
                        modifier = Modifier
                            .offset { IntOffset(margin.roundToInt(), miniTop.roundToInt()) }
                            .requiredSize(with(density) { (fullW - 2 * margin).toDp() }, MiniHeight)
                            .alpha((1f - p / 0.25f).coerceIn(0f, 1f)),
                        onOpen = { onOpenChange(true) },
                        onOpenQueue = { onQueueChange(true) },
                    )
                }
            }
        }

        // The cover, flying between the bar's thumbnail and the large cover.
        val miniArtSize = with(density) { MiniArt.toPx() }
        val from = Rect(Offset(margin + with(density) { 11.dp.toPx() }, miniTop + (miniH - miniArtSize) / 2), Size(miniArtSize, miniArtSize))
        val to = artTarget
        // The covers a skip brings in, loaded ahead at this size: they slide in already there, not blank.
        val context = androidx.compose.ui.platform.LocalContext.current
        val coverPx = to?.width?.roundToInt()
        LaunchedEffect(now.nextArtworkUri, now.previousArtworkUri, coverPx) {
            if (coverPx == null || coverPx <= 0) return@LaunchedEffect
            val loader = coil3.SingletonImageLoader.get(context)
            listOfNotNull(now.nextArtworkUri, now.previousArtworkUri).forEach { uri ->
                loader.enqueue(
                    coil3.request.ImageRequest.Builder(context)
                        .data(uri)
                        .size(coverPx)
                        .precision(coil3.size.Precision.EXACT)
                        .listener(onSuccess = { r, ok ->
                            noteLoadedCover(r.data, ok.memoryCacheKey, ok.image.width.toLong() * ok.image.height)
                        })
                        .build()
                )
            }
        }
        if (to != null && p > 0f) {
            val eased = Motion.SineInOut80.transform(p)
            val r = androidx.compose.ui.geometry.lerp(from, to, eased)
            val animatedGlow by androidx.compose.animation.animateColorAsState(
                activeAura?.primary ?: c.accentGlow,
                animationSpec = tween(600),
                label = "coverGlow"
            )
            // While a finger drags the cover, the neighbour songs peek in from the side it's heading
            // toward: the next song from the right, the previous from the left, each one cover-width
            // out so they sit flush off-screen at rest and slide in with the drag.
            if (coverDragging) {
                val gap = with(density) { 16.dp.toPx() }
                val peekCorner = RoundedCornerShape(lerpDp(8.dp, 18.dp, eased))
                @Composable fun Peek(uri: String?, slot: Int) {
                    if (uri == null) return
                    Artwork(
                        uri,
                        Modifier
                            .offset { IntOffset((r.left + swipe.value * p + slot * (r.width + gap)).roundToInt(), r.top.roundToInt()) }
                            .requiredSize(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
                            .graphicsLayer { alpha = (abs(swipe.value) / (r.width * 0.5f)).coerceIn(0f, 1f) },
                        peekCorner,
                        if (now.isLive) Icons.Rounded.Radio else Icons.Rounded.MusicNote,
                        elevation = lerpDp(0.dp, 24.dp, eased),
                        highQuality = true,
                    )
                }
                Peek(now.nextArtworkUri, 1)      // to the right of the cover: revealed by a left drag
                Peek(now.previousArtworkUri, -1) // to the left: revealed by a right drag
            }
            Artwork(
                frame.current,
                Modifier
                    .offset { IntOffset((r.left + swipe.value * p).roundToInt(), r.top.roundToInt()) }
                    .requiredSize(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
                    .graphicsLayer { val f = (abs(swipe.value) / r.width).coerceIn(0f, 1f); alpha = 1f - f * 0.9f; rotationZ = swipe.value / r.width * 4f },
                RoundedCornerShape(lerpDp(8.dp, 18.dp, eased)),
                if (now.isLive) Icons.Rounded.Radio else Icons.Rounded.MusicNote,
                glow = animatedGlow,
                elevation = lerpDp(0.dp, 36.dp, eased),
                replacing = frame.previous,
                highQuality = true,
            )
            card?.let { inc -> CrossfadeCard(inc, cardPos.value, r, eased, p, fullW.toFloat()) }
        }
    }
}

/**
 * A vertical drag on a layer pinned to the screen, so its local positions are
 * screen positions even while the sheet moves. Only an unconsumed, mostly
 * vertical drag past touch slop starts it, so taps, buttons and the seek bar
 * keep working.
 */
private fun Modifier.screenVerticalDrag(onStart: () -> Unit, onDelta: (Float) -> Unit, onStop: (Float) -> Unit): Modifier = composed {
    val latestStart by rememberUpdatedState(onStart)
    val latestDelta by rememberUpdatedState(onDelta)
    val latestStop by rememberUpdatedState(onStop)
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var last = down.position
            var lastTime = down.uptimeMillis
            var started = false
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                tracker.addPosition(change.uptimeMillis, change.position)
                if (!started) {
                    if (change.isConsumed) break
                    val d = change.position - down.position
                    if (abs(d.y) > viewConfiguration.touchSlop && abs(d.y) > abs(d.x)) {
                        started = true
                        last = change.position
                        latestStart()
                    }
                    continue
                }
                change.consume()
                latestDelta(change.position.y - last.y)
                last = change.position
                lastTime = change.uptimeMillis
            }
            if (started) {
                // Some input sources end without a usable last sample; fall back
                // to the drag's average speed so a quick swipe still reads as one.
                val tracked = tracker.calculateVelocity().y
                val elapsed = (lastTime - down.uptimeMillis).coerceAtLeast(1L)
                latestStop(if (tracked != 0f) tracked else (last.y - down.position.y) / elapsed * 1000f)
            }
        }
    }
}

/**
 * The mini player: Hive's frosted bar holding Samsung Music's controls (cover,
 * song over artist, then Previous, Play, Next and Queue), the progress along
 * its lower edge. Swipe the song sideways to change it.
 */
@Composable
private fun Playbar(vm: MainViewModel, now: NowPlaying, showArt: Boolean, modifier: Modifier, onOpen: () -> Unit, onOpenQueue: () -> Unit) {
    val c = Hive.colors
    // Read while drawing only: the ticking position redraws the line, nothing else.
    val position = vm.position.collectAsStateWithLifecycle()
    val shift = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(modifier.clickable(onClick = onOpen)) {
        Canvas(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 18.dp).height(2.dp)) {
            drawRoundRect(c.text.copy(alpha = 0.08f), cornerRadius = CornerRadius(size.height))
            val progress = if (now.durationMs > 0) position.value.toFloat() / now.durationMs else 0f
            drawRoundRect(c.accent, size = Size(size.width * progress.coerceIn(0f, 1f), size.height), cornerRadius = CornerRadius(size.height))
        }
        Row(Modifier.fillMaxSize().padding(start = 11.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).fillMaxHeight()
                    .songSwipe(shift, scope, onNext = { vm.player.next() }, onPrevious = { vm.player.previousTrack() })
                    .graphicsLayer { translationX = shift.value; alpha = 1f - (abs(shift.value) / size.width).coerceIn(0f, 1f) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val nowArt by vm.nowArtworkUri.collectAsStateWithLifecycle()
                val barFrame = rotatingCover(nowArt, now.trackId)
                Crossfade(nowArt, animationSpec = Motion.swap(), modifier = Modifier.alpha(if (showArt) 1f else 0f), label = "barArt") { art ->
                    Artwork(if (art == nowArt) barFrame.current else art, Modifier.size(MiniArt), RoundedCornerShape(8.dp), if (now.isLive) Icons.Rounded.Radio else Icons.Rounded.MusicNote, replacing = barFrame.previous)
                }
                Crossfade(now.title to now.artist, animationSpec = Motion.swap(), modifier = Modifier.weight(1f), label = "barText") { (title, artist) ->
                    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(title.ifBlank { "Nothing playing" }, style = HiveText.rowStrong.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (artist.isNotBlank()) Text(artist, style = HiveText.rowSub, color = c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            SkipButton(HiveIcons.Previous, "Previous", forward = false, vm = vm, size = 44.dp, iconSize = 22.dp)
            AccentPlayButton(now.isPlaying, { vm.player.togglePlay() }, size = 42.dp)
            SkipButton(HiveIcons.Next, "Next", forward = true, vm = vm, size = 44.dp, iconSize = 22.dp)
            BarIcon(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", onOpenQueue, tint = c.textDim)
        }
    }
}

/**
 * A sideways swipe that changes the song: what's under the finger follows it
 * one-to-one, and on release it either flies off (a third of the way, or a
 * flick) and comes back in from the other side with the new song, or springs
 * back.
 */
internal fun Modifier.songSwipe(shift: Animatable<Float, *>, scope: kotlinx.coroutines.CoroutineScope, onNext: () -> Unit, onPrevious: () -> Unit, onActive: (Boolean) -> Unit = {}, onPan: (Float) -> Unit = {}): Modifier = composed {
    val next by rememberUpdatedState(onNext)
    val previous by rememberUpdatedState(onPrevious)
    val active by rememberUpdatedState(onActive)
    // Panning the audio and skipping the song share this one sideways drag: the drag pans (and the
    // neighbour cover peeks), and only a flick or a drag past [CoverSwipe.SKIP_FRACTION] of the width
    // commits the skip — a shorter drag pans and springs back, recentring the sound.
    val pan by rememberUpdatedState(onPan)
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    pointerInput(Unit) {
        val tracker = VelocityTracker()
        var lastPan = Float.NaN
        detectHorizontalDragGestures(
            onDragStart = { tracker.resetTracking(); lastPan = Float.NaN; active(true); scope.launch { shift.stop() } },
            onDragEnd = {
                active(false); pan(0f); lastPan = Float.NaN
                val v = tracker.calculateVelocity().x
                val w = size.width.toFloat()
                val go = when {
                    shift.value < -w * CoverSwipe.SKIP_FRACTION || v < -1_200f -> -1
                    shift.value > w * CoverSwipe.SKIP_FRACTION || v > 1_200f -> 1
                    else -> 0
                }
                scope.launch {
                    if (go == 0) { shift.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 500f), v); return@launch }
                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick)
                    shift.animateTo(go * w * 0.6f, tween(140, easing = Motion.SineOut90), v)
                    if (go < 0) next() else previous()
                    shift.snapTo(-go * w * 0.35f)
                    shift.animateTo(0f, tween(Motion.SWAP_MS, easing = Motion.Open))
                }
            },
            onDragCancel = { active(false); pan(0f); lastPan = Float.NaN; scope.launch { shift.animateTo(0f) } },
        ) { change, dx ->
            change.consume()
            tracker.addPosition(change.uptimeMillis, change.position)
            val at = shift.value + dx
            scope.launch { shift.snapTo(at) }
            // Pan the sound to follow the cover, sent only when it moves enough to matter so a fast drag
            // doesn't flood the session with commands.
            val b = CoverSwipe.balance(at, size.width.toFloat())
            if (lastPan.isNaN() || abs(b - lastPan) > 0.02f || (b == 0f && lastPan != 0f)) { lastPan = b; pan(b) }
        }
    }
}

/**
 * Now Playing, arranged as Samsung Music arranges it and lit as Hive lights
 * it: the cover-coloured ambient backdrop; the cover (drawn by [PlayerSheet]
 * so it can fly in, and swiped sideways to change songs); the song on the
 * left with ♥ on the right; a thin seek bar; the transport; and Lyrics and
 * the queue beneath. The queue opens right here: the cover shrinks to a
 * thumbnail beside the song and the queue fills the space it left.
 */
@Composable
private fun FullPlayerContent(
    vm: MainViewModel,
    now: NowPlaying,
    aura: AuraColors?,
    frame: CoverFrame,
    onClose: () -> Unit,
    queueOpen: Boolean,
    onQueueChange: (Boolean) -> Unit,
    swipe: Animatable<Float, *>,
    onOpenAlbum: (Track) -> Unit,
    onOpenArtist: (Track) -> Unit,
    onInfo: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenEqualiser: () -> Unit,
    onOpenVisualizer: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onToast: (String) -> Unit,
    onArtPlaced: (Rect) -> Unit,
    onCoverDrag: (Boolean) -> Unit = {},
) {
    val c = Hive.colors
    val themeName by vm.themeName.collectAsStateWithLifecycle()
    val isCoverTheme = themeName == com.local.hive.mobile.ui.theme.ThemeStore.COVER_ART
    val isLightBg = c.bg.luminance() > 0.4f
    val activeAura = frame.aura ?: aura
    val animatedPrimary by com.local.hive.mobile.ui.theme.animateUiColorAsState(
        if (isCoverTheme || isLightBg) c.ambientA else (activeAura?.primary?.copy(alpha = 0.7f) ?: c.ambientA),
        spec = tween(400),
        label = "playerAmbientA"
    )
    val animatedSecondary by com.local.hive.mobile.ui.theme.animateUiColorAsState(
        if (isCoverTheme || isLightBg) c.ambientB else (activeAura?.secondary?.copy(alpha = 0.6f) ?: c.ambientB),
        spec = tween(400),
        label = "playerAmbientB"
    )
    val animatedAccent by com.local.hive.mobile.ui.theme.animateUiColorAsState(
        if (isCoverTheme) c.accent else (activeAura?.accent ?: c.accent),
        spec = tween(400),
        label = "playerAccent"
    )
    val playerColors = remember(c, isCoverTheme, animatedAccent) { if (isCoverTheme) c else c.withAccent(animatedAccent) }

    CompositionLocalProvider(LocalHiveColors provides playerColors) {
        var current by remember { mutableStateOf<Track?>(null) }
        // What plays next, as the player will play it: with shuffle on, not the next song down the queue.
        val upNext = now.queue.getOrNull(now.nextIndex)
        var menu by remember { mutableStateOf(false) }
        var sleepMenu by remember { mutableStateOf(false) }
        var speedMenu by remember { mutableStateOf(false) }
        var signIn by remember { mutableStateOf(false) }
        val sleep by vm.sleep.collectAsStateWithLifecycle()
        val context = androidx.compose.ui.platform.LocalContext.current
        val shareSong = LocalShareSong.current
        val shareStream = LocalShareStream.current
        if (signIn) SoulseekSignInDialog(onDismiss = { signIn = false }, onSignedIn = { signIn = false; downloadStreams(context, listOf(nowStream(now)), onToast) })
        val scope = rememberCoroutineScope()
        val queueShown by androidx.compose.animation.core.animateFloatAsState(if (queueOpen) 1f else 0f, if (queueOpen) Motion.open() else Motion.close(), label = "queue")
        LaunchedEffect(now.trackId, now.queueIndex, now.queue.size) {
            current = now.trackId?.let { vm.tracksById(listOf(it)).firstOrNull() }
        }
        val nowArt by vm.nowArtworkUri.collectAsStateWithLifecycle()
        val nowLoved by vm.nowLoved.collectAsStateWithLifecycle()
        val isLoved = nowLoved == true

        // Hold the cover to see it full size and save it; a tap shows the lyrics (below).
        val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
        var viewingCover by remember { mutableStateOf(false) }
        if (viewingCover) CoverViewer(vm, listOfNotNull(current), nowArt, now.title.ifBlank { now.artist }) { viewingCover = false }

        HiveGlassLayers(Modifier.fillMaxSize(), content = {
            HiveAmbient(animatedPrimary, animatedSecondary, Modifier.fillMaxSize(), intensity = 1.25f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // Blur a quarter-size copy of the active rotating cover and scale it up from the center to cover edge-to-edge
                Crossfade(frame.current ?: nowArt, modifier = Modifier.fillMaxSize(), animationSpec = tween(400), label = "blurredBackdrop") { artModel ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        BlurredBackdropArt(artModel, Modifier.fillMaxSize(0.25f).graphicsLayer { scaleX = 4.5f; scaleY = 4.5f; alpha = 0.22f }.blur(24.dp))
                    }
                }
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.6f to c.bg.copy(alpha = 0.2f), 1f to c.bg.copy(alpha = 0.75f))))
        }, overlay = {
        BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            val landscape = maxWidth > maxHeight && maxWidth >= 520.dp
            val compact = maxHeight < 700.dp
            val topBar: @Composable () -> Unit = {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = if (landscape) 2.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    BarIcon(Icons.Rounded.KeyboardArrowDown, "Close player", onClose)
                    Column(Modifier.weight(1f).clickable { current?.let(onOpenAlbum) }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (queueOpen) "Playing tracks" else "Now playing", style = HiveText.small, color = c.textDim)
                        Crossfade(now.album, animationSpec = Motion.swap(), modifier = Modifier.fillMaxWidth(), label = "album") { album ->
                            Text(album.ifBlank { "Your library" }, style = HiveText.rowStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
                        }
                    }
                    Box {
                        BarIcon(Icons.Rounded.MoreVert, "More options", { menu = true })
                        HiveMenu(menu, { menu = false }) {
                            if (current != null) {
                                HiveMenuItem("Song info", Icons.Rounded.Info) { menu = false; current?.let(onInfo) }
                                HiveMenuItem("Add to playlist", Icons.AutoMirrored.Rounded.PlaylistAdd) { menu = false; current?.let(onAddToPlaylist) }
                                HiveMenuItem("Share", Icons.Rounded.Share) { menu = false; current?.let { shareSong(it) } }
                                HiveMenuItem("Go to album", Icons.Rounded.Album) { menu = false; current?.let(onOpenAlbum) }
                                HiveMenuItem("Go to artist", Icons.Rounded.Person) { menu = false; current?.let(onOpenArtist) }
                                // Songs like this one after it, in the queue: the song keeps playing.
                                HiveMenuItem("Auto DJ", Icons.Rounded.Radio) {
                                    menu = false
                                    val seed = current ?: return@HiveMenuItem
                                    scope.launch {
                                        val inQueue = now.queue.drop(now.queueIndex.coerceAtLeast(0)).mapNotNullTo(HashSet()) { it.trackId } // what's still to come
                                        val mix = vm.autoDj(listOf(seed)).filter { it.id !in inQueue }
                                        if (mix.isEmpty()) onToast("Nothing on this phone like ${seed.title} yet")
                                        else { vm.addToQueue(mix); onToast("Auto DJ added ${countOf(mix.size, "song")} like ${seed.title}") }
                                    }
                                }
                                HiveMenuDivider()
                            }
                            // A song from Apple Music or Spotify that isn't on the phone can be saved to it.
                            val streamed = now.trackId == null && (now.mediaId?.startsWith("am:") == true || now.mediaId?.startsWith("sp:") == true)
                            val fromPc = now.trackId == null && now.mediaId?.startsWith(com.local.hive.mobile.link.PcLibrary.MEDIA_PREFIX) == true
                            if (streamed || fromPc) {
                                val go = LocalStreamNav.current
                                // A streamed song is shareable too: its Apple Music / Spotify song links, looked up by name.
                                HiveMenuItem("Share", Icons.Rounded.Share) { menu = false; shareStream(nowStream(now)) }
                                HiveMenuItem("Go to album", Icons.Rounded.Album) { menu = false; go.album(nowStream(now)) }
                                HiveMenuItem("Go to artist", Icons.Rounded.Person) { menu = false; go.artist(nowStream(now)) }
                            }
                            if (streamed) {
                                // Downloaded with Soulseek, as the album pages' button does (YouTube Music only streams it).
                                HiveMenuItem("Download", Icons.Rounded.Download) {
                                    menu = false
                                    if (soulseekConfigured(context)) downloadStreams(context, listOf(nowStream(now)), onToast) else signIn = true
                                }
                                HiveMenuDivider()
                            }
                            if (now.mediaId?.startsWith("pod:") == true) HiveMenuItem("Speed · ${"%.2g".format(now.speed)}×", Icons.Rounded.Speed) { menu = false; speedMenu = true }
                            HiveMenuItem("Equaliser", Icons.Rounded.GraphicEq) { menu = false; onOpenEqualiser() }
                            HiveMenuItem("Visualizer", Icons.Rounded.Equalizer) { menu = false; onOpenVisualizer() }
                            HiveMenuItem(sleepLabel(sleep), Icons.Rounded.Bedtime) { menu = false; sleepMenu = true }
                            HiveMenuDivider()
                            HiveMenuItem("Settings", Icons.Rounded.Settings) { menu = false; onOpenSettings() }
                        }
                        HiveMenu(speedMenu, { speedMenu = false }) {
                            listOf(0.8f, 1f, 1.2f, 1.5f, 1.75f, 2f).forEach { x -> HiveMenuItem("${"%.2g".format(x)}×", if (now.speed == x) Icons.Rounded.Check else null) { speedMenu = false; vm.player.setSpeed(x) } }
                        }
                        HiveMenu(sleepMenu, { sleepMenu = false }) {
                            listOf(15, 30, 45, 60, 90).forEach { m -> HiveMenuItem("$m minutes", Icons.Rounded.Timer) { sleepMenu = false; vm.setSleepTimer(m) } }
                            HiveMenuItem("End of song", Icons.Rounded.MusicNote) { sleepMenu = false; vm.sleepAtEndOfSong() }
                            if (sleep != null) { HiveMenuDivider(); HiveMenuItem("Turn off", Icons.Rounded.Close, destructive = true) { sleepMenu = false; vm.cancelSleepTimer() } }
                        }
                    }
                }
            }
            if (landscape) {
                FullPlayerLandscapeContent(
                    vm = vm, now = now, current = current, upNext = upNext,
                    queueOpen = queueOpen, onQueueChange = onQueueChange,
                    swipe = swipe, topBar = topBar,
                    onOpenArtist = onOpenArtist, onOpenAlbum = onOpenAlbum,
                    onAddToPlaylist = onAddToPlaylist, onOpenLyrics = onOpenLyrics,
                    onOpenCoverViewer = { viewingCover = true },
                    onArtPlaced = onArtPlaced,
                )
            } else {
            Column(Modifier.fillMaxSize()) {
                topBar()

                // The stage: the cover at full size, or as a thumbnail over the queue.
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val full = minOf(maxWidth * (if (compact) 0.74f else 0.86f), maxHeight - 12.dp)
                    val small = 60.dp
                    val q = queueShown
                    val size = lerpDp(full, small, q)
                    val x = lerpDp((maxWidth - full) / 2, 20.dp, q)
                    val y = lerpDp((maxHeight - full) / 2, 4.dp, q)
                    Box(
                        Modifier
                            .offset(x, y)
                            .size(size)
                            .onGloballyPositioned { co -> onArtPlaced(Rect(co.localToRoot(Offset.Zero), co.localToRoot(Offset(co.size.width.toFloat(), co.size.height.toFloat())))) }
                            // Swipe the cover to change songs; tap it for the lyrics; hold it to view and save it.
                            .then(if (!queueOpen) Modifier.songSwipe(swipe, scope, onNext = { vm.player.next() }, onPrevious = { vm.player.previousTrack() }, onActive = onCoverDrag, onPan = { vm.player.setBalance(it) })
                                .pointerInput(now.isLive, nowArt) {
                                    detectTapGestures(
                                        onTap = { if (!now.isLive) onOpenLyrics() },
                                        // Hold any cover with a picture — including a streaming song's (Apple Music, etc.),
                                        // which reads as "live" but still has art to view and save.
                                        onLongPress = { if (nowArt != null) { haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); viewingCover = true } },
                                    )
                                } else Modifier.clickable { onQueueChange(false) }),
                    )
                    if (q > 0f) {
                        Column(Modifier.offset(20.dp + small + 14.dp, 4.dp).height(small).padding(end = 96.dp).alpha(q), verticalArrangement = Arrangement.Center) {
                            Text(now.title.ifBlank { "Nothing playing" }, style = HiveText.rowStrong.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(now.artist, style = HiveText.rowSub, color = c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (nowLoved != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 12.dp).alpha(q)) {
                            BarIcon(if (isLoved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (isLoved) "Remove from Favorites" else "Add to Favorites", { vm.toggleNowLoved() }, tint = if (isLoved) c.accent else c.textDim)
                        }
                        QueueList(
                            vm, Modifier.fillMaxSize().padding(top = small + 16.dp).graphicsLayer { alpha = q; translationY = (1f - q) * 48.dp.toPx() },
                            onOpenAlbum = onOpenAlbum, onOpenArtist = onOpenArtist, onAddToPlaylist = onAddToPlaylist,
                        )
                    }
                }

                androidx.compose.animation.AnimatedVisibility(!queueOpen, enter = androidx.compose.animation.expandVertically(Motion.close()) + androidx.compose.animation.fadeIn(Motion.close()), exit = androidx.compose.animation.shrinkVertically(Motion.open()) + androidx.compose.animation.fadeOut(Motion.underFade())) {
                    // As Samsung Music lays it out: the song centred under the cover, then
                    // the heart in the middle.
                    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp).padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        TrackMetaTransition(
                            now = now,
                            wentBack = { vm.player.wentBack() },
                            centered = true,
                            onArtistClick = { current?.let(onOpenArtist) },
                        )
                        NowHeart(vm, now.mediaId)
                    }
                }

                SeekBar(now, vm.position, onSeek = { vm.player.seekTo(it) })

                Row(Modifier.fillMaxWidth().height(if (compact) 80.dp else 92.dp).padding(horizontal = 18.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    // Shuffle and repeat mean nothing to a live station; their places stay so the row doesn't jump.
                    if (now.isLive) Spacer(Modifier.size(48.dp)) else ShuffleButton(now.shuffle) { vm.player.toggleShuffle() }
                    SkipButton(HiveIcons.Previous, "Previous", forward = false, vm = vm, iconSize = 36.dp)
                    AccentPlayButton(now.isPlaying, { vm.player.togglePlay() }, size = 72.dp)
                    SkipButton(HiveIcons.Next, "Next", forward = true, vm = vm, iconSize = 36.dp)
                    if (now.isLive) Spacer(Modifier.size(48.dp)) else RepeatButton(now.repeatMode) { vm.player.cycleRepeat() }
                }

                // Add to playlist on the left, what's next in the middle, the queue on the right.
                Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 8.dp).height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Song info is in the ⋮ menu; lyrics are a tap on the cover.
                    current?.let { t -> TransportButton(Icons.Rounded.Add, "Add to playlist", 26.dp) { onAddToPlaylist(t) } } ?: Spacer(Modifier.size(56.dp))
                    Text(
                        if (queueOpen) "${now.queueIndex + 1} of ${now.queue.size} · ${formatLength(now.queue.drop(now.queueIndex + 1).sumOf { it.durationMs })} left"
                        else upNext?.let { "Next: " + listOf(it.title, it.artist).filter { s -> s.isNotBlank() }.joinToString(" · ") } ?: "",
                        style = HiveText.small, color = c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.weight(1f).clip(HiveShape.pill).clickable { onQueueChange(!queueOpen) }.padding(horizontal = 8.dp, vertical = 10.dp),
                    )
                    TransportButton(Icons.AutoMirrored.Rounded.QueueMusic, if (queueOpen) "Close queue" else "Queue", 24.dp, active = if (queueOpen) true else null) { onQueueChange(!queueOpen) }
                }
            }
            }
        }
    })
    }
}

/**
 * The heart under the song, centred, as on the player and Hive's lock screen
 * alike: a library song's Love or a streamed song's like. Favoriting pops it;
 * opening on a favorite doesn't. Radio and podcasts keep its space empty.
 */
@Composable
internal fun NowHeart(vm: MainViewModel, mediaId: String?) {
    val c = Hive.colors
    val nowLoved by vm.nowLoved.collectAsStateWithLifecycle()
    val isLoved = nowLoved == true
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        val heart = remember { Animatable(1f) }
        var lovedBefore by remember(mediaId) { mutableStateOf(isLoved) }
        LaunchedEffect(isLoved, mediaId) {
            if (isLoved && !lovedBefore) { heart.snapTo(0.6f); heart.animateTo(1f, spring(dampingRatio = 0.32f, stiffness = 650f)) }
            lovedBefore = isLoved
        }
        if (nowLoved != null) Box(Modifier.graphicsLayer { scaleX = heart.value; scaleY = heart.value }) {
            TransportButton(if (isLoved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (isLoved) "Remove from Favorites" else "Add to Favorites", 26.dp, tint = if (isLoved) c.accent else c.text) { vm.toggleNowLoved() }
        }
        else Spacer(Modifier.size(56.dp))
    }
}

@Composable
internal fun TransportButton(icon: ImageVector, label: String, iconSize: Dp, active: Boolean? = null, tint: Color? = null, onClick: () -> Unit) {
    val c = Hive.colors
    val shown by com.local.hive.mobile.ui.theme.animateUiColorAsState(tint ?: when (active) { null -> c.text; true -> c.accent; false -> c.textDim }, tween(150), label = "tint")
    Box(Modifier.size(56.dp).clip(CircleShape).pressable(onClick, 0.86f), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = shown, modifier = Modifier.size(iconSize))
        if (active == true) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp).size(4.dp).clip(CircleShape).background(shown))
    }
}

/**
 * Previous or Next: a tap skips; held, it scrubs through the song playing, faster the longer it's
 * held (2 s steps, growing to 15 s).
 */
@Composable
internal fun SkipButton(icon: ImageVector, label: String, forward: Boolean, vm: MainViewModel, size: Dp = 56.dp, iconSize: Dp) {
    val c = Hive.colors
    val scope = rememberCoroutineScope()
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var held by remember { mutableStateOf(false) }
    val scale by androidx.compose.animation.core.animateFloatAsState(if (held) 0.86f else 1f, spring(stiffness = 900f, dampingRatio = 0.7f), label = "skipPress")
    val skip = { if (forward) vm.player.next() else vm.player.previous() }
    Box(
        Modifier.size(size).graphicsLayer { scaleX = scale; scaleY = scale }.clip(CircleShape)
            .semantics { role = androidx.compose.ui.semantics.Role.Button; onClick { skip(); true } }
            .pointerInput(forward) {
                detectTapGestures(onPress = {
                    held = true
                    var scrubbing = false
                    val job = scope.launch {
                        kotlinx.coroutines.delay(380)
                        scrubbing = true
                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        var step = 2_000L
                        var n = 0
                        while (true) {
                            vm.player.seekBy(if (forward) step else -step)
                            kotlinx.coroutines.delay(110)
                            if (++n % 8 == 0) step = (step * 1.6f).toLong().coerceAtMost(15_000L)
                        }
                    }
                    val released = tryAwaitRelease()
                    job.cancel()
                    held = false
                    if (released && !scrubbing) skip()
                })
            },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = c.text, modifier = Modifier.size(iconSize)) }
}

/** Hive's shuffle button, as on the PC: straight arrows when off, crossed (and lit) when on. */
@Composable
internal fun ShuffleButton(on: Boolean, onClick: () -> Unit) =
    TransportButton(if (on) HiveIcons.Shuffle else HiveIcons.ShuffleOff, if (on) "Shuffle on" else "Shuffle off", 26.dp, active = on, onClick = onClick)

/** Hive's repeat button, as on the PC: off (struck through), the whole queue, or one song. */
@Composable
internal fun RepeatButton(mode: Int, onClick: () -> Unit) = when (mode) {
    Player.REPEAT_MODE_ONE -> TransportButton(HiveIcons.RepeatOne, "Repeat single song", 26.dp, active = true, onClick = onClick)
    Player.REPEAT_MODE_ALL -> TransportButton(HiveIcons.RepeatAll, "Repeat queue", 26.dp, active = true, onClick = onClick)
    else -> TransportButton(HiveIcons.RepeatOff, "Play through and stop", 26.dp, active = false, onClick = onClick)
}

/** Hive's seek row: the control track, accent progress, a thumb that grows under the finger, tabular times. */
@Composable
internal fun SeekBar(now: NowPlaying, position: kotlinx.coroutines.flow.StateFlow<Long>, onSeek: (Long) -> Unit, tapToSeek: Boolean = true, holdToSeek: Boolean = false) {
    val c = Hive.colors
    if (now.isLive) { LiveBar(now); return }
    val positionMs by position.collectAsStateWithLifecycle()
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var scrub by remember { mutableStateOf<Float?>(null) }
    val fraction = (scrub ?: if (now.durationMs > 0) positionMs.toFloat() / now.durationMs else 0f).coerceIn(0f, 1f)
    val thumb by animateDpAsState(if (scrub != null) 18.dp else 12.dp, spring(stiffness = 700f), label = "thumb")
    val track by animateDpAsState(if (scrub != null) 6.dp else 4.dp, spring(stiffness = 700f), label = "track")
    Column(Modifier.fillMaxWidth().padding(horizontal = 26.dp).padding(top = 18.dp)) {
        Canvas(
            Modifier.fillMaxWidth().height(28.dp)
                // Tap-to-seek is off on the lock screen: the Pixel's under-display fingerprint sensor
                // sits behind this bar, so a press to unlock used to register as a tap and jump the
                // song's time. Drag-only means a stationary fingerprint press does nothing.
                .then(if (tapToSeek) Modifier.pointerInput(now.durationMs) { detectTapGestures { onSeek(((it.x / size.width).coerceIn(0f, 1f) * now.durationMs).toLong()) } } else Modifier)
                .pointerInput(now.durationMs, holdToSeek) {
                    if (holdToSeek) {
                        // Lock screen: the Pixel's under-display fingerprint sensor sits behind this
                        // bar. Arm scrubbing only after a deliberate long press, with a haptic bump to
                        // say "unlocked", and only commit a seek if the finger actually moved — so even
                        // resting a finger on the sensor to unlock can never jump the song's time.
                        var dragged = false
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                dragged = false
                                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                scrub = (it.x / size.width).coerceIn(0f, 1f)
                            },
                            onDragEnd = { if (dragged) scrub?.let { onSeek((it * now.durationMs).toLong()) }; scrub = null },
                            onDragCancel = { scrub = null },
                        ) { change, _ -> dragged = true; scrub = (change.position.x / size.width).coerceIn(0f, 1f) }
                    } else {
                        detectHorizontalDragGestures(
                            onDragStart = { scrub = (it.x / size.width).coerceIn(0f, 1f) },
                            onDragEnd = { scrub?.let { onSeek((it * now.durationMs).toLong()) }; scrub = null },
                            onDragCancel = { scrub = null },
                        ) { change, _ -> scrub = (change.position.x / size.width).coerceIn(0f, 1f) }
                    }
                },
        ) {
            val h = track.toPx()
            val cy = size.height / 2
            drawRoundRect(c.text.copy(alpha = 0.12f), Offset(0f, cy - h / 2), Size(size.width, h), CornerRadius(h / 2))
            drawRoundRect(c.accent, Offset(0f, cy - h / 2), Size(size.width * fraction, h), CornerRadius(h / 2))
            drawCircle(c.accentGlow, thumb.toPx(), Offset(size.width * fraction, cy))
            drawCircle(c.text, thumb.toPx() / 2, Offset(size.width * fraction, cy))
        }
        Row(Modifier.fillMaxWidth()) {
            Text(formatDuration((fraction * now.durationMs).toLong()), style = HiveText.numbers, color = c.textDim, modifier = Modifier.weight(1f))
            // The end time: the song's length, or tap for the time left (with a minus); the choice is kept.
            val context = androidx.compose.ui.platform.LocalContext.current
            val prefs = remember { context.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE) }
            var showLeft by remember { mutableStateOf(prefs.getBoolean("player.showTimeLeft", false)) }
            Text(
                when { now.durationMs <= 0 -> "--:--"; showLeft -> "-" + formatDuration(now.durationMs - (fraction * now.durationMs).toLong()); else -> formatDuration(now.durationMs) },
                style = HiveText.numbers, color = c.textDim,
                modifier = Modifier.clip(HiveShape.pill).clickable { showLeft = !showLeft; prefs.edit().putBoolean("player.showTimeLeft", showLeft).apply() }.padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

/** "Sleep timer", or what is left of it; the minutes tick down while the menu is shown. */
@Composable
private fun sleepLabel(sleep: SleepTimer?): String {
    val now by produceState(System.currentTimeMillis(), sleep) { while (true) { value = System.currentTimeMillis(); kotlinx.coroutines.delay(15_000) } }
    return when {
        sleep == null -> "Sleep timer"
        sleep.endOfSong -> "Sleep timer · end of song"
        else -> "Sleep timer · ${((sleep.endsAt!! - now + 59_999) / 60_000).coerceAtLeast(1)} min left"
    }
}

/** In place of the seek bar for a radio station: a pulsing LIVE mark and the station. */
@Composable
private fun LiveBar(now: NowPlaying) {
    val c = Hive.colors
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "live")
    val a by pulse.animateFloat(1f, 0.25f, androidx.compose.animation.core.infiniteRepeatable(tween(900), androidx.compose.animation.core.RepeatMode.Reverse), label = "liveDot")
    Row(Modifier.fillMaxWidth().padding(horizontal = 26.dp).padding(top = 18.dp).height(46.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).alpha(if (now.isPlaying) a else 0.4f).clip(CircleShape).background(Color(0xFFFF5A5A)))
        Spacer(Modifier.width(8.dp))
        Text("LIVE", style = HiveText.label, color = c.text)
        Spacer(Modifier.width(10.dp))
        Text(now.station, style = HiveText.small, color = c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The streamed song playing, as a streamed song (for downloading it). */
private fun nowStream(now: com.local.hive.mobile.playback.NowPlaying) =
    StreamTrack(now.mediaId.orEmpty(), if (now.mediaId?.startsWith("sp:") == true) "Spotify" else "Apple Music", now.title, now.artist, now.album, now.durationMs, now.artworkUri.orEmpty(), "", "")


/**
 * The song a crossfade brings in, as its cover: [pos] 2 is off the screen to the right, 1 peeking in
 * at the right edge (while the songs fade), 0 in place over the cover (it pops there when done).
 */
@Composable
private fun CrossfadeCard(inc: com.local.hive.mobile.playback.Incoming, pos: Float, r: Rect, eased: Float, p: Float, screenW: Float) {
    val density = LocalDensity.current
    val peekLeft = screenW - r.width * 0.2f
    val x = if (pos <= 1f) r.left + (peekLeft - r.left) * pos else peekLeft + (screenW + 8f - peekLeft) * (pos - 1f)
    Artwork(
        inc.artworkUri,
        Modifier
            .offset { IntOffset(x.roundToInt(), r.top.roundToInt()) }
            .requiredSize(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
            .graphicsLayer { rotationZ = pos.coerceIn(0f, 1f) * 3f; alpha = p },
        RoundedCornerShape(lerpDp(8.dp, 18.dp, eased)),
        Icons.Rounded.MusicNote,
        elevation = 28.dp,
    )
}
