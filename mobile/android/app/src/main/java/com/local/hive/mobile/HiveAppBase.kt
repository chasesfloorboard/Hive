package com.local.hive.mobile

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.local.hive.mobile.data.LibraryDatabase
import com.local.hive.mobile.data.LibraryScanner
import com.local.hive.mobile.data.Play
import com.local.hive.mobile.link.HiveLinkClient
import com.local.hive.mobile.data.LinkStore
import com.local.hive.mobile.link.SyncEngine
import com.local.hive.mobile.data.PlayRecorder
import com.local.hive.mobile.discovery.LyricsStore
import com.local.hive.mobile.data.PodcastStorePort
import com.local.hive.mobile.data.ScrobblerPort
import com.local.hive.mobile.data.StreamingGateway
import com.local.hive.mobile.data.YouTubeMusicPort
import com.local.hive.mobile.playback.PlayerConnection
import com.local.hive.mobile.ui.theme.ThemeStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import okio.Path.Companion.toOkioPath

/**
 * The edition-agnostic core of the Hive application: the library database, Hive Link sync, playback, theme,
 * and the whole shared compliant discovery tier (radio, podcasts, artist images). The two editions subclass
 * it as `HiveApp`: Hive Mobile (F-Droid) adds the Apple Music / Spotify / Soulseek / YouTube Music services;
 * Hive Clean (Play) supplies no-op ports, so :streaming and :soulseek are absent from its
 * build entirely. Common code casts `applicationContext as HiveApp`, which resolves to whichever edition is
 * built — every member it touches lives here on the base.
 */
abstract class HiveAppBase : Application(), coil3.SingletonImageLoader.Factory, com.local.hive.mobile.data.AccentSource, com.local.hive.mobile.data.RescanTrigger, com.local.hive.mobile.playback.PlaybackHost, com.local.hive.mobile.playback.PlaybackUiBridge, com.local.hive.mobile.widget.WidgetHost, com.local.hive.mobile.link.InstallReporter, com.local.hive.mobile.link.SongSyncHost {
    // ---- the pieces each edition supplies (real services in Mobile; no-ops in Clean) ----
    /** YouTube Music full-song streaming (Mobile); a disabled no-op in Clean. */
    abstract override val youTubeMusic: YouTubeMusicPort
    /** Last.fm / ListenBrainz scrobbling, in both editions (its own :scrobble module). */
    override val scrobbler: com.local.hive.mobile.scrobble.Scrobbler by lazy { com.local.hive.mobile.scrobble.Scrobbler(this) }
    /** The Spotify-specific operations common code needs (Mobile); [com.local.hive.mobile.data.NoStreamingGateway] in Clean. */
    abstract val streamingGateway: StreamingGateway
    /** Share's Apple Music and Spotify links for a song or album in the library. Both editions. */
    val musicLinks by lazy { com.local.hive.mobile.discovery.MusicLinkFinder() }
    /** Genius lyrics: the fallback tried only when LRCLIB has nothing synced. Both editions. */
    val genius by lazy { com.local.hive.mobile.discovery.GeniusLyrics() }
    /** Lyrics: LRCLIB, with Genius as the fallback. Both editions. */
    val lyricsStore: LyricsStore by lazy { LyricsStore(this, fallback = { a, t -> genius.find(a, t) }) }
    /** Whether this edition updates itself from the PC (Mobile); false in Clean (Google Play forbids self-install). */
    abstract val selfUpdates: Boolean

    /** The live theme accent as an ARGB int (see AccentSource): the widget and notifications tint by it. */
    override val accentArgb: kotlinx.coroutines.flow.StateFlow<Int> by lazy {
        themes.colors.map { it.accent.toArgb() }
            .stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, themes.colors.value.accent.toArgb())
    }
    // PlaybackHost: the paired-PC pieces behind their :core contracts, and the DAO.
    override val dao get() = database.dao()
    override val remoteMedia get() = pcLibrary
    override val playerControls get() = player
    override fun installEnded(cancelled: Boolean, message: String?) = appUpdater.installEnded(cancelled, message)

    // PlaybackUiBridge: the app-level UI the playback service reaches, kept behind a contract.
    override fun sessionActivityIntent(context: android.content.Context): android.app.PendingIntent =
        android.app.PendingIntent.getActivity(
            context, 0,
            android.content.Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_PLAYER, true),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
    override fun wasRecentlyForeground() = MainActivity.wasRecentlyForeground()
    override fun showLockPlayerIfWanted(context: android.content.Context, hiveForeground: Boolean, bypassShowCooldown: Boolean) = LockPlayerActivity.showIfWanted(context, hiveForeground, freshWake = true, bypassCooldown = bypassShowCooldown)
    override fun holdLockPlayerLaunchOverlay(wanted: Boolean) =
        LockPlayerLaunchOverlay.sync(this, wanted && LockPlayerActivity.enabled(this) && LockPlayerActivity.permitted(this))
    override fun lockScreenChanged(realDisplayOff: Boolean) = LockPlayerActivity.screenChanged(realDisplayOff)
    override fun dismissLockPlayerForAlarm() = LockPlayerActivity.dismissForAlarm()
    /** Coil, with album art read at full quality (see [com.local.hive.mobile.data.AlbumArtFetcher]) and network fetching. */
    override fun newImageLoader(context: coil3.PlatformContext): coil3.ImageLoader = coil3.ImageLoader.Builder(context)
        .components {
            add(com.local.hive.mobile.data.AlbumArtFetcher.Factory(this@HiveAppBase))
            add(coil3.network.okhttp.OkHttpNetworkFetcherFactory(callFactory = { com.local.hive.mobile.data.defaultHttp() }))
        }
        // Room for many full-size covers, so ones already seen come back sharp instead of reloading.
        // 0.40: 0.45 once thrashed the GC / OOM-killed Hive on a ~256 MB heap, so it was cut to 0.30; now
        // that the app runs with android:largeHeap (Coil sizes this off the large memory class), 0.40 keeps
        // far more covers decoded in RAM — the fastest possible scroll-back — while still leaving headroom.
        .memoryCache { coil3.memory.MemoryCache.Builder().maxSizePercent(context, 0.40).build() }
        // Persist decoded covers across memory pressure and restarts, so a long scroll through a big
        // library keeps showing art instead of dropping to placeholders once the memory cache evicts.
        // 384 MB: a multi-thousand-album library's grid covers all fit, so a memory miss is a fast on-disk
        // re-read rather than a MediaStore re-extract, even after scrolling the whole library.
        .diskCache {
            coil3.disk.DiskCache.Builder()
                .directory(java.io.File(cacheDir, "coil-covers").toOkioPath())
                .maxSizeBytes(384L * 1024 * 1024)
                .build()
        }
        .build()

    /** Hive's background work. An error in one task is written to the crash log; Hive carries on. */
    val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Default + com.local.hive.mobile.data.CrashLog.handler(this)) }
    val database by lazy { LibraryDatabase.open(this) }
    val likedAlbums by lazy { com.local.hive.mobile.data.LikedAlbums(this, database.dao()) }
    val playlistImages by lazy { com.local.hive.mobile.data.PlaylistImages(this) }
    val albumCovers by lazy { com.local.hive.mobile.data.AlbumCovers(this) }
    override val equaliser by lazy { com.local.hive.mobile.playback.EqualiserStore(this) }
    val plugins by lazy { com.local.hive.mobile.data.PluginStore(this) }
    // The compliant discovery tier — keyless, shared by both editions (see :core/discovery).
    val radio by lazy { com.local.hive.mobile.discovery.RadioDirectory() }
    val radioStore by lazy { com.local.hive.mobile.discovery.RadioStore(this) }
    val podcasts by lazy { com.local.hive.mobile.discovery.PodcastDirectory() }
    // The compliant podcast store (shared); concrete type so common code can read its subscriptions.
    override val podcastStore by lazy { com.local.hive.mobile.discovery.PodcastStore(this) }
    val artistImages by lazy { com.local.hive.mobile.discovery.ArtistImages(this) }
    override val linkStore by lazy { LinkStore(this) }
    /** Hive Mobile updates from Hive on the PC (see AppUpdater). Clean never runs it (see [selfUpdates]). */
    val appUpdater: com.local.hive.mobile.link.AppUpdater by lazy { com.local.hive.mobile.link.AppUpdater(this, HiveLinkClient(), scope, connection = { sync.pcConnection() }, beta = { linkStore.betaUpdates }) }
    override val sync: SyncEngine by lazy {
        SyncEngine(
            database.dao(), linkStore, HiveLinkClient(), scope,
            afterSync = {
                scope.launch { keepSafeOnPc() }
                scope.launch { runCatching { pcLibrary.refreshPlaylists() }; syncPlaylists() }
                // Send queued phone tag/cover edits to the PC BEFORE starting file-mirror SongSync,
                // so FileMirror's bothChanged resolution never overwrites a phone edit with an older PC copy.
                scope.launch {
                    sync.pcConnection()?.let {
                        pcEdits.send(it)
                        if (selfUpdates) appUpdater.check(it)
                    }
                    if (linkStore.songSync) com.local.hive.mobile.link.SongSync.schedule(this@HiveAppBase, now = true)
                }
            },
            onThemes = { themes.setPcThemes(it.themes, it.current) },
            streamLoves = streamLoves,
            saveListening = { com.local.hive.mobile.data.ListeningFile.save(this, it) },
        )
    }
    override val streamLoves by lazy { com.local.hive.mobile.link.StreamLoves(this) }
    /** Tag and cover edits on their way to Hive on the PC. */
    val pcEdits by lazy { com.local.hive.mobile.link.PcEdits(this, database.dao(), linkStore, pcTracks = { pcLibrary.tracks.value }) }
    /** Smart playlists made on the phone. */
    val smartPlaylists by lazy { com.local.hive.mobile.data.SmartPlaylists(this) }
    /** Hive Mobile as it is, kept on the phone and the PC where an uninstall can't reach it (see PhoneBackup). */
    val phoneBackup by lazy { com.local.hive.mobile.link.PhoneBackup(this, database.dao(), { database }, HiveLinkClient()) }
    /** Love kept in the song files themselves, as on the PC (see LoveFiles). */
    val loveFiles by lazy {
        com.local.hive.mobile.data.LoveFiles(this, database.dao(), scope, paired = { linkStore.pairing != null }, inUse = { com.local.hive.mobile.playback.OpenSongs.ids },
            mirrored = { com.local.hive.mobile.link.FileMirror(this).mirroredPhonePaths() })
    }
    private var backupJob: Job? = null
    /** Saves the backup a little later, once a burst of changes has settled. */
    fun backupSoon(delayMs: Long = 10_000) {
        synchronized(this) {
            backupJob?.cancel()
            backupJob = scope.launch { delay(delayMs); phoneBackup.save() }
        }
    }
    /**
     * After a scan, a sync, and whenever Hive comes on screen (All files access may just have been
     * given): a fresh install looks for a backup to offer, Loves go into the files, a copy is saved.
     */
    private suspend fun keepSafe() {
        phoneBackup.lookForOffer(conn = null, ownDevice = null)
        loveFiles.request()
        backupSoon(delayMs = 2_000)
    }
    /** After a sync: a backup kept on the PC is offered to a fresh install, and the phone's copy goes there. */
    private suspend fun keepSafeOnPc() {
        val conn = sync.pcConnection() ?: return
        phoneBackup.lookForOffer(conn, linkStore.pairing?.deviceId)
        phoneBackup.save(atMostEveryMs = 10 * 60_000)
        phoneBackup.sendToPc(conn)
    }
    override val songSync by lazy { com.local.hive.mobile.link.SongSync(this, database.dao(), linkStore, HiveLinkClient(), sync) }
    private val playerConnection = lazy { PlayerConnection(this, scope) }
    val player by playerConnection
    /** A sleep timer is set to stop at the end of this song (no crossfade into the next). */
    override val stopsAtSongEnd: Boolean get() = playerConnection.isInitialized() && player.sleep.value?.endOfSong == true
    /** The phone's playlists and Hive's, kept the same (see [com.local.hive.mobile.link.PlaylistSync]). */
    val playlistSync by lazy { com.local.hive.mobile.link.PlaylistSync(this, database.dao(), HiveLinkClient(), pcLibrary) }
    private suspend fun syncPlaylists() {
        runCatching { sync.pcConnection()?.let { playlistSync.run(it) { line -> android.util.Log.i("HiveSync", line) } } }
            .onFailure { android.util.Log.w("HiveSync", "playlists: ${it.message}") }
    }

    val pcLibrary by lazy { com.local.hive.mobile.link.PcLibrary(this, HiveLinkClient(), linkStore, sync) }
    val themes by lazy { ThemeStore(this) }
    override val playRecorder = object : PlayRecorder {
        override fun record(trackId: Long, listenedMs: Long) {
            scope.launch { database.dao().insertPlay(Play(trackId = trackId, playedAt = System.currentTimeMillis(), listenedMs = listenedMs)); backupSoon(30_000) }
        }
        override fun recordPc(pcId: String, listenedMs: Long) {
            scope.launch { database.dao().insertPlay(Play(trackId = 0, playedAt = System.currentTimeMillis(), listenedMs = listenedMs, pcId = pcId)); backupSoon(30_000) }
        }
        override fun history(item: androidx.media3.common.MediaItem) {
            // Android Auto lists songs as "<list>|<id>".
            val key = item.mediaId.substringAfterLast('|')
            // Radio and podcast episodes aren't songs.
            if (key.isBlank() || key.startsWith("radio:") || key.startsWith("pod:")) return
            scope.launch {
                val dao = database.dao()
                if (key.toLongOrNull() == null) {
                    val m = item.mediaMetadata
                    dao.insertStreamTrackIfAbsent(com.local.hive.mobile.data.StreamTrack(
                        key = key, source = key.substringBefore(':'), title = m.title?.toString().orEmpty(), artist = m.artist?.toString().orEmpty(),
                        album = m.albumTitle?.toString().orEmpty(), durationMs = m.durationMs ?: 0, artworkUrl = m.artworkUri?.toString().orEmpty(),
                        previewUrl = item.requestMetadata.extras?.getString(com.local.hive.mobile.playback.EXTRA_PREVIEW).orEmpty(), url = "",
                    ))
                }
                dao.upsertHistory(com.local.hive.mobile.data.HistoryEntry(key, System.currentTimeMillis()))
            }
        }
    }

    private val scanMutex = Mutex()
    private val _scanning = MutableStateFlow(false)
    val scanning = _scanning.asStateFlow()
    private var pendingRescan: Job? = null

    val canReadMusic: Boolean
        get() = ContextCompat.checkSelfPermission(
            this,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        com.local.hive.mobile.data.CrashLog.install(this)
        // A song copy cut off by Hive being stopped last time: its half file goes before anything else runs.
        runCatching { com.local.hive.mobile.link.FileMirror(this).clearUnfinishedCopy() }
        // A restore asked for puts Hive's files back before anything opens them.
        com.local.hive.mobile.link.PhoneBackup.applyPending(this)
        // Plays missed between songs before 2.19.4 go back in from Recently played, once.
        scope.launch { runCatching { if (com.local.hive.mobile.data.PlayRepair.runOnce(this@HiveAppBase, database.dao()) > 0) backupSoon(30_000) } }
        // Songs Hive wrote (synced from the PC or downloaded) whose MediaStore entry got stuck "pending" are
        // invisible to the library though their bytes are fully on disk. Heal any on each start; the files
        // then enter the library through the MediaStore-change rescan below.
        if (canReadMusic) scope.launch(Dispatchers.IO) {
            runCatching {
                val n = com.local.hive.mobile.data.MediaStorePending.recover(this@HiveAppBase)
                if (n > 0) Log.i(TAG, "Recovered $n stuck-pending audio file(s) into the library")
            }
        }
        // A playlist made, changed or deleted here reaches Hive a few seconds later, not at the next sync.
        // Per-song start/stop trims (Hive's START_TIME/END_TIME) drive ExoPlayer's clipping for every library
        // item built anywhere (see SongTrim/TrimRegistry); keep the registry in step with the table.
        scope.launch {
            database.dao().trims().collect { rows ->
                com.local.hive.mobile.playback.TrimRegistry.trims =
                    rows.associate { it.trackId to com.local.hive.mobile.data.SongTrim.Trim(it.startMs, it.endMs) }
            }
        }
        scope.launch {
            database.dao().playlists().map { l -> l.map { it.id to it.updatedAt } }.distinctUntilChanged().drop(1).debounce(3_000)
                .collect { if (linkStore.pairing != null) syncPlaylists() }
        }
        // Hive's notifications put no number on its icon. A channel's badge can't be changed once it
        // exists, so the ones made before that are replaced by new ones (their ids end in -2).
        getSystemService(android.app.NotificationManager::class.java).let { nm ->
            listOf("hive-downloads", "hive-song-deletions", "hive-song-sync", "updates", "default_channel_id").forEach { runCatching { nm.deleteNotificationChannel(it) } }
            nm.createNotificationChannel(android.app.NotificationChannel(com.local.hive.mobile.playback.PLAYBACK_CHANNEL, "Playback", android.app.NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        }
        // Read the library at every start and whenever MediaStore changes
        // (new downloads, files copied over USB, deletions), like Samsung Music.
        contentResolver.registerContentObserver(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = requestRescan(delayMs = 3_000)
            },
        )
        requestRescan(delayMs = 0)
        scope.launch(Dispatchers.IO) { runCatching { sync.applyStreamLoves() } }
        likedAlbums.start(scope)
        // Loves go into the song files, and everything into the backup, as they change.
        scope.launch {
            val dao = database.dao()
            kotlinx.coroutines.flow.merge(
                dao.loveStates().map { it.size.toLong() + it.sumOf { l -> l.changedAt } },
                dao.playlists().map { l -> l.sumOf { it.updatedAt + it.trackCount } },
                dao.ratings().map { it.sumOf { r -> r.changedAt } },
                dao.favoriteAlbums().map { it.size.toLong() }, dao.favoriteItems().map { it.size.toLong() },
            ).drop(5).collect { loveFiles.request(); backupSoon() }
        }
        // The scheduled theme (Settings › Appearance) switches by itself.
        themes.runSchedule(scope)
        // Live Hive Link updates while Hive is on screen; the periodic worker
        // covers the rest of the time.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                scope.launch { keepSafe() }
                scope.launch { sync.syncNow(); sync.autoConnect() }
                sync.startLive()
            }
            override fun onStop(owner: LifecycleOwner) { sync.stopLive(); backupSoon(0) }
        })
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "hive-link-sync",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build(),
        )
    }

    /**
     * Schedules a rescan, coalescing bursts of MediaStore changes into one.
     * Only the wait is restarted: a scan already under way always finishes,
     * otherwise a busy MediaStore (it notifies often while indexing a large
     * library) would keep cancelling it.
     */
    override fun requestRescan(delayMs: Long) {
        synchronized(this) {
            if (pendingRescan?.isActive == true && !scanStarted) pendingRescan?.cancel()
            else if (pendingRescan?.isActive == true) { rescanAgain = true; return }
            scanStarted = false
            pendingRescan = scope.launch {
                delay(delayMs)
                synchronized(this@HiveAppBase) { scanStarted = true }
                rescanLibrary()
                val again = synchronized(this@HiveAppBase) { rescanAgain.also { rescanAgain = false } }
                if (again) requestRescan(delayMs = 3_000)
            }
        }
    }
    private var scanStarted = false
    private var rescanAgain = false

    private val tagYears by lazy { com.local.hive.mobile.data.TagYears(this) }
    private var yearJob: Job? = null

    /** Re-reads MediaStore, then re-matches against Hive so new files sync too. */
    override suspend fun rescanLibrary() {
        if (!canReadMusic) { Log.i(TAG, "Library scan skipped: no permission to read music"); return }
        // Before the first scan fills anything in: whether this is a fresh install (see PhoneBackup).
        phoneBackup.noteInstall()
        var changed = 0
        scanMutex.withLock {
            _scanning.value = true
            try {
                val started = System.currentTimeMillis()
                // The music volume can be away for a moment (while the phone starts,
                // during an update, a remount): keep the library as it is and look again.
                val scanner = LibraryScanner(contentResolver)
                val tracks = try {
                    withContext(Dispatchers.IO) { tagYears.apply(scanner.scan(), scanner.modified) }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                    Log.w(TAG, "Library scan failed, trying again soon: ${e.message}")
                    scope.launch { delay(30_000); requestRescan(delayMs = 0) }
                    return
                }
                changed = database.dao().replaceLibrary(tracks)
                Log.i(TAG, "Library scan: ${tracks.size} tracks, $changed changed, in ${System.currentTimeMillis() - started} ms")
                runCatching { sync.applyStreamLoves() }
                // Years Android didn't read, from the songs' own tags, without holding the scan up.
                yearJob?.cancel()
                yearJob = scope.launch(Dispatchers.IO) {
                    val found = runCatching { tagYears.fill(contentResolver, tracks, scanner.modified) { database.dao().setYears(it) } }.getOrDefault(0)
                    if (found > 0) Log.i(TAG, "Years read from tags: $found")
                }
            } finally {
                _scanning.value = false
            }
        }
        // Re-matching downloads Hive's whole library and matches every song, so
        // it only runs when the phone's library actually changed (or never has).
        keepSafe()
        if (changed > 0 || !linkStore.fullSyncDone) sync.rematch()
    }
}

private const val TAG = "Hive"

class SyncWorker(context: android.content.Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as HiveAppBase).sync.syncNow()
        return Result.success()
    }
}
