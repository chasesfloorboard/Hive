package com.local.hive.mobile.playback

import com.local.hive.mobile.data.PlayRecorder
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.common.audio.AudioProcessor
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Background playback: ExoPlayer inside a MediaSession, which gives Hive the
 * media notification, lock-screen and Bluetooth controls, and audio focus.
 * ExoPlayer plays queued local files back to back without a gap.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    /** Publishes now-playing + up-next to Hive on the watch (see [WearPublisher]). */
    private val wearPublisher by lazy { WearPublisher(this) }
    private val scope = MainScope()
    private lateinit var memory: PlaybackMemory
    private val equaliser = EqualiserProcessor()
    private val genre = MutableStateFlow("")
    private var lastPodcast: String? = null
    private var widgetJob: kotlinx.coroutines.Job? = null

    /** Redraws the home-screen widget, at most a few times a second. */
    private fun refreshWidget(player: Player) {
        val m = player.mediaMetadata
        val item = player.currentMediaItem?.mediaMetadata
        val state = com.local.hive.mobile.widget.WidgetState(
            title = (m.title ?: item?.station)?.toString().orEmpty(),
            artist = (m.artist ?: item?.station)?.toString().orEmpty(),
            art = (item?.artworkUri ?: m.artworkUri)?.toString(),
            playing = player.isPlaying,
            accent = (applicationContext as PlaybackHost).accentArgb.value,
        )
        widgetJob?.cancel()
        widgetJob = scope.launch { delay(250); com.local.hive.mobile.widget.HiveWidget.update(this@PlaybackService, state) }
    }

    private fun savePodcast(player: Player, id: String) {
        val store = (applicationContext as PlaybackHost).podcastStore
        if (store.progress.value[id] == com.local.hive.mobile.data.PodcastStorePort.FINISHED) return
        val duration = player.duration.takeIf { it > 0 }
        // Within the last half minute counts as finished.
        store.setProgress(id, if (duration != null && player.currentPosition > duration - 30_000) com.local.hive.mobile.data.PodcastStorePort.FINISHED else player.currentPosition)
    }
    private var screenOff: android.content.BroadcastReceiver? = null
    private var displayListener: android.hardware.display.DisplayManager.DisplayListener? = null
    private var alarmPlaybackCallback: android.media.AudioManager.AudioPlaybackCallback? = null
    private var callThrough: CallThroughController? = null
    private var keyguardLockedListener: Any? = null
    private var lastKeyguardLocked: Boolean = false
    private var lastDefaultDisplayState: Int = android.view.Display.STATE_UNKNOWN
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var wakeLockCheckRunnable: Runnable? = null
    private val replayGainTags = MutableStateFlow<Map<String, String>>(emptyMap())
    private val queueTick = MutableStateFlow(0)
    /** When music last played or stopped playing; paused this long ago or less, the lock player still shows. */
    private var lastPlayingAt = 0L
    /** Set as a controller replaces the queue, so the new queue's shuffle starts from its first song. */
    private var newQueue = false
    /** Stops a burst of self-abandoning songs (errors, or near-instant ends) racing through the queue. */
    private val skipGuard = RapidSkipGuard()

    private fun shuffleFromCurrent(player: ExoPlayer) {
        val count = player.mediaItemCount
        if (count < 2) return
        val current = player.currentMediaItemIndex
        val order = intArrayOf(current) + (0 until count).filter { it != current }.shuffled().toIntArray()
        player.setShuffleOrder(androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(order, System.nanoTime()))
    }
    /** Songs put to play next, in the order picked, still to come. */
    private val upNext = ArrayList<String>()

    /**
     * [count] songs, the first of them [first], were just added at the end of the queue to play
     * next: they go after the playing song and any songs put to play next before them, and the
     * queue (or its shuffle) carries on after them as it was.
     */
    private fun placeNext(player: ExoPlayer, count: Int, first: String, tries: Int = 0) {
        val total = player.mediaItemCount
        val start = total - count
        if (count <= 0 || start < 0) return
        // The songs may still be on their way into the queue.
        if (player.getMediaItemAt(start).mediaId != first) {
            if (tries < 20) android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ placeNext(player, count, first, tries + 1) }, 50)
            return
        }
        val ids = (start until total).map { player.getMediaItemAt(it).mediaId }
        val current = player.currentMediaItemIndex
        val shuffled = player.shuffleModeEnabled
        val tl = player.currentTimeline
        val order = if (!shuffled) (0 until total).toList() else
            generateSequence(tl.getFirstWindowIndex(true).takeIf { it != C.INDEX_UNSET }) { tl.getNextWindowIndex(it, Player.REPEAT_MODE_OFF, true).takeIf { i -> i != C.INDEX_UNSET } }.toList()
        val added = (start until total).toList()
        val run = UpNext.run(order.filter { it !in added }, current, { player.getMediaItemAt(it).mediaId }, upNext)
        while (upNext.size > run) upNext.removeAt(upNext.lastIndex)
        if (!shuffled) {
            val at = (current + 1 + run).coerceAtMost(start)
            if (at < start) player.moveMediaItems(start, total, at)
        } else {
            player.setShuffleOrder(androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(UpNext.place(order, current, added, run).toIntArray(), System.nanoTime()))
        }
        upNext += ids
    }

    private fun wantsLockPlayer(player: Player) =
        player.mediaItemCount > 0 && (player.isPlaying || System.currentTimeMillis() - lastPlayingAt < LOCK_PLAYER_AFTER_PAUSE_MS)

    override fun onCreate() {
        super.onCreate()
        // The playing song's notification, on Hive's own channel (made in HiveApp, with no icon badge).
        setMediaNotificationProvider(androidx.media3.session.DefaultMediaNotificationProvider.Builder(this).setChannelId(PLAYBACK_CHANNEL).setChannelName(com.local.hive.mobile.core.R.string.app_name).build())
        val app = applicationContext as PlaybackHost
        // Streams from Hive on the PC carry the pairing token; nothing else does.
        val dataSources = ResolvingDataSource.Factory(DefaultDataSource.Factory(this, DefaultHttpDataSource.Factory().setUserAgent("HiveMobile"))) { spec ->
            // A song from YouTube Music is looked up as it opens (this runs on the loading thread).
            com.local.hive.mobile.data.wantedFrom(spec.uri)?.let { song ->
                val url = app.youTubeMusic.resolve(song)
                // YouTube slows down requests without a range, so one is always given.
                val end = if (spec.length != C.LENGTH_UNSET.toLong()) "${spec.position + spec.length - 1}" else ""
                return@Factory spec.withUri(android.net.Uri.parse(url)).withAdditionalHeaders(mapOf("Range" to "bytes=${spec.position}-$end"))
            }
            val pairing = app.linkStore.pairing
            val toPc = pairing != null && spec.uri.scheme == "http" && spec.uri.port == pairing.port && spec.uri.host in pairing.hosts
            // The read-only media key when Hive gave one (songs and covers only), so the real token never
            // travels unencrypted; an older Hive takes the token.
            val mediaKey = app.linkStore.coverKey?.takeIf { it.isNotBlank() }
            if (!toPc) spec
            else if (mediaKey != null) spec.withAdditionalHeaders(mapOf("X-Hive-Media" to mediaKey))
            else spec.withAdditionalHeaders(mapOf("Authorization" to "Bearer ${pairing!!.token}"))
        }
        // Hive's equaliser runs inside the audio sink, ahead of every output. A DeviceRateCap sits
        // in front of it so a hi-res (>48 kHz) song is resampled to the device rate here rather than
        // by the platform — a 96 kHz track on a 48 kHz-only route (Bluetooth/LE Audio/speaker) could
        // otherwise wedge the renderer part-way through (position freezing while "playing"). Each
        // sink gets its own cap instance; the equaliser then configures at the capped rate.
        fun renderers(processor: EqualiserProcessor) = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                // SpectrumProcessor reads before BalanceProcessor and MusicGainProcessor so neither the
                // cover-swipe pan nor the call-time music gain skews the visualiser. MusicGainProcessor is
                // last: the final output level, scaled to the Media slider only while a call is on.
                DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf<AudioProcessor>(DeviceRateCap(), processor, SpectrumProcessor(), BalanceProcessor(), MusicGainProcessor())).build()

            // Apple Lossless: most Android devices (the Pixel line included) have no audio/alac
            // MediaCodec, so platform decoding silently fails. Hive's own software ALAC renderer goes
            // first and claims only audio/alac; every other format falls through to MediaCodec after it.
            override fun buildAudioRenderers(
                context: Context, extensionRendererMode: Int, mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
                enableDecoderFallback: Boolean, audioSink: AudioSink, eventHandler: android.os.Handler,
                eventListener: androidx.media3.exoplayer.audio.AudioRendererEventListener, out: ArrayList<androidx.media3.exoplayer.Renderer>,
            ) {
                super.buildAudioRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, audioSink, eventHandler, eventListener, out)
                out.add(0, com.local.hive.mobile.playback.alac.AlacRenderer(eventHandler, eventListener, audioSink))
            }
        }
        val musicAttributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
        // Plays once a second is buffered (not ExoPlayer's 2.5): streamed songs start sooner, files are instant anyway.
        fun quickStart() = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 50_000, 1_000, 2_000).build()
        // One short line per audible stutter, so a gap in the car names its own cause in car-log.txt.
        fun describeTrack(p: ExoPlayer): String {
            val item = p.currentMediaItem
            val scheme = item?.localConfiguration?.uri?.scheme ?: "?"
            return "\"${item?.mediaMetadata?.title}\" [$scheme] @${p.currentPosition}ms car=${CarLog.carConnected}"
        }
        val player = ExoPlayer.Builder(this, renderers(equaliser))
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSources, HiveExtractorsFactory()))
            .setLoadControl(quickStart())
            .setAudioAttributes(musicAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player.addAnalyticsListener(AudioGlitchLog(this, "main") { describeTrack(player) })
        // The crossfade's second player takes every other song, under the main player's audio focus.
        crossfader = Crossfader(scope, player, equaliser, app.equaliser.state, newCompanion = { processor ->
            ExoPlayer.Builder(this, renderers(processor))
                .setMediaSourceFactory(DefaultMediaSourceFactory(dataSources, HiveExtractorsFactory()))
                .setLoadControl(quickStart())
                .setAudioAttributes(musicAttributes, /* handleAudioFocus = */ false)
                .build()
                .also { comp -> comp.addAnalyticsListener(AudioGlitchLog(this, "crossfade") { describeTrack(comp) }) }
        }, stopsAtSongEnd = { app.stopsAtSongEnd }, songGain = { tracks ->
            val eq = app.equaliser.state.value
            val mode = if (eq.replayGain == "smart") (if (ReplayGain.smartUsesAlbum(player)) "album" else "track") else eq.replayGain
            ReplayGain.linear(ReplayGain.tagsOf(tracks), mode, eq.clippingGuard)
        })
        // The queue's name in the car's and other controllers' queue view.
        player.playlistMetadata = androidx.media3.common.MediaMetadata.Builder().setTitle("Up next").build()
        player.addListener(PlayCounter(app.playRecorder, app.scrobbler, scope, player))
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) reclaimForDrive()
                // The user paused or picked something themselves: the drive's start is over.
                else if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) driveStartedAt = 0L
            }
        })
        // A call must not stop the music: while one is on, Hive holds the music through it (full volume,
        // on whatever output is active) instead of letting the call's focus grab pause it. Outside a call
        // this leaves ExoPlayer's own focus handling untouched. See CallThroughController.
        (getSystemService(AUDIO_SERVICE) as? android.media.AudioManager)?.let { am ->
            callThrough = CallThroughController(
                audioManager = am,
                player = player,
                handler = mainHandler,
                musicAttributes = musicAttributes,
                // On a TELEPHONY call the platform force-mutes USAGE_MEDIA (so staying on media would go
                // silent even with focus released) and the car/headset drops its hi-fi profile, so the
                // music rides the call's own voice stream. On a VoIP call neither happens, so the music
                // stays on USAGE_MEDIA at full quality — the mode decides, see CallThroughPolicy.useVoiceStream.
                callAttributes = AudioAttributes.Builder()
                    .setUsage(C.USAGE_VOICE_COMMUNICATION)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                callOn = { onACall() },
                callAudioMode = { am.mode },
                // While a call has the music on the voice stream, bind the system Media slider to it:
                // mirror the media stream's level into the final music gain, and hand it straight back to
                // full (the no-call default, media-stream-controlled) the moment the call ends.
                musicGain = { g -> MusicGainProcessor.gain = g },
                streamMusicLevel = {
                    MusicGainProcessor.levelFrom(
                        am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC),
                        am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC),
                    )
                },
                log = { msg -> CarLog.note(this, "call-through", msg) },
            ).also { it.start() }
        }
        // The songs the player has open (this one, and the ones either side a skip or crossfade opens):
        // their files aren't rewritten to keep Love in them until they're closed (see LoveFiles).
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (!events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED)) return
                val i = player.currentMediaItemIndex
                OpenSongs.ids = (i - 1..i + 2).filter { it in 0 until player.mediaItemCount }
                    .mapNotNull { player.getMediaItemAt(it).mediaId.substringAfterLast('|').toLongOrNull() }.toSet()
            }
        })
        // A shuffle starts from the song playing and plays every other song once after it. ExoPlayer's
        // own order put the starting song anywhere, so the songs ahead of it in the order never played.
        player.addListener(object : Player.Listener {
            override fun onShuffleModeEnabledChanged(enabled: Boolean) { upNext.clear(); if (enabled) shuffleFromCurrent(player) }
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED && newQueue) { newQueue = false; upNext.clear(); if (player.shuffleModeEnabled) shuffleFromCurrent(player) }
            }
            // A song put to play next has come up: the next one picked goes after those still to come.
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (upNext.firstOrNull() == mediaItem?.mediaId) upNext.removeAt(0) else if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) upNext.clear()
            }
        })
        // Auto DJ: when the queue reaches its last song with nothing after it, the music carries on —
        // after one of the phone's own songs, similar songs grown from the library (and Favorites once
        // nothing is close enough); after a streamed Apple Music or Spotify song, YouTube Music's radio.
        // So a single song — say the one result of a search — never just stops.
        player.addListener(object : Player.Listener {
            private var seeded: String? = null
            override fun onEvents(player: Player, events: Player.Events) {
                if (!events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) return
                if (!QueueRefill.shouldGrow(player.repeatMode, player.mediaItemCount, player.hasNextMediaItem(), queueFromSearch(player))) return
                val item = player.currentMediaItem ?: return
                if (seeded == item.mediaId) return
                val streamed = item.localConfiguration?.uri?.let { com.local.hive.mobile.data.wantedFrom(it) }
                val localId = item.mediaId.substringAfterLast('|').toLongOrNull()
                if (streamed == null && localId == null) {
                    android.util.Log.i("Hive", "Auto DJ: last song isn't a library or streamed song (${item.localConfiguration?.uri?.scheme})"); return
                }
                seeded = item.mediaId
                // Read off the player on its own thread (this callback) before going to IO for the picks.
                val inQueueIds = (0 until player.mediaItemCount).mapNotNullTo(HashSet()) { player.getMediaItemAt(it).mediaId.substringAfterLast('|').toLongOrNull() }
                scope.launch(Dispatchers.IO) {
                    val items = if (streamed != null) streamedRadio(streamed) else localRefill(localId!!, inQueueIds)
                    if (items.isEmpty()) { seeded = null; return@launch }
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        // Only if the queue still ends at that song (nothing was picked meanwhile).
                        if (player.currentMediaItem?.mediaId != item.mediaId || !QueueRefill.shouldGrow(player.repeatMode, player.mediaItemCount, player.hasNextMediaItem(), queueFromSearch(player))) { seeded = null; return@withContext }
                        val inQueue = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toSet()
                        player.addMediaItems(items.filter { it.mediaId !in inQueue })
                        seeded = null // done: the same song reached again later grows its own queue
                        // A song that had already ended (or failed) with nothing after it: carry on now.
                        if (player.playbackState == Player.STATE_ENDED || player.playerError != null) { player.seekToNextMediaItem(); player.prepare(); player.play() }
                    }
                }
            }

            private suspend fun streamedRadio(song: com.local.hive.mobile.data.WantedSong): List<MediaItem> {
                val tracks = runCatching { app.youTubeMusic.radio(song) }.onFailure { android.util.Log.w("Hive", "Auto DJ: ${it.message}") }.getOrNull().orEmpty()
                android.util.Log.i("Hive", "Auto DJ: ${tracks.size} songs like ${song.title}")
                if (tracks.isEmpty()) return emptyList()
                runCatching { app.dao.upsertStreamTracks(tracks) }
                return tracks.map { t -> t.toMediaItem(com.local.hive.mobile.data.ytmUriFor(com.local.hive.mobile.data.WantedSong(t.key, t.title, t.artist, t.album, t.durationMs))) }
            }

            private suspend fun localRefill(trackId: Long, inQueueIds: Set<Long>): List<MediaItem> {
                val library = runCatching { app.dao.allTracks() }.getOrNull().orEmpty()
                val seed = library.firstOrNull { it.id == trackId } ?: return emptyList()
                val plays = runCatching { app.dao.playCounts().associate { it.trackId to it.plays } }.getOrDefault(emptyMap())
                val favorites = runCatching { app.dao.lovedTracks().first() }.getOrNull().orEmpty()
                val mix = AutoDj.build(listOf(seed), library, plays, favorites.mapTo(HashSet()) { it.id })
                val chosen = QueueRefill.next(seed.id, mix, favorites, inQueueIds)
                android.util.Log.i("Hive", "Auto DJ: ${chosen.size} library songs after ${seed.title}")
                return chosen.map { it.toMediaItem() }
            }
        })
        // The next 20 streamed songs are found on YouTube Music while this one plays, so they start at once:
        // one at a time with a pause between (YouTube never sees a burst), started over when the queue moves.
        player.addListener(object : Player.Listener {
            private var preparing: kotlinx.coroutines.Job? = null
            override fun onEvents(player: Player, events: Player.Events) {
                if (!events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) return
                // What actually plays next, shuffle and repeat included.
                val tl = player.currentTimeline
                val next = if (tl.isEmpty) emptyList() else generateSequence(player.currentMediaItemIndex) { i ->
                    tl.getNextWindowIndex(i, player.repeatMode.takeIf { it != androidx.media3.common.Player.REPEAT_MODE_ONE } ?: androidx.media3.common.Player.REPEAT_MODE_OFF, player.shuffleModeEnabled).takeIf { it != androidx.media3.common.C.INDEX_UNSET }
                }.drop(1).take(20).filter { it != player.currentMediaItemIndex }.toList()
                    .mapNotNull { player.getMediaItemAt(it).localConfiguration?.uri }
                    .mapNotNull { com.local.hive.mobile.data.wantedFrom(it) }
                preparing?.cancel()
                if (next.isNotEmpty()) preparing = scope.launch(Dispatchers.IO) {
                    next.forEachIndexed { i, song -> runCatching { app.youTubeMusic.resolve(song) }; if (i >= 1) kotlinx.coroutines.delay(600) }
                }
            }
        })
        // Hive's lock-screen player covers the lock screen whenever Hive is in use: opened on wake
        // while locked, and when music starts on a locked awake phone. Paused, it stays for a while.
        // In the car (Android Auto), virtual displays suppress ACTION_SCREEN_ON / ACTION_SCREEN_OFF,
        // AND Pixel's AOD fade holds Display 0 in STATE_ON for ~4 seconds after locking — so we
        // track ACTION_DREAMING_STARTED / ACTION_DREAMING_STOPPED, Display 0 state, AND API 34+
        // KeyguardLockedStateListener so locking and waking always resets and re-shows cleanly.
        fun isKeyguardLockedNow(): Boolean {
            val km = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager ?: return false
            return km.isKeyguardLocked || km.inKeyguardRestrictedInputMode() || km.isDeviceLocked
        }
        // Hold the invisible SAW overlay exactly while the card is wanted AND the phone is locked, so the
        // background launch on the next wake is BAL-allowed (see LockPlayerLaunchOverlay). Released on unlock.
        fun syncLaunchOverlay() {
            bridge.holdLockPlayerLaunchOverlay(wantsLockPlayer(player) && isKeyguardLockedNow())
        }
        fun cancelPostWakeLockCheck() {
            wakeLockCheckRunnable?.let { mainHandler.removeCallbacks(it) }
            wakeLockCheckRunnable = null
        }
        fun schedulePostWakeLockCheck(source: String) {
            cancelPostWakeLockCheck()
            val r = Runnable {
                wakeLockCheckRunnable = null
                if (!LockPlayerPolicy.isDefaultDisplayAwake(this@PlaybackService)) return@Runnable
                val lockedNow = isKeyguardLockedNow()
                if (wantsLockPlayer(player) && lockedNow) {
                    CarLog.lockPlayer(this@PlaybackService, "post-wake ($source) locked; raising player")
                    bridge.showLockPlayerIfWanted(this@PlaybackService, bridge.wasRecentlyForeground())
                }
            }
            wakeLockCheckRunnable = r
            mainHandler.postDelayed(r, LockPlayerPolicy.POST_WAKE_LOCK_CHECK_DELAY_MS)
        }
        fun handleWakeSignal(source: String, privileged: Boolean) {
            LockPlayerPolicy.isDreaming = false
            val locked = isKeyguardLockedNow()
            val wants = wantsLockPlayer(player)
            CarLog.lockPlayer(this@PlaybackService, "$source; wants=$wants, locked=$locked, privileged=$privileged")
            if (wants && locked) {
                cancelPostWakeLockCheck()
                syncLaunchOverlay()
                // A broadcast wake (ACTION_SCREEN_ON / DREAMING_STOPPED) carries the launch grant the card
                // needs on Android 14+ (enforced on 16/17). It bypasses the show cooldown so that a
                // non-broadcast DisplayListener "display 0 ON" that fired moments earlier -- whose background
                // startActivity the OS silently dropped, yet which still armed the cooldown -- can no longer
                // suppress this launch. That suppression was the Pixel/Android-17 "card stopped showing" bug.
                // Gated to API 34+: below it the callback's own start succeeds, so bypassing here would just
                // launch a second time.
                val bypass = privileged && android.os.Build.VERSION.SDK_INT >= 34
                bridge.showLockPlayerIfWanted(this@PlaybackService, bridge.wasRecentlyForeground(), bypassShowCooldown = bypass)
            } else if (wants) {
                // Keyguard can engage ~25–80 ms after DREAMING_STOPPED when re-locking & waking quickly.
                schedulePostWakeLockCheck(source)
            }
        }
        fun refreshNextAlarm() {
            val trigger = runCatching {
                (getSystemService(ALARM_SERVICE) as? android.app.AlarmManager)?.nextAlarmClock?.triggerTime ?: 0L
            }.getOrDefault(0L)
            LockPlayerPolicy.updateScheduledAlarm(trigger, System.currentTimeMillis())
        }
        refreshNextAlarm()
        val audioManagerForAlarms = getSystemService(AUDIO_SERVICE) as? android.media.AudioManager
        if (audioManagerForAlarms != null) {
            val cb = object : android.media.AudioManager.AudioPlaybackCallback() {
                override fun onPlaybackConfigChanged(configs: MutableList<android.media.AudioPlaybackConfiguration>) {
                    val ringing = configs.any { it.audioAttributes.usage == android.media.AudioAttributes.USAGE_ALARM }
                    val wasRinging = LockPlayerPolicy.alarmAudioActive
                    LockPlayerPolicy.alarmAudioActive = ringing
                    if (ringing && !wasRinging) {
                        cancelPostWakeLockCheck()
                        CarLog.lockPlayer(this@PlaybackService, "alarm audio started (USAGE_ALARM); dismissing lock player")
                        bridge.dismissLockPlayerForAlarm()
                    }
                }
            }
            alarmPlaybackCallback = cb
            runCatching { audioManagerForAlarms.registerAudioPlaybackCallback(cb, mainHandler) }
        }
        screenOff = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        LockPlayerPolicy.isDreaming = false
                        LockPlayerPolicy.noteScreenOff(System.currentTimeMillis())
                        if (!LockPlayerPolicy.alarmAudioActive) LockPlayerPolicy.alarmAlertBroadcastActive = false
                        refreshNextAlarm()
                        cancelPostWakeLockCheck()
                        bridge.lockScreenChanged()
                        CarLog.lockPlayer(this@PlaybackService, "screen OFF received; wants=${wantsLockPlayer(player)}")
                        syncLaunchOverlay()
                    }
                    Intent.ACTION_SCREEN_ON -> handleWakeSignal("screen ON received", privileged = true)
                    Intent.ACTION_DREAMING_STARTED -> {
                        LockPlayerPolicy.isDreaming = true
                        refreshNextAlarm()
                        cancelPostWakeLockCheck()
                        bridge.lockScreenChanged()
                        CarLog.lockPlayer(this@PlaybackService, "dreaming STARTED; wants=${wantsLockPlayer(player)}")
                        syncLaunchOverlay()
                    }
                    Intent.ACTION_DREAMING_STOPPED -> handleWakeSignal("dreaming STOPPED", privileged = true)
                    Intent.ACTION_USER_PRESENT -> {
                        LockPlayerPolicy.isDreaming = false
                        LockPlayerPolicy.clearFiredAlarmWindow()
                        cancelPostWakeLockCheck()
                        CarLog.lockPlayer(this@PlaybackService, "user PRESENT received")
                        syncLaunchOverlay()
                    }
                    android.app.AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED -> {
                        refreshNextAlarm()
                        if (LockPlayerPolicy.isAlarmActive(this@PlaybackService)) {
                            cancelPostWakeLockCheck()
                            CarLog.lockPlayer(this@PlaybackService, "scheduled alarm fired; dismissing lock player")
                            bridge.dismissLockPlayerForAlarm()
                        }
                    }
                    "com.android.deskclock.ALARM_ALERT",
                    "com.google.android.deskclock.ALARM_ALERT",
                    "com.samsung.sec.android.clockpackage.alarm.ALARM_ALERT",
                    "com.samsung.sec.android.clockpackage.alarm.ALARM_STARTED_IN_ALERT" -> {
                        LockPlayerPolicy.alarmAlertBroadcastActive = true
                        cancelPostWakeLockCheck()
                        CarLog.lockPlayer(this@PlaybackService, "alarm alert broadcast (${intent.action}); dismissing lock player")
                        bridge.dismissLockPlayerForAlarm()
                    }
                    "com.android.deskclock.ALARM_DONE",
                    "com.android.deskclock.ALARM_DISMISS",
                    "com.android.deskclock.ALARM_SNOOZE",
                    "com.google.android.deskclock.ALARM_DONE",
                    "com.google.android.deskclock.ALARM_DISMISS",
                    "com.google.android.deskclock.ALARM_SNOOZE",
                    "com.samsung.sec.android.clockpackage.alarm.ALARM_STOPPED_IN_ALERT" -> {
                        LockPlayerPolicy.clearFiredAlarmWindow()
                        refreshNextAlarm()
                    }
                }
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            screenOff,
            android.content.IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_DREAMING_STARTED)
                addAction(Intent.ACTION_DREAMING_STOPPED)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(android.app.AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
                addAction("com.android.deskclock.ALARM_ALERT")
                addAction("com.google.android.deskclock.ALARM_ALERT")
                addAction("com.samsung.sec.android.clockpackage.alarm.ALARM_ALERT")
                addAction("com.samsung.sec.android.clockpackage.alarm.ALARM_STARTED_IN_ALERT")
                addAction("com.android.deskclock.ALARM_DONE")
                addAction("com.android.deskclock.ALARM_DISMISS")
                addAction("com.android.deskclock.ALARM_SNOOZE")
                addAction("com.google.android.deskclock.ALARM_DONE")
                addAction("com.google.android.deskclock.ALARM_DISMISS")
                addAction("com.google.android.deskclock.ALARM_SNOOZE")
                addAction("com.samsung.sec.android.clockpackage.alarm.ALARM_STOPPED_IN_ALERT")
            },
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED,
        )
        // Android 14+ (API 34+): track keyguard unlocked -> locked transitions directly so even if
        // the phone locks without entering AOD/off (or locks right after DREAMING_STOPPED), sentAway
        // is cleared immediately and the player comes up when the screen is awake.
        if (Build.VERSION.SDK_INT >= 34) {
            val km = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
            if (km != null) {
                lastKeyguardLocked = km.isKeyguardLocked
                val kl = KeyguardManager.KeyguardLockedStateListener { locked ->
                    val wasLocked = lastKeyguardLocked
                    lastKeyguardLocked = locked
                    if (!wasLocked && locked) {
                        bridge.lockScreenChanged()
                        syncLaunchOverlay()
                        val displayOn = LockPlayerPolicy.isDefaultDisplayOn(this@PlaybackService)
                        val dreaming = LockPlayerPolicy.isDreaming
                        val wants = wantsLockPlayer(player)
                        CarLog.lockPlayer(this@PlaybackService, "keyguard LOCKED; wants=$wants, displayOn=$displayOn, dreaming=$dreaming")
                        if (LockPlayerPolicy.shouldShowOnKeyguardLocked(wants, displayOn, dreaming)) {
                            cancelPostWakeLockCheck()
                            bridge.showLockPlayerIfWanted(this@PlaybackService, bridge.wasRecentlyForeground())
                        }
                    } else if (!locked) {
                        cancelPostWakeLockCheck()
                        syncLaunchOverlay()
                    }
                }
                keyguardLockedListener = kl
                runCatching { km.addKeyguardLockedStateListener(androidx.core.content.ContextCompat.getMainExecutor(this), kl) }
            }
        }
        // Android Auto holds active virtual displays, so global PowerManager wakefulness stays Awake
        // all drive and Android suppresses ACTION_SCREEN_ON / ACTION_SCREEN_OFF even when the phone's
        // own screen sleeps and wakes for taps or notifications. Listen to Display 0 directly.
        val displayManager = getSystemService(DISPLAY_SERVICE) as? android.hardware.display.DisplayManager
        lastDefaultDisplayState = displayManager?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.state ?: android.view.Display.STATE_UNKNOWN
        if (displayManager != null) {
            val dl = object : android.hardware.display.DisplayManager.DisplayListener {
                override fun onDisplayAdded(displayId: Int) {}
                override fun onDisplayRemoved(displayId: Int) {}
                override fun onDisplayChanged(displayId: Int) {
                    if (displayId != android.view.Display.DEFAULT_DISPLAY) return
                    val state = displayManager.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.state ?: return
                    val prev = lastDefaultDisplayState
                    lastDefaultDisplayState = state
                    when (LockPlayerPolicy.classifyDisplayTransition(prev, state)) {
                        DisplayTransition.TURNED_OFF -> {
                            cancelPostWakeLockCheck()
                            LockPlayerPolicy.noteScreenOff(System.currentTimeMillis())
                            // The phone's own screen genuinely powered off (not an AOD "dreaming" flap that
                            // keeps Display 0 on): this is the real sleep that lets the lock player come back.
                            bridge.lockScreenChanged(realDisplayOff = true)
                            CarLog.lockPlayer(this@PlaybackService, "display 0 OFF (${LockPlayerPolicy.displayStateName(prev)}->${LockPlayerPolicy.displayStateName(state)}); wants=${wantsLockPlayer(player)}")
                            syncLaunchOverlay()
                        }
                        DisplayTransition.TURNED_ON -> {
                            // A DisplayListener callback carries no launch grant on Android 14+, so its own
                            // show attempt may be dropped; mark it non-privileged so it doesn't bypass (or,
                            // via the cooldown it arms, suppress) the broadcast wake that follows.
                            handleWakeSignal("display 0 ON (${LockPlayerPolicy.displayStateName(prev)}->on)", privileged = false)
                        }
                        DisplayTransition.NONE -> Unit
                    }
                }
            }
            displayListener = dl
            displayManager.registerDisplayListener(dl, mainHandler)
        }
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                lastPlayingAt = System.currentTimeMillis()
                val locked = isKeyguardLockedNow()
                val displayOn = LockPlayerPolicy.isDefaultDisplayOn(this@PlaybackService)
                val dreaming = LockPlayerPolicy.isDreaming
                if (isPlaying) {
                    CarLog.lockPlayer(this@PlaybackService, "play started; locked=$locked, displayOn=$displayOn, dreaming=$dreaming")
                    // If the screen is already awake and locked (e.g. phone woke on car plug-in or a notification
                    // right before Android Auto resumed playback), show the lock player without ever waking a sleeping screen.
                    if (LockPlayerPolicy.shouldShowOnPlayStart(true, locked, displayOn, dreaming)) {
                        bridge.showLockPlayerIfWanted(this@PlaybackService, bridge.wasRecentlyForeground())
                    }
                }
                // Keep the launch overlay in step with play/pause while locked (music may start after lock).
                syncLaunchOverlay()
            }
        })
        // Listens that couldn't be sent last time go now.
        scope.launch(Dispatchers.IO) { app.scrobbler.scrobble(null) }
        memory = PlaybackMemory(
            this, app.dao,
            // A restored Apple Music or Spotify song plays in full again, not as its preview.
            streamUri = { s ->
                if (app.youTubeMusic.enabled.value) com.local.hive.mobile.data.ytmUriFor(com.local.hive.mobile.data.WantedSong(s.key, s.title, s.artist, s.album, s.durationMs))
                else null
            },
        ) { ids -> app.remoteMedia.mediaItems(ids) }
        player.addListener(object : Player.Listener {
            private var retried: String? = null

            // A full song that fails tries again: through the PC, then YouTube Music directly (once
            // with a fresh link). Never a 30-second preview. Whatever happens, the player never stays
            // wedged on a song it can't play: a broken song with a next skips, and a broken song with
            // nothing after it is dropped (see PlaybackRecovery) so the scrubber, play button and car
            // all recover instead of freezing on it.
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                val item = player.currentMediaItem ?: return
                val uri = item.localConfiguration?.uri ?: return
                val position = player.currentPosition
                fun retry(next: android.net.Uri, from: Long = position) {
                    player.replaceMediaItem(player.currentMediaItemIndex, item.buildUpon().setUri(next).build())
                    player.seekTo(player.currentMediaItemIndex, from)
                    player.prepare()
                    player.play()
                }
                val ytm = com.local.hive.mobile.data.wantedFrom(uri)
                val fromPc = app.sync.isPcStream(uri) == true || uri.path == "/api/stream/song"
                val action = PlaybackRecovery.decide(
                    isYtm = ytm != null,
                    isPcStream = fromPc,
                    ytmEnabled = app.youTubeMusic.enabled.value,
                    retriedYtm = retried == item.mediaId,
                    hasNext = player.hasNextMediaItem(),
                )
                // Persisted so a recurring "keeps skipping after an update" burst names its own cause in car-log.txt.
                CarLog.note(this@PlaybackService, "playback", "error ${error.errorCodeName} on \"${item.mediaMetadata.title}\" (${uri.scheme}) at ${position}ms -> $action")
                // A storm of failures one after another: stop on this song rather than tear through the queue.
                if ((action == PlaybackRecovery.Action.SkipToNext || action == PlaybackRecovery.Action.DropBroken) &&
                    skipGuard.recordSkip(System.currentTimeMillis())
                ) {
                    CarLog.note(this@PlaybackService, "playback", "rapid-skip guard tripped — pausing on \"${item.mediaMetadata.title}\"")
                    skipGuard.reset()
                    player.pause()
                    return
                }
                when (action) {
                    PlaybackRecovery.Action.RetryFreshYtm -> { retried = item.mediaId; app.youTubeMusic.invalidate(ytm!!.key); retry(uri) }
                    PlaybackRecovery.Action.RetryViaYtm -> {
                        val m = item.mediaMetadata
                        val song = com.local.hive.mobile.data.WantedSong(item.mediaId, m.title?.toString().orEmpty(), m.artist?.toString().orEmpty(), m.albumTitle?.toString().orEmpty(), m.durationMs ?: 0)
                        retry(android.net.Uri.parse(com.local.hive.mobile.data.ytmUriFor(song)))
                    }
                    PlaybackRecovery.Action.SkipToNext -> { player.seekToNextMediaItem(); player.prepare(); player.play() }
                    PlaybackRecovery.Action.DropBroken -> {
                        val i = player.currentMediaItemIndex
                        if (player.mediaItemCount <= 1) player.clearMediaItems() else player.removeMediaItem(i)
                    }
                }
            }
            override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) { genre.value = mediaMetadata.genre?.toString().orEmpty() }
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) { replayGainTags.value = ReplayGain.tagsOf(tracks); queueTick.value++ }
            // Podcast episodes pick up where they were left, and are marked done when played through.
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) lastPodcast?.let { app.podcastStore.setProgress(it, com.local.hive.mobile.data.PodcastStorePort.FINISHED) }
                val id = mediaItem?.mediaId?.takeIf { it.startsWith("pod:") }
                lastPodcast = id
                val saved = id?.let { app.podcastStore.progress.value[it] } ?: 0
                if (saved > 5_000) player.seekTo(saved)
                // Playing a finished episode again starts it over.
                else if (id != null && saved == com.local.hive.mobile.data.PodcastStorePort.FINISHED) app.podcastStore.setProgress(id, 0)

                if (mediaItem != null) {
                    val artUri = mediaItem.mediaMetadata.artworkUri
                    val carUri = if (artUri != null && artUri.toString().startsWith("content://media/")) {
                        val albumId = artUri.lastPathSegment?.toLongOrNull() ?: mediaItem.mediaId.substringAfterLast('|').toLongOrNull()
                        if (albumId != null) CoverProvider.uriFor(this@PlaybackService, albumId) else artUri
                    } else artUri
                    if (carUri != null) {
                        val granted = mediaItem.buildUpon().setMediaMetadata(mediaItem.mediaMetadata.buildUpon().setArtworkUri(carUri).build()).build()
                        if (CarLog.carConnected) CoverProvider.grant(this@PlaybackService, CarLog.ANDROID_AUTO, listOf(granted))
                        // The watch's media card shows art only if the Wear companion can read the cover URI;
                        // grant it on every song so art follows playback (the car gate above doesn't apply here).
                        CoverProvider.grantToWear(this@PlaybackService, listOf(granted))
                    }
                    // Warm the cover-bytes cache so the watch's media card has art ready for this song
                    // and the next one (embedded as artworkData in getMediaMetadata). When the current
                    // song's bytes land, re-publish so the Wear media card gets the cover even though it
                    // loaded after the song started (the one-shot legacy metadata wouldn't otherwise update).
                    ArtworkDataCache.preload(this@PlaybackService, scope, mediaItem.mediaMetadata.artworkUri) { embedArtBytesIfCurrent(it) }
                    player.nextMediaItemIndex.takeIf { it != androidx.media3.common.C.INDEX_UNSET }?.let {
                        ArtworkDataCache.preload(this@PlaybackService, scope, player.getMediaItemAt(it).mediaMetadata.artworkUri)
                    }
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) lastPodcast?.let { savePodcast(player, it) }
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) lastPodcast?.let { app.podcastStore.setProgress(it, com.local.hive.mobile.data.PodcastStorePort.FINISHED) }
            }
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) memory.saveQueue(player)
            }
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_METADATA_CHANGED)) refreshWidget(player)
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                        Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) memory.saveCursor(player)
                // Keep Hive on the watch in step: current song + up-next, on any change that alters either.
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_METADATA_CHANGED,
                        Player.EVENT_TIMELINE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) wearPublisher.publishFrom(player)
            }
        })
        // Runaway-skip guard, auto-advance side: errors are counted in onPlayerError; here we catch tracks
        // that END almost as soon as they start (reason AUTO with a tiny dwell) and stop the storm too.
        player.addListener(object : Player.Listener {
            private var lastChangeAt = System.currentTimeMillis()
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val now = System.currentTimeMillis()
                val dwell = now - lastChangeAt
                lastChangeAt = now
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && dwell < 2_000L) {
                    CarLog.note(this@PlaybackService, "playback", "auto-advanced after only ${dwell}ms on \"${mediaItem?.mediaMetadata?.title}\"")
                    if (skipGuard.recordSkip(now)) {
                        CarLog.note(this@PlaybackService, "playback", "rapid-skip guard tripped on auto-advance — pausing")
                        skipGuard.reset()
                        player.pause()
                    }
                } else if (dwell >= 2_000L) skipGuard.reset()
            }
        })
        scope.launch {
            while (isActive) {
                delay(5_000)
                if (player.isPlaying) {
                    memory.saveCursor(player); lastPodcast?.let { savePodcast(player, it) }
                    if (player.currentPosition > 3_000) skipGuard.reset() // a song genuinely playing clears the run
                }
            }
        }
        // The curve follows the settings, and for "Auto-Select by Genre" the playing song's genre.
        scope.launch {
            combine(app.equaliser.state, genre) { eq, g -> if (eq.enabled) eq.curve(g) else null }.collect { equaliser.setCurve(it) }
        }
        scope.launch {
            combine(app.equaliser.state, replayGainTags, queueTick) { eq, tags, _ ->
                val mode = if (eq.replayGain == "smart") (if (ReplayGain.smartUsesAlbum(player)) "album" else "track") else eq.replayGain
                ReplayGain.linear(tags, mode, eq.clippingGuard)
            }.distinctUntilChanged().collect { gain ->
                android.util.Log.i("HiveSound", "ReplayGain ${app.equaliser.state.value.replayGain}: x%.3f".format(gain))
                equaliser.setSongGain(gain)
            }
        }
        // Pick up where the last session left off, paused, unless something was queued meanwhile.
        scope.launch { ensureRestored(player) }
        val open = bridge.sessionActivityIntent(this)
        libraryBrowser = LibraryBrowser(this, app.dao, app.youTubeMusic)
        fun <T> future(block: suspend () -> T): ListenableFuture<T> = SettableFuture.create<T>().also { f ->
            scope.launch { runCatching { withContext(Dispatchers.IO) { block() } }.fold({ f.set(it) }, { f.setException(it) }) }
        }
        // Skipping forward goes through the crossfade when "Crossfade when skipping" is on.
        val sessionPlayer = object : androidx.media3.common.ForwardingPlayer(player) {
            override fun seekToNext() { if (!crossfader.skip()) super.seekToNext() }
            override fun seekToNextMediaItem() { if (!crossfader.skip()) super.seekToNextMediaItem() }
            // Play from the car, a headset or the lock screen always starts the music: after an error it
            // prepares again, and when another app (the assistant, a call) took the sound, it asks for it back.
            override fun play() {
                if (playbackState == Player.STATE_IDLE) super.prepare()
                if (mediaItemCount == 0) {
                    scope.launch {
                        if (ensureRestored(player)) {
                            super.play()
                        }
                    }
                    return
                }
                if (playWhenReady && !isPlaying) super.pause()
                super.play()
            }

            override fun getMediaMetadata(): androidx.media3.common.MediaMetadata {
                val meta = super.getMediaMetadata()
                val item = currentMediaItem
                val title = meta.title ?: item?.mediaMetadata?.title
                val artist = meta.artist ?: item?.mediaMetadata?.artist
                val album = meta.albumTitle ?: item?.mediaMetadata?.albumTitle
                val rawArt = meta.artworkUri ?: item?.mediaMetadata?.artworkUri
                val carArt = if (rawArt != null && (rawArt.toString().startsWith("content://media/") || rawArt.scheme == "file")) {
                    val albumId = rawArt.lastPathSegment?.toLongOrNull() ?: item?.mediaId?.substringAfterLast('|')?.toLongOrNull()
                    if (albumId != null) CoverProvider.uriFor(this@PlaybackService, albumId) else rawArt
                } else rawArt

                // The Wear OS companion can't resolve the private cover URI, so the watch's media card
                // gets no art. Embed the cover bytes too: media3 turns artworkData into the platform
                // ALBUM_ART bitmap the watch actually receives. Bytes come from a warm cache (loads happen
                // off this thread on song change); if not ready yet, start a load for the next read.
                val artBytes = ArtworkDataCache.bytesFor(rawArt)
                if (artBytes == null) ArtworkDataCache.preload(this@PlaybackService, scope, rawArt) { embedArtBytesIfCurrent(it) }

                return meta.buildUpon()
                    .setTitle(title)
                    .setArtist(artist)
                    .setAlbumTitle(album)
                    .setArtworkUri(carArt)
                    .apply { if (artBytes != null) setArtworkData(artBytes, androidx.media3.common.MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
                    .build()
            }
        }
        // Watch taps reach the session's player directly (see WearCommands): the same crossfade-aware skip
        // and play as a headset or the car, without building a MediaController for every tap.
        WearCommands.player = sessionPlayer
        WearCommands.publisher = wearPublisher
        session = MediaLibrarySession.Builder(this, sessionPlayer, object : MediaLibrarySession.Callback {
            // Every controller (the car, the lock screen, Bluetooth) may use Hive's heart, shuffle and repeat buttons.
            override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
                MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .also {
                        CarLog.note(this@PlaybackService, controller.packageName, "connect (controller version ${controller.controllerVersion}, trusted ${controller.isTrusted})")
                        val wasInCar = CarLog.carConnected
                        // Derive car state from the live controller set plus this just-accepted controller
                        // (it is not yet in connectedControllers), so a missed disconnect can never latch it.
                        val aaNow = controller.packageName == CarLog.ANDROID_AUTO ||
                            CarLog.anyAndroidAuto(session.connectedControllers.map { it.packageName })
                        CarLog.car(this@PlaybackService, aaNow)
                        scope.launch {
                            ensureRestored(player)
                            player.currentMediaItem?.let { item ->
                                val artUri = item.mediaMetadata.artworkUri
                                val carUri = if (artUri != null && artUri.toString().startsWith("content://media/")) {
                                    val albumId = artUri.lastPathSegment?.toLongOrNull() ?: item.mediaId.substringAfterLast('|').toLongOrNull()
                                    if (albumId != null) CoverProvider.uriFor(this@PlaybackService, albumId) else artUri
                                } else artUri
                                if (carUri != null) {
                                    val granted = item.buildUpon().setMediaMetadata(item.mediaMetadata.buildUpon().setArtworkUri(carUri).build()).build()
                                    CoverProvider.grant(this@PlaybackService, controller.packageName, listOf(granted))
                                    // So the watch's media card can show art for whatever's already playing
                                    // when it starts bridging, not only after the next song change.
                                    CoverProvider.grantToWear(this@PlaybackService, listOf(granted))
                                }
                            }
                        }
                        if (controller.packageName == CarLog.ANDROID_AUTO && !wasInCar) startForDrive()
                    }
                    .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                        .add(CMD_SHUFFLE).add(CMD_REPEAT).add(CMD_SKIP)
                        // CMD_LOVE is exposed to Hive's own UI, Android Auto, Automotive OS, SystemUI,
                        // and trusted media controllers so the car/lock-screen heart button works.
                        // HIVE_PLAY_NEXT rewrites the queue and stays strictly restricted to Hive's own UI.
                        .apply {
                            if (SessionCommandPolicy.canLove(session, controller, this@PlaybackService.packageName)) add(CMD_LOVE)
                            // HIVE_BALANCE (cover-swipe stereo pan) is Hive's own UI only, like the queue commands.
                            if (SessionCommandPolicy.canMutateQueue(controller.packageName, this@PlaybackService.packageName)) { add(HIVE_PLAY_NEXT); add(HIVE_BALANCE) }
                        }
                        .build())
                    .build()

            override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) =
                // Recompute from the controllers that remain, excluding the one leaving: self-heals even if
                // an earlier Android Auto disconnect was never delivered.
                CarLog.car(this@PlaybackService, CarLog.anyAndroidAuto(
                    session.connectedControllers.filter { it !== controller }.map { it.packageName },
                ))

            override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: androidx.media3.session.SessionCommand, args: android.os.Bundle): ListenableFuture<androidx.media3.session.SessionResult> {
                // Defence in depth: re-check caller policy on dispatch so untrusted apps cannot invoke mutating commands.
                val canLove = SessionCommandPolicy.canLove(session, controller, this@PlaybackService.packageName)
                val ownUi = SessionCommandPolicy.canMutateQueue(controller.packageName, this@PlaybackService.packageName)
                when (customCommand.customAction) {
                    CMD_LOVE.customAction -> {
                        if (!canLove) return com.google.common.util.concurrent.Futures.immediateFuture(androidx.media3.session.SessionResult(androidx.media3.session.SessionError.ERROR_PERMISSION_DENIED))
                        CarLog.note(this@PlaybackService, controller.packageName, "love toggle")
                        toggleLove(player)
                    }
                    // Hive's own skip button: what the player does is reported back, instead of the app
                    // guessing the next song at once (it showed for a moment, then the crossfade's song).
                    CMD_SKIP.customAction -> if (!crossfader.skip()) player.seekToNext()
                    CMD_SHUFFLE.customAction -> player.shuffleModeEnabled = !player.shuffleModeEnabled
                    HIVE_PLAY_NEXT.customAction -> {
                        if (!ownUi) return com.google.common.util.concurrent.Futures.immediateFuture(androidx.media3.session.SessionResult(androidx.media3.session.SessionError.ERROR_PERMISSION_DENIED))
                        placeNext(player, args.getInt("count"), args.getString("first").orEmpty())
                    }
                    // A sideways drag on the Now Playing cover pans the audio; 0 recentres on release.
                    HIVE_BALANCE.customAction -> {
                        if (!ownUi) return com.google.common.util.concurrent.Futures.immediateFuture(androidx.media3.session.SessionResult(androidx.media3.session.SessionError.ERROR_PERMISSION_DENIED))
                        BalanceProcessor.balance = args.getFloat("value", 0f)
                    }
                    CMD_REPEAT.customAction -> player.repeatMode = when (player.repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF }
                }
                return com.google.common.util.concurrent.Futures.immediateFuture(androidx.media3.session.SessionResult(androidx.media3.session.SessionResult.RESULT_SUCCESS))
            }

            override fun onSetRating(session: MediaSession, controller: MediaSession.ControllerInfo, rating: androidx.media3.common.Rating): ListenableFuture<androidx.media3.session.SessionResult> {
                if (!SessionCommandPolicy.canLove(session, controller, this@PlaybackService.packageName)) {
                    return com.google.common.util.concurrent.Futures.immediateFuture(androidx.media3.session.SessionResult(androidx.media3.session.SessionError.ERROR_PERMISSION_DENIED))
                }
                val target = SessionCommandPolicy.ratingToLoved(rating)
                    ?: return com.google.common.util.concurrent.Futures.immediateFuture(androidx.media3.session.SessionResult(androidx.media3.session.SessionError.ERROR_NOT_SUPPORTED))
                CarLog.note(this@PlaybackService, controller.packageName, "rating love=$target")
                setLove(player, target)
                return com.google.common.util.concurrent.Futures.immediateFuture(androidx.media3.session.SessionResult(androidx.media3.session.SessionResult.RESULT_SUCCESS))
            }

            // Play from the car, headphones or a Bluetooth button while a radio station sits paused: Hive's
            // music comes back (the saved queue), so a station never starts in place of it on plugging in.
            override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean {
                @Suppress("DEPRECATION")
                val key = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent::class.java) else intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT))
                val play = key?.action == android.view.KeyEvent.ACTION_DOWN && key.keyCode in listOf(android.view.KeyEvent.KEYCODE_MEDIA_PLAY, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_HEADSETHOOK)
                val station = player.currentMediaItem?.mediaId?.let(PlaybackMemory::notMusic) == true
                if (play && station && !player.isPlaying) {
                    CarLog.note(this@PlaybackService, controllerInfo.packageName, "play with a station paused: music instead")
                    scope.launch {
                        val music = memory.restore()
                        if (music != null) player.setMediaItems(music.items, music.index, music.positionMs)
                        player.prepare(); player.play()
                    }
                    return true
                }
                return super.onMediaButtonEvent(session, controllerInfo, intent)
            }

            // Bluetooth play or the system's media controls after a reboot resume the saved queue.
            override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo): ListenableFuture<MediaItemsWithStartPosition> =
                future {
                    CarLog.note(this@PlaybackService, controller.packageName, "resume playback")
                    memory.restore()?.let { MediaItemsWithStartPosition(it.items, it.index, it.positionMs) } ?: throw UnsupportedOperationException("Nothing to resume") }

            // Android Auto and other browsers: Hive's library as a tree.
            override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> {
                CarLog.note(this@PlaybackService, browser.packageName, "library root (recent ${params?.isRecent}, offline ${params?.isOffline})")
                // The car lays folders out as grids of covers and songs as lists unless a folder says otherwise.
                return com.google.common.util.concurrent.Futures.immediateFuture(LibraryResult.ofItem(this@PlaybackService.libraryBrowser.root(), LibraryParams.Builder().setExtras(this@PlaybackService.libraryBrowser.rootExtras()).build()))
            }

            override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<com.google.common.collect.ImmutableList<MediaItem>>> =
                future {
                    val shown = runCatching { this@PlaybackService.libraryBrowser.children(parentId).drop(page * pageSize).take(pageSize) }
                        .onFailure { CarLog.note(this@PlaybackService, browser.packageName, "children of $parentId failed: $it") }.getOrThrow()
                    CarLog.note(this@PlaybackService, browser.packageName, "children of $parentId page $page: ${shown.size}")
                    CoverProvider.grant(this@PlaybackService, browser.packageName, shown)
                    LibraryResult.ofItemList(shown, params)
                }

            override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> =
                future {
                    val item = this@PlaybackService.libraryBrowser.resolve(listOf(MediaItem.Builder().setMediaId(mediaId).build())).first.firstOrNull()
                    if (item != null) LibraryResult.ofItem(item, null) else LibraryResult.ofError(androidx.media3.session.SessionError.ERROR_BAD_VALUE)
                }

            override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> {
                CarLog.note(this@PlaybackService, browser.packageName, "search: \"$query\"")
                scope.launch {
                    val found = withContext(Dispatchers.IO) { this@PlaybackService.libraryBrowser.search(query) }
                    lastSearch = found
                    session.notifySearchResultChanged(browser, query, found.size, params)
                }
                return com.google.common.util.concurrent.Futures.immediateFuture(LibraryResult.ofVoid())
            }

            override fun onGetSearchResult(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<com.google.common.collect.ImmutableList<MediaItem>>> =
                future {
                    val shown = (lastSearch.ifEmpty { this@PlaybackService.libraryBrowser.search(query) }).drop(page * pageSize).take(pageSize)
                    CoverProvider.grant(this@PlaybackService, browser.packageName, shown)
                    LibraryResult.ofItemList(shown, params)
                }

            // A song picked in a browser plays its list from there; items from Hive itself pass straight through.
            override fun onAddMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> =
                if (mediaItems.all { it.localConfiguration != null }) com.google.common.util.concurrent.Futures.immediateFuture(mediaItems)
                else future { this@PlaybackService.libraryBrowser.resolve(mediaItems).first.toMutableList() }

            override fun onSetMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<MediaItemsWithStartPosition> {
                newQueue = true
                val single = mediaItems.singleOrNull()
                val reqMeta = single?.requestMetadata
                if (single != null && (single.mediaId.isEmpty() || reqMeta?.searchQuery != null || reqMeta?.extras != null)) {
                    val q = reqMeta?.searchQuery ?: reqMeta?.extras?.getString(android.app.SearchManager.QUERY) ?: reqMeta?.extras?.getString(android.provider.MediaStore.EXTRA_MEDIA_TITLE) ?: reqMeta?.extras?.getString(android.provider.MediaStore.EXTRA_MEDIA_ARTIST)
                    CarLog.note(this@PlaybackService, controller.packageName, "voice/search play: \"$q\" (id='${single.mediaId}')")
                }
                // Clamp the controller-supplied start index (the session is exported, so an out-of-range
                // index from any controller / Android Auto would otherwise throw out of ExoPlayer and crash
                // the playback service). C.INDEX_UNSET passes through as media3's "default start". The resolve
                // branch below already clamps; this fast path did not.
                val safeStart = if (startIndex == androidx.media3.common.C.INDEX_UNSET) startIndex
                    else startIndex.coerceIn(0, (mediaItems.size - 1).coerceAtLeast(0))
                return if (mediaItems.all { it.localConfiguration != null }) com.google.common.util.concurrent.Futures.immediateFuture(MediaItemsWithStartPosition(mediaItems, safeStart, startPositionMs))
                else future {
                    val (queue, start) = this@PlaybackService.libraryBrowser.resolve(mediaItems)
                    // Nothing matched and nothing to stream: fail the future so media3 leaves the current
                    // queue playing, instead of replacing it with an empty list (which would stop the music).
                    if (queue.isEmpty()) { newQueue = false; throw UnsupportedOperationException("Nothing to play for this request") }
                    MediaItemsWithStartPosition(queue, if (mediaItems.size == 1) start else startIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0)), startPositionMs)
                }
            }
        }).setSessionActivity(open)
            .setBitmapLoader(androidx.media3.session.CacheBitmapLoader(CoverBitmapLoader(this, scope)))
            .build()
        // A crossfade under way reaches Hive's screens, which keep showing the song fading out until it's done.
        scope.launch { crossfader.handover.collect { h -> session?.setSessionExtras(h?.toBundle() ?: android.os.Bundle.EMPTY) } }
        // The buttons follow the song, its heart, shuffle and repeat.
        scope.launch { app.dao.loveStates().collect { list -> lovedIds.value = list.filter { it.loved }.mapTo(HashSet()) { it.trackId }; refreshButtons(player) } }
        scope.launch { app.streamLoves.loves.collect { refreshButtons(player) } }
        scope.launch { app.remoteMedia.lovedIds.collect { refreshButtons(player) } }
        // When the phone UI's accent changes (new cover or theme), push it to the watch so Hive there
        // wears the identical colour. Debounced: in the cover-art theme the accent animates frame-by-frame
        // during a cross-fade, and without this each frame would fire a full state+art push and flood the
        // watch's message channel. Publish once it settles.
        scope.launch { WearAccentBus.accent.debounce(300).collect { wearPublisher.publishFrom(player) } }
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(
                        Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_TIMELINE_CHANGED,
                        Player.EVENT_MEDIA_METADATA_CHANGED,
                        Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                        Player.EVENT_REPEAT_MODE_CHANGED,
                    )
                ) refreshButtons(player)
            }
        })
        refreshButtons(player)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        CarLog.note(this, controllerInfo.packageName, "asks for the session (${if (session == null) "none yet" else "ready"})")
        return session
    }

    private companion object {
        val CMD_LOVE = androidx.media3.session.SessionCommand("hive.love", android.os.Bundle.EMPTY)
        const val LOCK_PLAYER_AFTER_PAUSE_MS = 30 * 60_000L
        val CMD_SHUFFLE = androidx.media3.session.SessionCommand("hive.shuffle", android.os.Bundle.EMPTY)
        val CMD_REPEAT = androidx.media3.session.SessionCommand("hive.repeat", android.os.Bundle.EMPTY)
        val CMD_SKIP = HIVE_SKIP
    }

    private lateinit var libraryBrowser: LibraryBrowser
    private val lovedIds = MutableStateFlow<Set<Long>>(emptySet())
    private var lastButtonState: Triple<Boolean?, Boolean, Int>? = null

    /**
     * The heart, shuffle and repeat buttons beside the transport controls in
     * the car, on the system lock screen and in the notification's overflow,
     * showing the current state.
     */
    private val hive get() = applicationContext as PlaybackHost
    private val bridge get() = applicationContext as PlaybackUiBridge

    /** The current song's heart (see heartFor): null when it takes none. */
    private fun heart(player: Player): Boolean? {
        val item = player.currentMediaItem ?: return null
        if (item.mediaId.startsWith(hive.remoteMedia.mediaPrefix)) scope.launch { hive.remoteMedia.load() }
        val title = (item.mediaMetadata.title ?: player.mediaMetadata.title)?.toString().orEmpty()
        val artist = (item.mediaMetadata.artist ?: player.mediaMetadata.artist)?.toString().orEmpty()
        return com.local.hive.mobile.data.heartFor(item.mediaId, title, artist,
            lovedIds.value, hive.streamLoves.loves.value, hive.remoteMedia.lovedIds.value)
    }

    private fun setLove(player: Player, targetLoved: Boolean) {
        val item = player.currentMediaItem ?: return
        if (heart(player) == null) return
        val id = item.mediaId.substringAfterLast('|').toLongOrNull()
        if (id != null) scope.launch { hive.sync.setLoved(listOf(id), targetLoved) }
        else {
            val m = item.mediaMetadata
            val title = (m.title ?: player.mediaMetadata.title)?.toString().orEmpty()
            val artist = (m.artist ?: player.mediaMetadata.artist)?.toString().orEmpty()
            val album = (m.albumTitle ?: player.mediaMetadata.albumTitle)?.toString().orEmpty()
            val durationMs = player.duration.takeIf { it > 0 } ?: m.durationMs ?: 0L
            val art = (m.artworkUri ?: player.mediaMetadata.artworkUri)?.toString().orEmpty()
            hive.sync.setStreamLoved(title, artist, album, durationMs, art, item.mediaId, targetLoved)
        }
    }

    private fun toggleLove(player: Player) {
        val loved = heart(player) ?: return
        setLove(player, !loved)
    }

    private fun refreshButtons(player: Player) {
        val session = session ?: return
        val loved = heart(player)
        val state = Triple(loved, player.shuffleModeEnabled, player.repeatMode)
        if (state == lastButtonState) return
        lastButtonState = state
        fun button(icon: Int, name: String, command: androidx.media3.session.SessionCommand) =
            androidx.media3.session.CommandButton.Builder(icon).setDisplayName(name).setSessionCommand(command).setSlots(androidx.media3.session.CommandButton.SLOT_OVERFLOW).build()
        val buttons = listOfNotNull(
            loved?.let { if (it) button(androidx.media3.session.CommandButton.ICON_HEART_FILLED, "Remove from Favorites", CMD_LOVE) else button(androidx.media3.session.CommandButton.ICON_HEART_UNFILLED, "Add to Favorites", CMD_LOVE) },
            if (player.shuffleModeEnabled) button(androidx.media3.session.CommandButton.ICON_SHUFFLE_ON, "Shuffle on", CMD_SHUFFLE) else button(androidx.media3.session.CommandButton.ICON_SHUFFLE_OFF, "Shuffle off", CMD_SHUFFLE),
            when (player.repeatMode) {
                Player.REPEAT_MODE_ONE -> button(androidx.media3.session.CommandButton.ICON_REPEAT_ONE, "Repeat one", CMD_REPEAT)
                Player.REPEAT_MODE_ALL -> button(androidx.media3.session.CommandButton.ICON_REPEAT_ALL, "Repeat all", CMD_REPEAT)
                else -> button(androidx.media3.session.CommandButton.ICON_REPEAT_OFF, "Repeat off", CMD_REPEAT)
            },
        )
        session.setMediaButtonPreferences(buttons)
    }
    private lateinit var crossfader: Crossfader
    private var lastSearch: List<MediaItem> = emptyList()

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0 || player.playbackState == Player.STATE_ENDED) {
            stopSelf()
        }
    }

    /** When this drive's music started on its own (0: not in a drive's first moments). */
    private var driveStartedAt = 0L
    private var driveReclaimed = false

    private fun onACall() = LockPlayerPolicy.isRealCallAudioMode(
        getSystemService(android.media.AudioManager::class.java)?.mode ?: 0, // 0 == MODE_NORMAL (no call)
    )

    /**
     * Once a cover's JPEG bytes are cached, embed them in the current item's metadata so the platform
     * session metadata re-publishes with the `ALBUM_ART` bitmap the Wear media card reads.
     *
     * The phone notification shows the cover because media3 loads the artwork URI into a bitmap
     * asynchronously and updates the notification when it arrives. The legacy session metadata the watch's
     * media card mirrors is built ONCE, when the metadata changes — so a cover that finishes loading after
     * the song started never reaches the watch. Embedding the bytes is a real metadata change, so it fires
     * `onMediaMetadataChanged` and the session re-publishes with the bitmap attached.
     *
     * Runs on the main (player) thread. A no-op unless [artUri] is still the current song's art and no
     * bytes are embedded yet. `replaceMediaItem` with the same URI is seamless — metadata is not part of a
     * MediaItem's LocalConfiguration, so playback is not interrupted.
     */
    private fun embedArtBytesIfCurrent(artUri: android.net.Uri) {
        val p = session?.player ?: return
        val idx = p.currentMediaItemIndex
        if (idx == androidx.media3.common.C.INDEX_UNSET) return
        val item = p.currentMediaItem ?: return
        if (item.mediaMetadata.artworkUri != artUri) return      // already moved on to another song
        if (item.mediaMetadata.artworkData != null) return       // already embedded — nothing to do
        val bytes = ArtworkDataCache.bytesFor(artUri) ?: return
        val updated = item.buildUpon().setMediaMetadata(
            item.mediaMetadata.buildUpon()
                .setArtworkData(bytes, androidx.media3.common.MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                .build(),
        ).build()
        android.util.Log.i("HiveArt", "embedded cover bytes for '${item.mediaMetadata.title}'; re-publishing session metadata for the Wear media card")
        p.replaceMediaItem(idx, updated)
    }

    private suspend fun ensureRestored(targetPlayer: Player? = session?.player): Boolean {
        val p = targetPlayer ?: return false
        if (p.mediaItemCount > 0) return true
        val saved = withContext(Dispatchers.IO) { memory.restore() } ?: return false
        if (p.mediaItemCount > 0) return true
        p.setMediaItems(saved.items, saved.index, saved.positionMs)
        p.shuffleModeEnabled = saved.shuffle
        p.repeatMode = saved.repeatMode
        p.prepare()
        return true
    }

    /**
     * The phone joined the car (Android Auto came, after a while away): Hive's music starts, from
     * where it was, unless Hive is already playing or a call is on. Hive takes the sound, so
     * whatever Android Auto or the Assistant started meanwhile (a news briefing) stops. A reconnect
     * a few minutes into the same drive (a loose cable) is left alone.
     */
    private fun startForDrive() {
        val away = CarLog.disconnectedAt
        if (away > 0 && System.currentTimeMillis() - away < DRIVE_GAP_MS) return
        scope.launch {
            val player = session?.player ?: return@launch
            val station = player.currentMediaItem?.mediaId?.let(PlaybackMemory::notMusic) == true
            if (player.mediaItemCount == 0 || station) {
                ensureRestored(player)
            }
            player.currentMediaItem?.let { item ->
                val artUri = item.mediaMetadata.artworkUri
                val carUri = if (artUri != null && artUri.toString().startsWith("content://media/")) {
                    val albumId = artUri.lastPathSegment?.toLongOrNull() ?: item.mediaId.substringAfterLast('|').toLongOrNull()
                    if (albumId != null) CoverProvider.uriFor(this@PlaybackService, albumId) else artUri
                } else artUri
                if (carUri != null) {
                    CoverProvider.grant(this@PlaybackService, CarLog.ANDROID_AUTO, listOf(
                        item.buildUpon().setMediaMetadata(item.mediaMetadata.buildUpon().setArtworkUri(carUri).build()).build()
                    ))
                }
            }
            // Android Auto starts its own things first (it resumes its last app); Hive comes after.
            delay(2_500)
            if (player.isPlaying || onACall() || !CarLog.carConnected) return@launch
            CarLog.note(this@PlaybackService, CarLog.ANDROID_AUTO, "drive starts: Hive plays")
            driveStartedAt = System.currentTimeMillis(); driveReclaimed = false
            player.prepare(); player.play()
        }
    }

    /**
     * Something took the sound away from Hive just as the drive began (a news briefing starting a
     * moment late): Hive takes it back, once. Later, or a second time, what the user picked wins.
     */
    private fun reclaimForDrive() {
        if (driveStartedAt == 0L || driveReclaimed || System.currentTimeMillis() - driveStartedAt > RECLAIM_MS) return
        driveReclaimed = true
        scope.launch {
            val player = session?.player ?: return@launch
            delay(1_500)
            if (player.isPlaying || onACall() || !CarLog.carConnected) return@launch
            CarLog.note(this@PlaybackService, CarLog.ANDROID_AUTO, "sound taken at the drive's start: Hive plays again")
            player.play()
        }
    }

    override fun onDestroy() {
        OpenSongs.ids = emptySet()
        WearCommands.player = null
        WearCommands.publisher = null
        wakeLockCheckRunnable?.let { mainHandler.removeCallbacks(it) }
        wakeLockCheckRunnable = null
        screenOff?.let { runCatching { unregisterReceiver(it) } }
        if (Build.VERSION.SDK_INT >= 34 && keyguardLockedListener != null) {
            runCatching {
                (getSystemService(KEYGUARD_SERVICE) as? KeyguardManager)
                    ?.removeKeyguardLockedStateListener(keyguardLockedListener as KeyguardManager.KeyguardLockedStateListener)
            }
            keyguardLockedListener = null
        }
        displayListener?.let { dl ->
            runCatching { (getSystemService(DISPLAY_SERVICE) as? android.hardware.display.DisplayManager)?.unregisterDisplayListener(dl) }
        }
        displayListener = null
        alarmPlaybackCallback?.let { cb ->
            runCatching { (getSystemService(AUDIO_SERVICE) as? android.media.AudioManager)?.unregisterAudioPlaybackCallback(cb) }
        }
        alarmPlaybackCallback = null
        callThrough?.stop()
        callThrough = null
        LockPlayerPolicy.isDreaming = false
        LockPlayerPolicy.alarmAudioActive = false
        runCatching { bridge.holdLockPlayerLaunchOverlay(false) } // never leak the SAW overlay when the service dies
        session?.player?.let { memory.saveCursor(it) }
        if (::crossfader.isInitialized) crossfader.close()
        scope.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}

/**
 * Counts a play once a song has been listened to for half its length or four
 * minutes, whichever comes first (the Last.fm rule Hive's scrobbler uses).
 * Library songs are counted for History and Top 25; songs (library or
 * streamed, not radio or podcasts) are scrobbled.
 */
private class PlayCounter(
    private val recorder: PlayRecorder,
    private val scrobbler: com.local.hive.mobile.data.ScrobblerPort,
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val player: Player,
) : Player.Listener {
    private var currentKey: String? = null
    private var listen: com.local.hive.mobile.data.Listen? = null
    private var listenedMs = 0L
    private var resumedAt = 0L
    private var counted = false
    private var durationMs = 0L
    // History takes a song after a few seconds of listening, much sooner than a counted play.
    private var currentItem: androidx.media3.common.MediaItem? = null
    private var historyDone = false
    private var historyJob: kotlinx.coroutines.Job? = null

    private fun armHistory() {
        historyJob?.cancel()
        val item = currentItem ?: return
        if (historyDone || !player.isPlaying) return
        val heard = listenedMs + if (resumedAt > 0) System.currentTimeMillis() - resumedAt else 0
        historyJob = scope.launch {
            kotlinx.coroutines.delay((com.local.hive.mobile.data.HISTORY_MS - heard).coerceAtLeast(0))
            if (currentItem === item && player.isPlaying && !historyDone) { historyDone = true; recorder.history(item) }
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) {
            resumedAt = System.currentTimeMillis()
            player.duration.takeIf { it > 0 }?.let { durationMs = it }
        } else accumulate()
        check()
        armHistory()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_READY) takeLength()
    }

    // A song that follows straight on (gapless) never pauses or reloads, so its length is taken
    // as soon as the player knows it, or the play would never count.
    override fun onTracksChanged(tracks: androidx.media3.common.Tracks) = takeLength()
    override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = takeLength()

    private fun takeLength() {
        if (player.currentMediaItem?.mediaId != currentItem?.mediaId) return
        player.duration.takeIf { it > 0 }?.let { durationMs = it }
    }

    override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
        accumulate()
        check()
        // Android Auto lists songs as "<list>|<id>": the song is the id.
        currentKey = mediaItem?.mediaId?.substringAfterLast('|')
        currentItem = mediaItem
        historyDone = false
        val m = mediaItem?.mediaMetadata
        val key = currentKey
        // Radio and podcast episodes aren't songs to scrobble.
        listen = if (key == null || key.startsWith("radio:") || key.startsWith("pod:") || m?.title.isNullOrBlank() || m?.artist.isNullOrBlank()) null else com.local.hive.mobile.data.Listen(
            title = m!!.title.toString(), artist = m.artist.toString(), album = m.albumTitle?.toString().orEmpty(),
            durationMs = m.durationMs ?: 0, startedAt = System.currentTimeMillis(),
            service = when { key.startsWith("am:") -> "music.apple.com"; key.startsWith("sp:") -> "spotify.com"; else -> "" },
        )
        listen?.let { l -> scope.launch { scrobbler.nowPlaying(l) } }
        listenedMs = 0
        // Its length from the library straight away; the player's own replaces it once known.
        durationMs = mediaItem?.mediaMetadata?.durationMs?.takeIf { it > 0 } ?: 0
        counted = false
        resumedAt = if (player.isPlaying) System.currentTimeMillis() else 0
        takeLength()
        armHistory()
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        accumulate()
        check()
        if (player.isPlaying) resumedAt = System.currentTimeMillis()
    }

    private fun accumulate() {
        if (resumedAt > 0) listenedMs += System.currentTimeMillis() - resumedAt
        resumedAt = 0
    }

    private fun check() {
        val key = currentKey ?: return
        if (counted) return
        val duration = durationMs.takeIf { it > 0 } ?: return
        if (listenedMs >= minOf(duration / 2, 4 * 60_000L)) {
            counted = true
            // Library songs by their phone id; songs streamed from Hive on the PC by
            // their id there, so they count in Hive's Wrap too.
            key.toLongOrNull()?.let { recorder.record(it, listenedMs) }
                ?: key.takeIf { it.startsWith("pc:") }?.let { recorder.recordPc(it.removePrefix("pc:"), listenedMs) }
            // Previews (30 s) are not real listens.
            listen?.takeIf { duration > 45_000 }?.let { l -> scope.launch { scrobbler.scrobble(l.copy(durationMs = l.durationMs.takeIf { it > 0 } ?: duration)) } }
        }
    }
}

// PlayRecorder and HISTORY_MS now live in com.local.hive.mobile.data (the play-counting layer, in :core).

/** Android Auto back within this long is the same drive (a loose cable), not a new one. */
private const val DRIVE_GAP_MS = 10 * 60_000L
/** How long into a drive Hive takes the sound back from something that started on its own. */
private const val RECLAIM_MS = 60_000L

/** Hive's own skip button (see PlayerConnection.next): the player answers with what it really did. */
val HIVE_SKIP = androidx.media3.session.SessionCommand("hive.skip", android.os.Bundle.EMPTY)

/** Songs just added at the end of the queue to play next (see PlaybackService.placeNext). */
val HIVE_PLAY_NEXT = androidx.media3.session.SessionCommand("hive.playNext", android.os.Bundle.EMPTY)

/** Stereo balance for the Now Playing cover swipe: a float "value" in [-1, 1] (see PlayerConnection.setBalance). */
val HIVE_BALANCE = androidx.media3.session.SessionCommand("hive.balance", android.os.Bundle.EMPTY)

/** The playing song's notification channel (no icon badge). */
const val PLAYBACK_CHANNEL = "hive-playback"

/** Library songs the player has open now, so their files aren't rewritten under it. */
object OpenSongs { @Volatile var ids: Set<Long> = emptySet() }

/**
 * Whether the current queue was started from a search (the search bar or Favorites search) and so may
 * fill out when it runs dry. The mark rides on the queue's first item (see [EXTRA_FROM_SEARCH]); a chosen
 * album, EP, playlist or single song carries no mark and is left exactly as set.
 */
private fun queueFromSearch(player: Player): Boolean =
    player.mediaItemCount > 0 && player.getMediaItemAt(0).requestMetadata.extras?.getBoolean(EXTRA_FROM_SEARCH, false) == true
