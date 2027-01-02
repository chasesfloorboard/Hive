package com.local.hive.mobile.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.graphics.luminance
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import kotlinx.coroutines.launch
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.local.hive.mobile.discovery.Lyrics
import com.local.hive.mobile.ui.theme.Hive
import com.local.hive.mobile.ui.theme.HiveAmbient
import com.local.hive.mobile.ui.theme.HiveGlassLayers
import com.local.hive.mobile.ui.theme.HiveShape
import com.local.hive.mobile.ui.theme.HiveText
import com.local.hive.mobile.ui.theme.hiveGlass
import kotlinx.coroutines.delay

/**
 * Lyrics for the playing song, as Hive's highlighted lyrics: synced lines
 * light up with the song and keep the current line in view, and a tap on a
 * line jumps there. Plain lyrics simply scroll.
 */
@Composable
fun LyricsScreen(vm: MainViewModel, onClose: () -> Unit) {
    val c = Hive.colors
    // The lyrics page is something to watch, not just tap: hold the screen on
    // while it's open so it doesn't time out mid-song, and let it sleep again
    // the moment the reader backs out. Scoped here only — the rest of Hive never
    // keeps the screen awake.
    KeepScreenAwake()
    val now by vm.nowPlaying.collectAsStateWithLifecycle()
    val nowArt by vm.nowArtworkUri.collectAsStateWithLifecycle()
    val aura by vm.aura.collectAsStateWithLifecycle()
    var refresh by remember { mutableIntStateOf(0) }

    val themeName by vm.themeName.collectAsStateWithLifecycle()
    val useThemeAmbient = themeName == com.local.hive.mobile.ui.theme.ThemeStore.COVER_ART || c.bg.luminance() > 0.4f
    HiveGlassLayers(Modifier.fillMaxSize(), content = {
        HiveAmbient(
            if (useThemeAmbient) c.ambientA else (aura?.primary?.copy(alpha = 0.75f) ?: c.ambientA),
            if (useThemeAmbient) c.ambientB else (aura?.secondary?.copy(alpha = 0.6f) ?: c.ambientB),
            Modifier.fillMaxSize().background(c.bg),
            intensity = if (useThemeAmbient) 1.0f else 1.3f,
        )
    }, overlay = {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(nowArt, Modifier.size(46.dp), RoundedCornerShape(8.dp))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(now.title, style = HiveText.rowStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(now.artist, style = HiveText.small, color = c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                // Fix or type the words: kept for the song and written into its file.
                var editing by remember { mutableStateOf(false) }
                Box(Modifier.padding(end = 8.dp).size(42.dp).hiveGlass(CircleShape).clickable { editing = true }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Edit, "Edit lyrics", tint = c.text, modifier = Modifier.size(20.dp))
                }
                if (editing) LyricsEditor(vm, now, onDismiss = { editing = false }) { refresh++ }
                AccentPlayButton(now.isPlaying, { vm.player.togglePlay() }, size = 42.dp)
                Box(Modifier.padding(start = 8.dp).size(42.dp).hiveGlass(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.KeyboardArrowDown, "Close lyrics", tint = c.text, modifier = Modifier.size(24.dp))
                }
            }
            LyricsBody(vm, Modifier.weight(1f).fillMaxWidth(), onLine = { vm.player.seekTo(it) }, refresh = refresh)
        }
    })
}

/**
 * When the synced-lyrics view may auto-follow the current line. Pure, so the hand-scroll grace period is
 * unit-tested rather than left to a Compose effect.
 */
object LyricsAutoScroll {
    /** How long after the reader's last hand-scroll before the view follows the highlighted line again. */
    const val RESUME_AFTER_MS = 4_000L

    /**
     * Whether the view may follow the highlighted line now. It follows until the reader scrolls the
     * lyrics by hand, then steps aside and resumes [RESUME_AFTER_MS] after their last hand-scroll — so a
     * glance ahead isn't permanent, yet reading is never yanked back while they're still scrolling. A
     * fresh view or a song change sets [lastScrollMs] to 0, so following takes over at once.
     */
    fun follows(nowMs: Long, lastScrollMs: Long): Boolean = msUntilResume(nowMs, lastScrollMs) <= 0L

    /** Milliseconds until following may resume: 0 when it already may (no hand-scroll yet, or the grace has passed). */
    fun msUntilResume(nowMs: Long, lastScrollMs: Long): Long =
        if (lastScrollMs == 0L) 0L else (lastScrollMs + RESUME_AFTER_MS - nowMs).coerceAtLeast(0L)
}

/**
 * The playing song's lyrics: synced lines light up with the song and keep
 * the current line in view; plain lyrics simply scroll. A tap on a synced
 * line always calls [onLine] with its time (jump there); [onTap], when given,
 * takes a tap on the empty space around the lines (the lock screen's lyrics go
 * back to the cover) — the line's own tap is consumed first, so tapping a line
 * jumps without also dismissing. [compact] for a panel the size of a cover
 * rather than a whole page.
 */
@Composable
fun LyricsBody(vm: MainViewModel, modifier: Modifier, onLine: (Long) -> Unit = {}, onTap: (() -> Unit)? = null, compact: Boolean = false, refresh: Int = 0) {
    val c = Hive.colors
    val now by vm.nowPlaying.collectAsStateWithLifecycle()
    var lyrics by remember { mutableStateOf<Lyrics?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(now.mediaId, now.title, refresh) {
        loading = refresh == 0
        lyrics = runCatching { vm.lyrics(now) }.getOrNull()
        loading = false
    }
    // A 30-second preview is a clip from inside the song, so its clock can't drive synced lines.
    val fullLength = now.queue.getOrNull(now.queueIndex)?.durationMs ?: 0
    val preview = now.trackId == null && now.durationMs in 1..40_000 && fullLength > 60_000
    val lines = remember(lyrics, preview) { if (preview) emptyList() else lyrics?.lines().orEmpty() }

    // The player reports its position twice a second; between reports the position is projected forward.
    val reported by vm.position.collectAsStateWithLifecycle()
    var position by remember { mutableLongStateOf(reported) }
    LaunchedEffect(reported, now.isPlaying) {
        val base = reported
        val at = System.currentTimeMillis()
        position = base
        while (now.isPlaying) { delay(80); position = base + (System.currentTimeMillis() - at) }
    }
    val active = remember(lines, position) { lines.indexOfLast { it.timeMs <= position + 150 } }
    val list = rememberLazyListState()
    val density = LocalDensity.current
    val lead = if (compact) 90.dp else 220.dp
    // The view follows the highlighted line until the reader scrolls the lyrics by hand; it then steps
    // aside and resumes a few seconds after their last hand-scroll, so a glance ahead isn't permanent yet
    // reading is never yanked back mid-scroll. A fresh view or a song change (lastScrollMs = 0) follows at once.
    var lastScrollMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(list) {
        // Only a finger on the list emits a DragInteraction — our own scrolls never do — so these fire
        // exactly when the reader moves the lyrics themselves. Each one restarts the grace.
        list.interactionSource.interactions.collect { i ->
            if (i is DragInteraction.Start || i is DragInteraction.Stop || i is DragInteraction.Cancel)
                lastScrollMs = System.currentTimeMillis()
        }
    }
    // A song change clears any hand-scroll grace so the next song follows its own current line at once,
    // rather than staying put under the previous song's grace window.
    LaunchedEffect(now.mediaId) { lastScrollMs = 0L }
    LaunchedEffect(active, lastScrollMs, lines.size) {
        if (lines.isEmpty()) return@LaunchedEffect
        // Wait out any hand-scroll grace; if the reader is still scrolling when it elapses, leave them be.
        val remaining = LyricsAutoScroll.msUntilResume(System.currentTimeMillis(), lastScrollMs)
        if (remaining > 0) {
            delay(remaining)
            if (!LyricsAutoScroll.follows(System.currentTimeMillis(), lastScrollMs)) return@LaunchedEffect
        }
        // The list must have laid out before we scroll to the current line. A scroll issued before the first
        // layout is a no-op — and when the lyrics are opened near the end of a song the current line never
        // changes afterward, so nothing re-fires to move it, and it stays stuck at the very top. Waiting for
        // the first layout is what makes opening the lyrics jump straight to the highlighted line.
        if (list.layoutInfo.totalItemsCount == 0) snapshotFlow { list.layoutInfo.totalItemsCount }.first { it > 0 }
        // Before the first line (a song's intro) sit at the top; otherwise keep the current line a third down.
        if (active < 0) { list.scrollToItem(0); return@LaunchedEffect }
        if (list.isScrollInProgress) snapshotFlow { list.isScrollInProgress }.first { !it }
        list.animateScrollToItem(active, scrollOffset = -with(density) { lead.roundToPx() })
    }
    val tapAll = if (onTap != null) Modifier.pointerInput(onTap) { detectTapGestures { onTap() } } else Modifier
    Column(modifier.then(tapAll)) {
        val l = lyrics
        when {
            loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = c.accent) }
            l == null -> Box(Modifier.weight(1f).fillMaxWidth().padding(if (compact) 12.dp else 32.dp), contentAlignment = Alignment.Center) {
                EmptyState("No lyrics found", "LRCLIB and Genius don't have words for this song.")
            }
            lines.isNotEmpty() -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(top = if (compact) 40.dp else 120.dp, bottom = if (compact) 160.dp else 320.dp)) {
                itemsIndexed(lines) { i, line -> LyricLineRow(line.text, i == active, i < active, compact, { onLine(line.timeMs) }) }
            }
            else -> Text(
                if (l.synced) l.lines().joinToString("\n") { it.text } else l.text, style = HiveText.body.copy(fontSize = if (compact) 17.sp else 19.sp, lineHeight = if (compact) 26.sp else 30.sp, fontWeight = FontWeight.Medium), color = c.text,
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = if (compact) 18.dp else 26.dp, vertical = 24.dp),
            )
        }
        if (l != null) Text(if (preview && l.synced) "Lyrics from ${l.source} · they follow along when the full song plays" else "Lyrics from ${l.source}", style = HiveText.small, color = c.textDimmer, modifier = Modifier.padding(start = if (compact) 18.dp else 26.dp, bottom = 10.dp, top = 6.dp))
    }
}

@Composable
private fun LyricLineRow(text: String, current: Boolean, past: Boolean, compact: Boolean, onClick: (() -> Unit)?) {
    val c = Hive.colors
    val color by com.local.hive.mobile.ui.theme.animateUiColorAsState(when { current -> c.text; past -> c.text.copy(alpha = 0.42f); else -> c.text.copy(alpha = 0.30f) }, tween(260), label = "line")
    val scale by animateFloatAsState(if (current) 1f else 0.94f, tween(260), label = "lineScale")
    val side = if (compact) 18.dp else 26.dp
    if (text.isBlank()) {
        // An instrumental gap: a short accent bar rather than an empty row.
        Box(Modifier.padding(horizontal = side, vertical = 14.dp).width(if (current) 46.dp else 22.dp).height(4.dp).clip(HiveShape.pill).background(if (current) c.accent else c.text.copy(alpha = 0.2f)))
        return
    }
    Text(
        text, color = color,
        style = HiveText.body.copy(fontSize = if (compact) 21.sp else 25.sp, lineHeight = if (compact) 28.sp else 33.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
        modifier = Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = side, vertical = if (compact) 7.dp else 9.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f) },
    )
}

/**
 * The playing song's lyrics as text to fix or type. Lines stamped [mm:ss.xx]
 * stay synced. Saved for the song, and into the file when it's on the phone
 * (and so to Hive on the PC).
 */
@Composable
private fun LyricsEditor(vm: MainViewModel, now: com.local.hive.mobile.playback.NowPlaying, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val c = Hive.colors
    val toast = LocalToast.current
    val write = rememberWriteAccess(toast)
    var text by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(now.mediaId) { text = runCatching { vm.lyrics(now)?.text }.getOrNull().orEmpty() }
    HiveDialog(onDismiss, wide = true) {
        Text("Edit lyrics", style = HiveText.year, color = c.text)
        Text("Lines starting with a time like [01:23.45] light up with the song.", style = HiveText.small, color = c.textDim)
        val t = text
        if (t == null) Busy("Reading the lyrics…") else androidx.compose.foundation.text.BasicTextField(
            t, { text = it }, textStyle = HiveText.body.copy(color = c.text), cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
            modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 420.dp).clip(RoundedCornerShape(12.dp)).background(c.bg.copy(alpha = 0.35f)).padding(12.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            HiveButton("Cancel") { onDismiss() }
            HiveButton("Save", primary = true, enabled = t != null) {
                val words = text.orEmpty()
                scope.launch {
                    val track = now.trackId?.let { vm.track(it) }
                    vm.saveOwnLyrics(now.artist, now.title, words)
                    onSaved(); onDismiss()
                    if (track == null || !com.local.hive.mobile.data.TagWriter.canWrite(track)) { toast("Lyrics saved"); return@launch }
                    write(listOf(track)) { allowed -> vm.saveEdits(allowed.associateWith { com.local.hive.mobile.data.TagEdit(lyrics = words) }) { toast(if (it.startsWith("Saved")) "Lyrics saved" else it) } }
                }
            }
        }
    }
}
