package com.local.hive.mobile.ui

import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.draw.shadow
import com.local.hive.mobile.data.Track
import androidx.compose.foundation.border
import com.local.hive.mobile.ui.theme.hiveGlassBorder
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.local.hive.mobile.R
import com.local.hive.mobile.ui.theme.Hive
import com.local.hive.mobile.ui.theme.HiveAmbient
import com.local.hive.mobile.ui.theme.HiveGlassLayers
import com.local.hive.mobile.ui.theme.HiveShape
import com.local.hive.mobile.ui.theme.HiveText
import com.local.hive.mobile.ui.theme.LocalHiveColors
import com.local.hive.mobile.ui.theme.Motion
import com.local.hive.mobile.ui.theme.withAccent
import kotlinx.coroutines.launch

/**
 * The whole app wears your Hive theme (the same CSS variables as the PC), with
 * the accent and ambient colours taken from the playing cover, as Hive does.
 */
@Composable
fun HiveRoot(vm: MainViewModel, openPlayerInitially: Boolean) = HiveThemed(vm) { ThemeRevealHost(vm.themes) { HiveContent(vm, openPlayerInitially) } }

/** Hive's colours for [content]: either the full live Cover art theme or the picked theme with optional cover accent. */
@Composable
fun HiveThemed(vm: MainViewModel, content: @Composable () -> Unit) {
    val theme by vm.colors.collectAsStateWithLifecycle()
    val themeName by vm.themeName.collectAsStateWithLifecycle()
    val aura by vm.aura.collectAsStateWithLifecycle()
    val fromCover by vm.themes.accentFromCover.collectAsStateWithLifecycle()
    val isCoverTheme = themeName == com.local.hive.mobile.ui.theme.ThemeStore.COVER_ART
    val coverTarget = aura?.theme ?: com.local.hive.mobile.ui.theme.HiveColors.Default
    // Cover art: each skip fades the whole player from the last cover's colours to the new one's.
    val coverShown = rememberCoverFade(coverTarget, isCoverTheme)
    val baseTheme = if (isCoverTheme) coverShown else theme
    // In one step, not a fade: every screen reads the accent, so fading it redrew
    // the whole app every frame for most of a second after each skip.
    val accent = when {
        isCoverTheme -> baseTheme.accent
        fromCover -> accentFor(aura, baseTheme.accent)
        else -> baseTheme.accent
    }
    // The theme's own accent stays exactly as the theme has it (a Custom theme's neon stays neon); only a
    // cover's colour is adjusted to read on the theme's background.
    val colors = if (accent == baseTheme.accent) baseTheme else baseTheme.withAccent(accent)
    // Mirror the exact play-button accent to Hive on the watch, so its ring and play button match this one.
    LaunchedEffect(accent) { com.local.hive.mobile.playback.WearAccentBus.set(accent.toArgb()) }
    val scheme = darkColorScheme(
        primary = colors.accent, background = colors.bg, onBackground = colors.text,
        surface = colors.bg, onSurface = colors.text, surfaceVariant = colors.panelStrong,
        onSurfaceVariant = colors.textDim, outline = colors.border,
    )
    // Status and navigation bar icons dark on a light theme, light on a dark one.
    val view = androidx.compose.ui.platform.LocalView.current
    val lightTheme = colors.bg.luminance() > 0.4f
    androidx.compose.runtime.SideEffect {
        (view.context as? android.app.Activity)?.window?.let { w ->
            androidx.core.view.WindowCompat.getInsetsController(w, view).apply { isAppearanceLightStatusBars = lightTheme; isAppearanceLightNavigationBars = lightTheme }
        }
    }
    // Keying off baseTheme keeps every animateUiColorAsState in lockstep with c every frame,
    // while state-driven transitions (selecting a tab, toggling shuffle) still animate when baseTheme is stable.
    CompositionLocalProvider(LocalHiveColors provides colors, com.local.hive.mobile.ui.theme.LocalThemeKey provides baseTheme) {
        MaterialTheme(colorScheme = scheme) { content() }
    }
}

/** [target] faded in from whatever was showing over [COVER_FADE_MS]; jumps straight there when [fade] is off. */
@Composable
private fun rememberCoverFade(target: com.local.hive.mobile.ui.theme.HiveColors, fade: Boolean): com.local.hive.mobile.ui.theme.HiveColors {
    val from = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(target) }
    val to = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(target) }
    val t = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(1f) }
    androidx.compose.runtime.LaunchedEffect(target, fade) {
        if (target == to.value) return@LaunchedEffect
        // Start from what's on screen now, so a skip mid-fade carries on smoothly.
        from.value = com.local.hive.mobile.ui.theme.HiveColors.lerp(from.value, to.value, t.value)
        to.value = target
        if (!fade) { t.snapTo(1f); return@LaunchedEffect }
        t.snapTo(0f)
        t.animateTo(1f, androidx.compose.animation.core.tween(COVER_FADE_MS, easing = androidx.compose.animation.core.FastOutSlowInEasing))
    }
    return if (t.value >= 1f) to.value else com.local.hive.mobile.ui.theme.HiveColors.lerp(from.value, to.value, t.value)
}

private const val COVER_FADE_MS = 400

// Pages push in from the right edge with One UI's 450 ms open curve while the
// page beneath drifts a quarter-width left and fades out quickly, so two glass
// pages never sit on top of each other for long. Back reverses it on the 400 ms
// close curve; during a predictive back gesture the same motion follows the
// finger one-to-one.
private const val UNDER_DRIFT = 4
private val openEnter = slideInHorizontally(Motion.open()) { it }
private val openExit = slideOutHorizontally(Motion.open()) { -it / UNDER_DRIFT } + fadeOut(tween(180))
private val closeEnter = slideInHorizontally(Motion.back()) { -it / UNDER_DRIFT } + fadeIn(tween(160))
private val closeExit = slideOutHorizontally(Motion.back()) { it }
private val followEnter = slideInHorizontally(tween(Motion.BACK_MS, easing = LinearEasing)) { -it / UNDER_DRIFT } + fadeIn(tween(Motion.BACK_MS, easing = LinearEasing))
private val followExit = slideOutHorizontally(tween(Motion.BACK_MS, easing = LinearEasing)) { it }

private const val ALBUM = "album/{id}"
// An album opened from its cover: the page fades up behind the cover as it grows into place, and fades away as it shrinks back.
// The page underneath clears first (One UI's 150 ms under-fade), so the cover flies over a clean backdrop,
// and the new page's words arrive as the cover lands.
private val coverEnter = fadeIn(tween(240, delayMillis = 170, easing = Motion.SineInOut60))
private val coverExitUnder = fadeOut(tween(Motion.UNDER_FADE_MS, easing = LinearEasing))
private val coverPopEnter = fadeIn(tween(200, delayMillis = 40, easing = Motion.SineInOut60))
private val coverPopExit = fadeOut(tween(Motion.UNDER_FADE_MS, easing = LinearEasing))

/** A page that knows its own transition, so its covers can be shared with the page before it. */
internal fun androidx.navigation.NavGraphBuilder.page(
    route: String,
    arguments: List<androidx.navigation.NamedNavArgument> = emptyList(),
    content: @Composable (androidx.navigation.NavBackStackEntry) -> Unit,
) = composable(route, arguments) { entry -> CompositionLocalProvider(LocalPageScope provides this) { content(entry) } }

@Composable
private fun HiveContent(vm: MainViewModel, openPlayerInitially: Boolean) {
    val c = Hive.colors
    val nav = rememberNavController()
    val now by vm.nowPlaying.collectAsStateWithLifecycle()
    val aura by vm.aura.collectAsStateWithLifecycle()
    var playerOpen by rememberSaveable { mutableStateOf(openPlayerInitially) }
    var queueOpen by rememberSaveable { mutableStateOf(false) }
    var lyricsOpen by rememberSaveable { mutableStateOf(false) }
    // Unlocking the phone from the lock player opens Hive at its home screen: close any overlay and
    // step back to home, so the lock player's view isn't what greets the user.
    val goHomeTick by vm.goHomeTick.collectAsStateWithLifecycle()
    LaunchedEffect(goHomeTick) {
        if (goHomeTick > 0) {
            playerOpen = false; queueOpen = false; lyricsOpen = false
            nav.popBackStack("home", false)
        }
    }
    val hasMedia = now.mediaId != null
    val selection = remember { Selection() }
    // Room at the foot of every list for the playbar, and while picking for the selection pill above it.
    val playbarPadding = if (hasMedia) 82.dp else 0.dp
    val bottomPadding = playbarPadding + if (selection.active) 64.dp else 0.dp
    val route by nav.currentBackStackEntryAsState()

    fun enc(s: String) = Uri.encode(s)
    // An Apple Music link opens the artist page for an artist, the collection page otherwise.
    fun appleRoute(url: String) = if ("/artist/" in url) "apple/a?url=${enc(url)}" else "apple/c?url=${enc(url)}"
    fun go(path: String) { nav.navigate(path) { launchSingleTop = true } }
    // A Spotify/Apple Music link tapped elsewhere (or shared to Hive) opens its album/playlist here.
    val openLink by vm.openLink.collectAsStateWithLifecycle()
    LaunchedEffect(openLink) {
        val url = openLink ?: return@LaunchedEffect
        playerOpen = false; queueOpen = false; lyricsOpen = false
        nav.navigate(if ("open.spotify.com" in url || url.startsWith("spotify:")) "spotify/c?url=${enc(url.removePrefix("spotify:"))}" else appleRoute(url)) { launchSingleTop = true }
        vm.openLink.value = null
    }
    // Every ⋮/⋯ menu ends with Settings (HiveMenu's `settings`); from the player too, so it closes first.
    val openSettings = remember(nav) { { playerOpen = false; queueOpen = false; lyricsOpen = false; go("settings") } }
    var toast by remember { mutableStateOf<String?>(null) }
    var shareSong by remember { mutableStateOf<com.local.hive.mobile.data.Track?>(null) }
    var shareStream by remember { mutableStateOf<com.local.hive.mobile.data.StreamTrack?>(null) }
    RestoreOfferDialog(vm)
    PlaylistMixUpOnce(vm)
    WelcomeDialog(vm)
    CrashPrompt()
    var addTarget by remember { mutableStateOf<List<Track>?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var deleting by remember { mutableStateOf<List<Track>?>(null) }
    // Android asks the user before any file goes; Hive rescans once it has.
    val deleteLauncher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val gone = deleting
        deleting = null
        if (result.resultCode == android.app.Activity.RESULT_OK && gone != null) { toast = "Deleted ${countOf(gone.size, "song")}"; vm.rescan() }
    }
    fun deleteRequest(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) { toast = "Deleting needs Android 11 or later"; return }
        DeleteRequest.make(context, tracks.map { it.uri }).fold(
            onSuccess = { ready ->
                if (ready == null) { toast = "Those songs are already gone"; vm.rescan() }
                else { deleting = tracks.take(ready.count); deleteLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(ready.sender).build()) }
            },
            onFailure = { toast = "Couldn't delete: ${it.message ?: "Android refused"}" },
        )
    }
    // Picking ends when the page changes.
    LaunchedEffect(route?.id) { selection.clear() }
    var infoTarget by remember { mutableStateOf<Track?>(null) }
    var editSheet by remember { mutableStateOf<EditSheet?>(null) }
    val editor = remember { Editor(editTags = { editSheet = EditSheet.Tags(it) }, changeCover = { editSheet = EditSheet.Cover(it) }, autoTag = { editSheet = EditSheet.AutoTag(it) }, setStartStop = { editSheet = EditSheet.Trim(it) }) }
    var autoDj by remember { mutableStateOf<AutoDjRequest?>(null) }
    var collection by remember { mutableStateOf<AutoDjRequest?>(null) }
    val actions = TrackActions(
        onPlayNext = { vm.playNext(listOf(it)) },
        onAddToQueue = { vm.addToQueue(listOf(it)) },
        onToggleLove = { vm.toggleLoved(it.id) },
        onGoToAlbum = { nav.navigate("album/${it.albumId}") },
        onGoToArtist = { nav.navigate("artist/${enc(it.artist)}") },
        onAddToPlaylist = { addTarget = it },
        onInfo = { infoTarget = it },
        onDelete = { tracks -> deleteRequest(tracks) },
        onAutoDj = { tracks -> if (tracks.isNotEmpty()) autoDj = AutoDjRequest(autoDjLabel(tracks)) { tracks } },
    )
    val homeNav = HomeNavigation(
        openAlbum = { nav.navigate("album/$it") },
        openArtist = { nav.navigate("artist/${enc(it)}") },
        openGenre = { nav.navigate("genre/${enc(it)}") },
        openFolder = { nav.navigate("folder/${enc(it)}") },
        openPlaylist = { nav.navigate("playlist/${it.name}") },
        openUserPlaylist = { nav.navigate("userplaylist/$it") },
        openPcPlaylist = { nav.navigate("pcplaylist?id=${enc(it)}") },
        openSearch = { nav.navigate("search") },
        openSettings = { go("settings") },
        open = { go(it) },
        autoDj = { autoDj = it },
        collection = { collection = it },
    )

    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val streamNav = remember(nav) {
        fun open(find: suspend () -> String?, missing: String) {
            scope.launch {
                val route = find()
                if (route == null) { toast = missing; return@launch }
                playerOpen = false; queueOpen = false; lyricsOpen = false
                nav.navigate(route)
            }
        }
        StreamNav(
            album = { s -> open({ vm.streamAlbumRoute(s) }, "Couldn't find ${s.album.ifBlank { "this song's album" }}") },
            artist = { s -> open({ vm.streamArtistRoute(s) }, "No songs by ${s.artist} on this phone") },
        )
    }

    // Share is provided at the very top so it reaches every surface, not just the NavHost: the player and its
    // queue (in HiveGlassLayers' overlay lambda) and the Track Info / collection sheets (below) all sit outside
    // the NavHost, and previously saw the default no-op — their Share menu item opened nothing.
    CompositionLocalProvider(LocalOpenSettings provides openSettings, LocalStreamNav provides streamNav, LocalShareSong provides { shareSong = it }, LocalShareStream provides { shareStream = it }) { Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(c.bg)) {
            val themeName by vm.themeName.collectAsStateWithLifecycle()
            val useThemeAmbient = themeName == com.local.hive.mobile.ui.theme.ThemeStore.COVER_ART || c.bg.luminance() > 0.4f
            HiveAmbient(
                if (useThemeAmbient) c.ambientA else (aura?.primary?.copy(alpha = 0.32f) ?: c.ambientA),
                if (useThemeAmbient) c.ambientB else (aura?.secondary?.copy(alpha = 0.26f) ?: c.ambientB),
                Modifier.fillMaxSize(),
            )
            HiveGlassLayers(
                Modifier.fillMaxSize(),
                content = {
                    CompositionLocalProvider(LocalSelection provides selection, LocalToast provides { toast = it }, LocalEditor provides editor) {
                    // No SharedTransitionLayout around the NavHost: it turns on lookahead for
                    // every page, so each list row was measured and placed twice per frame
                    // (a quarter of the UI thread while scrolling). Covers use the cover
                    // enter/exit transitions below; sharedCover() is a no-op without a scope.
                    NavHost(
                        nav, startDestination = "home", modifier = Modifier.fillMaxSize().navigationBarsPadding(),
                        enterTransition = { if (targetState.destination.route == ALBUM) coverEnter else openEnter },
                        exitTransition = { if (targetState.destination.route == ALBUM) coverExitUnder else openExit },
                        popEnterTransition = { if (initialState.destination.route == ALBUM) coverPopEnter else closeEnter },
                        popExitTransition = { if (initialState.destination.route == ALBUM) coverPopExit else closeExit },
                        predictivePopEnterTransition = { followEnter }, predictivePopExitTransition = { followExit },
                    ) {
                        page("home") { HomeScreen(vm, homeNav, actions, bottomPadding) }
                        page("search") {
                            SearchScreen(vm, actions, bottomPadding, { nav.popBackStack() }, homeNav.openAlbum, homeNav.openArtist) { url ->
                                nav.navigate(if ("open.spotify.com" in url || url.startsWith("spotify:")) "spotify/c?url=${enc(url.removePrefix("spotify:"))}" else appleRoute(url))
                            }
                        }
                        page(
                            "settings?page={page}",
                            listOf(navArgument("page") { type = NavType.StringType; nullable = true; defaultValue = null }),
                        ) { entry ->
                            SettingsScreen(
                                vm, bottomPadding,
                                onOpenEqualiser = { nav.navigate("equaliser") },
                                initialPage = entry.arguments?.getString("page"),
                                onOpenPlugin = { id ->
                                    if (id == com.local.hive.mobile.data.PluginGallery.MONSTERCAT_ID) nav.navigate("visualizer") { launchSingleTop = true }
                                    else nav.navigate("plugin/${enc(id)}") { launchSingleTop = true }
                                },
                                onToast = { toast = it },
                            ) { nav.popBackStack() }
                        }
                        page("equaliser") { EqualiserScreen(vm, bottomPadding) { nav.popBackStack() } }
                        page("visualizer") { VisualizerScreen(vm) { nav.popBackStack() } }
                        page("plugin/{id}") { entry ->
                            PluginHostScreen(vm, entry.arguments?.getString("id").orEmpty(), onToast = { toast = it }) { nav.popBackStack() }
                        }
                        page(ALBUM, listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                            val id = entry.arguments?.getLong("id") ?: 0L
                            val albums by vm.albums.collectAsStateWithLifecycle()
                            val album = albums.firstOrNull { it.albumId == id }
                            val albumTracks = remember(id) { vm.albumTracks(id) }
                            // Retagged (a new album name or album artist), the songs become another album
                            // to Android: the page follows them there instead of showing an empty album.
                            val shown by albumTracks.collectAsStateWithLifecycle(null)
                            var lastIds by remember(id) { mutableStateOf<List<Long>>(emptyList()) }
                            LaunchedEffect(shown) {
                                val now = shown ?: return@LaunchedEffect
                                if (now.isNotEmpty()) { lastIds = now.map { it.id }; return@LaunchedEffect }
                                if (lastIds.isEmpty()) return@LaunchedEffect
                                val moved = lastIds.firstNotNullOfOrNull { vm.track(it) }?.albumId
                                if (moved != null && moved != id) nav.navigate("album/$moved") { popUpTo(ALBUM) { inclusive = true } } else nav.popBackStack()
                            }
                            AlbumScreen(
                                vm, id, album?.album?.ifBlank { "Unknown album" } ?: "", album?.artist.orEmpty(), album?.year ?: 0,
                                albumTracks, actions, bottomPadding, onBack = { nav.popBackStack() }, onOpenArtist = homeNav.openArtist,
                            )
                        }
                        page("artist/{name}") { entry ->
                            val name = entry.arguments?.getString("name").orEmpty()
                            ArtistScreen(vm, name, vm.artistTracks(name), actions, bottomPadding, onBack = { nav.popBackStack() }, onOpenAlbum = homeNav.openAlbum)
                        }
                        page("genre/{name}") { entry ->
                            val name = entry.arguments?.getString("name").orEmpty()
                            val genrePictures by vm.genreCovers.collectAsStateWithLifecycle()
                            SongsScreen(vm, name, vm.genreTracks(name), actions, bottomPadding, pictures = genrePictures[name.lowercase()]) { nav.popBackStack() }
                        }
                        page("folder/{name}") { entry ->
                            val name = entry.arguments?.getString("name").orEmpty()
                            SongsScreen(vm, name.trimEnd('/').substringAfterLast('/').ifBlank { name }, vm.folderTracks(name), actions, bottomPadding) { nav.popBackStack() }
                        }
                        // Apple Music + Spotify pages — real in Hive Mobile, absent in Hive Clean (see the streamingRoutes seam).
                        streamingRoutes(vm, nav, bottomPadding, onOpenSettings = homeNav.openSettings, appleRoute = { appleRoute(it) }, onOpenPlaylist = homeNav.openUserPlaylist, onToast = { toast = it })
                        page("pcplaylist?id={id}") { entry ->
                            PcPlaylistScreen(vm, entry.arguments?.getString("id").orEmpty(), actions, bottomPadding, onBack = { nav.popBackStack() }, onOpenPlaylist = homeNav.openUserPlaylist, onToast = { toast = it })
                        }
                        page("remote") { RemoteScreen(vm, bottomPadding, onBack = { nav.popBackStack() }, onToast = { toast = it }) }
                        page("pc") { PcLibraryScreen(vm, bottomPadding, onBack = { nav.popBackStack() }) { key -> nav.navigate("pc/album?key=${enc(key)}") } }
                        page("pc/album?key={key}") { entry -> PcAlbumScreen(vm, entry.arguments?.getString("key").orEmpty(), bottomPadding) { nav.popBackStack() } }
                        page("wrap") { YearlyWrapScreen(vm, 0.dp, onOpenAlbum = homeNav.openAlbum, onOpenArtist = homeNav.openArtist) { nav.popBackStack() } }
                        page("podcasts") { PodcastsScreen(vm, bottomPadding, onBack = { nav.popBackStack() }) { url -> nav.navigate("podcast?feed=${enc(url)}") } }
                        page("podcast?feed={feed}") { entry -> PodcastShowScreen(vm, entry.arguments?.getString("feed").orEmpty(), bottomPadding) { nav.popBackStack() } }
                        page("radio") { RadioScreen(vm, bottomPadding, onBack = { nav.popBackStack() }, onToast = { toast = it }) }
                        page("userplaylist/{id}", listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                            PlaylistScreen(vm, entry.arguments?.getLong("id") ?: 0L, actions, bottomPadding) { nav.popBackStack() }
                        }
                        page("smart/{id}", listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                            SmartPlaylistScreen(vm, entry.arguments?.getLong("id") ?: 0L, actions, bottomPadding) { nav.popBackStack() }
                        }
                        page("playlist/{kind}") { entry ->
                            val kind = runCatching { AutoPlaylist.valueOf(entry.arguments?.getString("kind").orEmpty()) }.getOrDefault(AutoPlaylist.Favorites)
                            if (kind == AutoPlaylist.RecentlyPlayed) { HistoryScreen(vm, actions, bottomPadding) { nav.popBackStack() }; return@page }
                            val flow = when (kind) {
                                AutoPlaylist.Favorites -> vm.favorites
                                AutoPlaylist.RecentlyAdded -> vm.recentlyAdded
                                AutoPlaylist.MostPlayed -> vm.topMostPlayed
                                AutoPlaylist.RecentlyPlayed -> vm.recentlyAdded // shown by HistoryScreen above
                                AutoPlaylist.TopRated -> vm.topRated
                                AutoPlaylist.Perfect -> vm.perfectAlbumTracks
                            }
                            // Favorites lists liked Apple Music/Spotify songs among the files, newest-favorited together.
                            val favStreams by vm.streamFavorites.collectAsStateWithLifecycle()
                            val favAt by vm.favoritedAt.collectAsStateWithLifecycle()
                            // Most Played leads with its top artist and top album (each picked on its own).
                            val mpArtist by vm.mostPlayedArtist.collectAsStateWithLifecycle()
                            val mpAlbum by vm.mostPlayedAlbum.collectAsStateWithLifecycle()
                            SongsScreen(vm, kind.title, flow, actions, bottomPadding,
                                streams = if (kind == AutoPlaylist.Favorites) favStreams else emptyList(),
                                favoritedAt = if (kind == AutoPlaylist.Favorites) favAt else emptyMap(),
                                barActions = {
                                // Favorites is the Favorites page's own first square, so it isn't liked; it can have a picture.
                                FavoriteBarActions(vm, if (kind == AutoPlaylist.Favorites) null else favoritePlaylist("auto:${kind.name}", kind.title, "playlist/${kind.name}"),
                                    if (kind == AutoPlaylist.Favorites) com.local.hive.mobile.data.PlaylistImages.FAVORITES else "auto:${kind.name}")
                            }, imageKey = if (kind == AutoPlaylist.Favorites) com.local.hive.mobile.data.PlaylistImages.FAVORITES else "auto:${kind.name}",
                                ownOrder = when (kind) { AutoPlaylist.Favorites -> "Date favorited"; AutoPlaylist.RecentlyAdded -> "Date added"; AutoPlaylist.MostPlayed -> "Most played"; AutoPlaylist.TopRated -> "Top rated"; else -> "Default order" },
                                belowHero = if (kind == AutoPlaylist.MostPlayed) ({ MostPlayedTiles(mpArtist, mpAlbum, homeNav.openArtist, homeNav.openAlbum) }) else null,
                                hideHero = kind == AutoPlaylist.MostPlayed) { nav.popBackStack() }
                        }
                    }
                    }
                },
                overlay = {
                    // The Yearly Wrap, full-screen Visualizer, and full-screen plugins have their own chrome: step the mini playbar aside.
                    if (hasMedia && route?.destination?.route != "wrap" && route?.destination?.route != "visualizer" && route?.destination?.route != "plugin/{id}") {
                        PlayerSheet(
                            vm,
                            open = playerOpen,
                            onOpenChange = { playerOpen = it; if (!it) queueOpen = false },
                            queueOpen = queueOpen,
                            onQueueChange = { queueOpen = it; if (it) playerOpen = true },
                            onOpenAlbum = { playerOpen = false; nav.navigate("album/${it.albumId}") },
                            onOpenArtist = { playerOpen = false; nav.navigate("artist/${enc(it.artist)}") },
                            onInfo = { infoTarget = it },
                            onAddToPlaylist = { addTarget = listOf(it) },
                            onOpenLyrics = { lyricsOpen = true },
                            onOpenEqualiser = { playerOpen = false; nav.navigate("equaliser") { launchSingleTop = true } },
                            onOpenVisualizer = { playerOpen = false; nav.navigate("visualizer") { launchSingleTop = true } },
                            onOpenSettings = { playerOpen = false; nav.navigate("settings") { launchSingleTop = true } },
                            onToast = { toast = it },
                        )
                    }
                    SelectAllButton(selection, Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 12.dp, bottom = playbarPadding + 8.dp))
                    CompositionLocalProvider(LocalEditor provides editor) { SelectionBar(vm, selection, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(bottom = playbarPadding + 8.dp), onAddToPlaylist = { addTarget = it }, onDelete = { deleteRequest(it) }, onToast = { toast = it },
                        onAutoDj = { tracks -> if (tracks.isNotEmpty()) autoDj = AutoDjRequest(autoDjLabel(tracks)) { tracks } }) }
                    DownloadBubble(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 16.dp, bottom = bottomPadding + 16.dp), hidden = playerOpen || lyricsOpen || selection.active)
                    HiveToast(toast, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = bottomPadding + 16.dp)) { toast = null }
                    ShareSongOverlay(shareSong) { shareSong = null }
                    ShareStreamOverlay(shareStream) { shareStream = null }
                    AnimatedVisibility(lyricsOpen, enter = slideInVertically(Motion.open()) { it } + fadeIn(Motion.underFade()), exit = slideOutVertically(Motion.close()) { it } + fadeOut(Motion.close())) {
                        LyricsScreen(vm) { lyricsOpen = false }
                    }
                },
            )
        }
        CompositionLocalProvider(LocalEditor provides editor, LocalToast provides { toast = it }) {
            infoTarget?.let { t -> TrackInfoSheet(vm, t, onDismiss = { infoTarget = null }) { playerOpen = false; nav.navigate("album/${it.albumId}") } }
        }
        EditSheets(vm, editSheet, onDismiss = { editSheet = null }, onToast = { toast = it })
        val showDeletions by vm.openDeletions.collectAsStateWithLifecycle()
        if (showDeletions) DeletionsSheet(vm, onDismiss = { vm.openDeletions.value = false }, onToast = { toast = it })
        collection?.let { r -> CollectionSheet(vm, r, onDismiss = { collection = null }, onToast = { toast = it }, onAddToPlaylist = { addTarget = it }, onAutoDj = { autoDj = it }) }
        autoDj?.let { r -> AutoDjSheet(vm, r, onDismiss = { autoDj = null }, onToast = { toast = it }) { id -> nav.navigate("userplaylist/$id") } }
        addTarget?.let { tracks -> AddToPlaylistSheet(vm, tracks, onDismiss = { addTarget = null }) { name -> toast = "Added to $name" } }
        BackHandler(enabled = selection.active) { selection.clear() }
        BackHandler(enabled = playerOpen || queueOpen || lyricsOpen) {
            when {
                lyricsOpen -> lyricsOpen = false
                queueOpen -> queueOpen = false
                else -> playerOpen = false
            }
        }
    } }
}

/** A brief Hive note above the playbar, e.g. "Added to Road trip". */
@Composable
private fun HiveToast(message: String?, modifier: Modifier, onDone: () -> Unit) {
    val c = Hive.colors
    var shown by remember { mutableStateOf("") }
    if (message != null) shown = message
    LaunchedEffect(message) { if (message != null) { kotlinx.coroutines.delay(2_200); onDone() } }
    AnimatedVisibility(message != null, modifier, enter = fadeIn(tween(160)) + slideInVertically(Motion.open()) { it / 2 }, exit = fadeOut(tween(200))) {
        Text(
            shown, style = HiveText.pill, color = c.text,
            modifier = Modifier.shadow(18.dp, HiveShape.pill, ambientColor = c.accentGlow).clip(HiveShape.pill).background(c.control)
                .border(1.dp, hiveGlassBorder(), HiveShape.pill).padding(horizontal = 18.dp, vertical = 11.dp),
        )
    }
}
