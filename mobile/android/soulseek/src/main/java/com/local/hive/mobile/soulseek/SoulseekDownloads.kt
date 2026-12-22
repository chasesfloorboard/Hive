package com.local.hive.mobile.soulseek

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.local.hive.mobile.data.writeTextAtomic
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.TimeUnit

/** The Soulseek account Hive downloads with, and the format it prefers. Kept on this phone only. */
class SoulseekSettings(context: Context) {
    private val app = context.applicationContext
    private val prefs = context.getSharedPreferences("soulseek", Context.MODE_PRIVATE)
    var username: String
        get() = prefs.getString("username", "").orEmpty()
        set(v) = prefs.edit().putString("username", v.trim()).apply()
    var password: String
        get() = prefs.getString("password", "").orEmpty()
        set(v) = prefs.edit().putString("password", v).apply()
    var quality: Quality
        get() = runCatching { Quality.valueOf(prefs.getString("quality", null) ?: "") }.getOrDefault(Quality.Lossless)
        set(v) = prefs.edit().putString("quality", v.name).apply()
    /** The storage downloads go to: MediaStore's volume name (the phone, or an SD card's id). Unchosen: where most music is. */
    var volume: String
        get() = prefs.getString("volume", null) ?: mostMusic.first
        set(v) = prefs.edit().putString("volume", v).apply()
    /** The folder inside Music/ that downloads go to, as <folder>/<artist>/<album>; blank for Music itself. Unchosen: where most music is. */
    var folder: String
        get() = prefs.getString("folder", null) ?: mostMusic.second
        set(v) = prefs.edit().putString("folder", v.trim().trim('/')).apply()

    /** Until chosen, downloads join the music already on the phone (MusicHome), else Music/Hive Downloads on the phone. */
    private val mostMusic: Pair<String, String> by lazy {
        com.local.hive.mobile.data.MusicHome.find(app)?.let { it.volume to it.folder } ?: (MediaStore.VOLUME_EXTERNAL_PRIMARY to "Hive Downloads")
    }
    val configured get() = username.isNotBlank() && password.isNotBlank()

    /** Where downloads go, said plainly: "Music/My Music on the SD card". */
    fun where(context: Context): String {
        val volume = volumeNow(context)
        val storage = if (volume == MediaStore.VOLUME_EXTERNAL_PRIMARY) "the phone" else storages(context).firstOrNull { it.first == volume }?.second?.let { "the $it" } ?: "the SD card"
        return "${listOf("Music", folder).filter { it.isNotBlank() }.joinToString("/")} on $storage"
    }

    /** Where downloads go, for the storage that's there now (an SD card taken out falls back to the phone). */
    fun volumeNow(context: Context) = volume.takeIf { it in MediaStore.getExternalVolumeNames(context) } ?: MediaStore.VOLUME_EXTERNAL_PRIMARY

    companion object {
        /** The phone's storage and any SD card, as (volume, name). */
        fun storages(context: Context): List<Pair<String, String>> {
            val sm = context.getSystemService(android.os.storage.StorageManager::class.java)
            return MediaStore.getExternalVolumeNames(context).sortedBy { it != MediaStore.VOLUME_EXTERNAL_PRIMARY }.map { v ->
                val volume = runCatching { sm.getStorageVolume(MediaStore.Files.getContentUri(v)) }.getOrNull()
                v to if (v == MediaStore.VOLUME_EXTERNAL_PRIMARY) "Phone" else (volume?.getDescription(context)?.takeIf { it.isNotBlank() } ?: "SD card")
            }
        }
    }
}

/** An album or song to download: who and what, and the tracklist to match folders against. */
@Serializable data class SoulseekRequest(
    val artist: String,
    val album: String,
    val tracks: List<Track>,
    /** "album" or "track". */
    val kind: String = "album",
    /** Keep both copies: downloads and saves without skipping existing tracks in the library. */
    val keepBoth: Boolean = false,
    /** Stable per album (or per track for a single-track request), NOT a fresh UUID: re-requesting the same
     *  album after a dropped Soulseek connection (or a second tap) reuses the existing download job instead
     *  of adding a duplicate entry to the Downloads list. A track request also keys on the track title so
     *  two different tracks from one album don't collapse into each other. */
    val id: String = "slsk:$kind:${artist.trim().lowercase()}:${album.trim().lowercase()}" +
        (if (kind == "track") ":${tracks.firstOrNull()?.title?.trim()?.lowercase().orEmpty()}" else "") +
        (if (keepBoth) ":keepboth" else ""),
    /** Only a lossless copy will do: the song being replaced is already Hive's best lossy one. */
    val losslessOnly: Boolean = false,
    /** The tap of Download this came from (DownloadLog): one batch for a playlist's songs, an album, a single. */
    val batch: String = "",
    /** What that tap was, said plainly: "Favorites: 120 songs", "18 Months", "Losing It". */
    val batchLabel: String = "",
    /** When downloaded from a liked Apple Music/Spotify album, that favorite's key — so the liked
     *  streaming album turns into the local album in Favorites once the download lands. */
    val favoriteItemKey: String = "",
    /** Album-level artwork URL, so album downloads do not redundantly duplicate the artwork string across every track. */
    val artworkUrl: String = "",
) {
    /** [replaces]: the library song (a lossy download of Hive's) this download takes the place of. */
    @Serializable data class Track(
        val title: String,
        val durationMs: Long = 0,
        val replaces: Long? = null,
        // What the streaming service said, for the tags when the song comes from YouTube instead.
        val artist: String = "",
        val album: String = "",
        val year: String = "",
        val artworkUrl: String = "",
        val trackNumber: Int = 0,
    )
    val label get() = if (kind == "track") "${tracks.firstOrNull()?.title.orEmpty()} by $artist" else "$album by $artist"
}

/**
 * Whether a library track is a copy of a requested track ON THE SAME ALBUM: the album names match
 * (normalized), the request's artist is among the library track's artists, and the lengths match (within
 * 10 s, or the request's is unknown). The TITLE is matched by the caller. A copy of the song on a DIFFERENT
 * album (another release -- e.g. the track on JACKBOYS while downloading Heaven or Hell) is NOT a match, so
 * an album download always pulls that album's own copy of every track, even one you already own elsewhere.
 */
internal fun sameAlbumCopy(
    reqAlbum: String, reqArtists: Set<String>, reqDurationMs: Long,
    haveAlbum: String, haveArtist: String, haveAlbumArtist: String, haveDurationMs: Long,
): Boolean =
    com.local.hive.mobile.data.TrackMatcher.normalize(haveAlbum) == com.local.hive.mobile.data.TrackMatcher.normalize(reqAlbum) &&
        com.local.hive.mobile.data.TrackMatcher.artistParts(haveArtist.ifBlank { haveAlbumArtist }).any { it in reqArtists } &&
        (reqDurationMs <= 0L || kotlin.math.abs(haveDurationMs - reqDurationMs) <= 10_000L)

/**
 * Downloads an album (or song) from Soulseek in the background: logs in,
 * searches, picks the best folder (AlbumPicker), and fetches the songs one by
 * one into Music/<folder>/<artist>/<album> on the phone or SD card (Settings › Soulseek). If a peer stops answering,
 * the songs still missing come from the next best folder. Hive's library picks
 * the files up from the phone's music index; song sync sends them to the PC.
 * One download runs at a time; more wait their turn.
 */
class SoulseekWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val json = Json { ignoreUnknownKeys = true }
    private var title = ""
    private var line = ""
    private var done = 0
    private var total = 0

    private val downloads get() = (applicationContext as SoulseekHost).downloads

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID).orEmpty()
        val raw = inputData.getString(KEY).orEmpty()
        val request = runCatching {
            if (raw.isNotBlank()) json.decodeFromString(SoulseekRequest.serializer(), raw) else null
        }.getOrNull()
            ?: runCatching {
                if (id.isNotBlank()) {
                    val file = requestFile(applicationContext, id)
                    if (file.exists()) json.decodeFromString(SoulseekRequest.serializer(), file.readText()) else null
                } else null
            }.getOrNull()
            ?: runCatching {
                if (id.isNotBlank()) {
                    downloads.jobs.value.firstOrNull { it.id == id }?.request?.takeIf { it.isNotBlank() }?.let {
                        json.decodeFromString(SoulseekRequest.serializer(), it)
                    }
                } else null
            }.getOrNull()
            ?: return Result.success()
        // Cancelled while it waited its turn.
        if (downloads.isCancelled(request.id)) return Result.success()
        val settings = SoulseekSettings(applicationContext)
        runCatching { logFile()?.writeText("") }
        log("Download: ${request.label} (${request.tracks.size} songs, prefer ${settings.quality}, to ${settings.volumeNow(applicationContext)} Music/${settings.folder})")
        if (downloads.jobs.value.none { it.id == request.id }) downloads.add(jobFor(request))
        // A run that was stopped (Hive closed by the system) starts over on the songs not yet done.
        downloads.update(request.id) { j -> j.copy(state = "searching", message = "Searching Soulseek…", songs = j.songs.map { if (it.state == "done") it else DownloadSong(it.title) }) }
        // Songs the library already has a playable copy of ON THIS ALBUM aren't downloaded again. A copy of
        // the song from a DIFFERENT release still is -- every album keeps its own copy (a better copy meant
        // to replace one, [SoulseekRequest.Track.replaces], still is too).
        val have = alreadyHave(request)
        for (i in have) downloads.song(request.id, i) { it.copy(state = "done", percent = 100, from = "already in your library") }
        if (have.isNotEmpty()) log("Already in the library, not downloaded: " + have.joinToString { request.tracks[it].title })
        if (have.size == request.tracks.size) {
            // Everything requested is already in the library. Mark the job done QUIETLY -- no notification.
            // It used to post a "... is already in your library" notice, which re-fired every time the
            // resumer re-queued this finished request on an app restart: a repeated, pointless nag. With
            // all songs marked done (above) and the job marked done here, resumable() skips it, so it also
            // stops coming back.
            downloads.update(request.id) { it.copy(state = "done", message = "${request.label} is already in your library") }
            return Result.success()
        }
        if (!settings.configured) {
            // Not signed in to Soulseek: YouTube, as Hive on the PC does then.
            val got = fromYouTube(request, notDone(request))
            if (got > 0) newSongs(request)
            finishWithYouTube(request, got, "Sign in to Soulseek to download")
            return Result.success()
        }
        title = "Finding ${request.label}"
        line = "Searching Soulseek…"
        runCatching { setForeground(foreground()) }
        // Keep the CPU and Wi-Fi awake for the whole download: without these the Soulseek TCP connection
        // drops the moment the screen turns off (Wi-Fi sleeps / Doze), which is why a backgrounded album
        // stalled with "Lost the connection". Released in the finally below.
        val wakeLock = runCatching {
            (applicationContext.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "hive:soulseek")
                .apply { setReferenceCounted(false); acquire(60 * 60 * 1000L) }
        }.getOrNull()
        val wifiLock = runCatching {
            (applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager)
                .createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "hive:soulseek")
                .apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
        val client = SoulseekClient(settings.username, settings.password, log = ::log, rateLimitBytesPerSec = {
            // Slows right down while the user is searching or loading pages, then speeds back up.
            com.local.hive.mobile.data.BandwidthPolicy.effectiveBytesPerSec(
                com.local.hive.mobile.data.DownloadSpeedMode.Auto,
                com.local.hive.mobile.data.ForegroundNetwork.isBusy(),
                com.local.hive.mobile.data.BandwidthPolicy.estimatedDownstreamKbps(applicationContext),
            )
        })
        // Cancelled from the list: the connection closes, which stops the song coming in.
        val watcher = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default + com.local.hive.mobile.data.CrashLog.handler()).launch {
            downloads.jobs.first { list -> list.firstOrNull { it.id == request.id }?.cancelled == true }
            log("Cancelled")
            client.close()
        }
        try {
            client.login()
            val wanted = request.tracks.map { WantedTrack(it.title, it.durationMs) }
            val results = java.util.Collections.synchronizedList(mutableListOf<SearchResult>())
            var picks = emptyList<Pick>()
            for (query in queries(request)) {
                val token = client.search(query) { results += it }
                // Answers come in over several seconds; stop early once there's a good choice.
                for (i in 0 until 20) {
                    delay(1_000)
                    if (i >= 6) {
                        picks = synchronized(results) { AlbumPicker.candidates(request.artist, wanted, results.toList(), settings.quality, request.album) }
                        if (picks.count { it.freeSlot && it.files.size == wanted.size } >= 2) break
                    }
                }
                client.stopSearch(token)
                picks = synchronized(results) { AlbumPicker.candidates(request.artist, wanted, results.toList(), settings.quality, request.album) }
                if (request.losslessOnly) picks = picks.filter { it.format.startsWith("lossless") }
                log("\"$query\": ${results.size} peers answered, ${picks.size} folders fit; best: " + picks.take(3).joinToString { "${it.user} ${it.format} ${it.files.size}/${wanted.size} free=${it.freeSlot}" })
                if (picks.isNotEmpty()) break
            }
            // Only the few folders we'll actually try keep their peer connections; the rest stop using the link.
            client.retainPeers(picks.take(6).mapTo(HashSet()) { it.user })
            if (picks.isEmpty() && request.losslessOnly) { finish("Nobody on Soulseek is sharing a lossless copy of ${request.label} right now", request, "failed"); return Result.success() }
            if (picks.isEmpty()) {
                log("Not on Soulseek: trying YouTube")
                val got = fromYouTube(request, notDone(request))
                if (got > 0) newSongs(request)
                finishWithYouTube(request, got, "Couldn't find ${request.label} on Soulseek")
                return Result.success()
            }

            val already = downloads.jobs.value.firstOrNull { it.id == request.id }?.songs.orEmpty()
            val needed = wanted.indices.filter { already.getOrNull(it)?.state != "done" }.toMutableSet()
            done = wanted.size - needed.size
            downloads.update(request.id) { it.copy(state = "downloading", message = "From ${picks.first().user} · ${formatName(picks.first().format)}") }
            total = needed.size
            title = "Downloading ${request.label}"
            val temp = File(applicationContext.cacheDir, "soulseek").apply { mkdirs() }
            for (pick in picks.take(6)) {
                if (needed.isEmpty()) break
                var fromPeer = 0
                for (i in needed.sorted()) {
                    val file = pick.files[i] ?: continue
                    line = "${file.name} · from ${pick.user}"
                    runCatching { setForeground(foreground()) }
                    downloads.song(request.id, i) { it.copy(state = "downloading", percent = 0, from = pick.user) }
                    downloads.update(request.id) { it.copy(message = "From ${pick.user} · ${formatName(pick.format)}") }
                    // Named after this peer's copy of the file, so a try that drops part-way is continued, not restarted.
                    val part = File(temp, "${(pick.user + "\u0000" + file.path).hashCode().toUInt().toString(16)}-${file.size}.${file.extension}")
                    suspend fun attempt() = runCatching {
                        client.download(pick.user, file.path, part, startWithinMs = if (fromPeer == 0) FIRST_START_MS else NEXT_START_MS, expectedSize = file.size) { bytes, size ->
                            line = "${file.name} · ${percent(bytes, size)} · from ${pick.user}"
                            runCatching { setForegroundAsync(foreground(bytes, size)) }
                            if (size > 0) downloads.song(request.id, i) { it.copy(percent = (bytes * 100 / size).toInt()) }
                        }
                    }
                    var got = attempt()
                    // The peer stopped mid-file: ask once more and carry on from the bytes already here.
                    if (got.isFailure && got.exceptionOrNull() !is kotlinx.coroutines.CancellationException && client.ended == null && part.length() in 1 until file.size) {
                        log("${file.name} from ${pick.user} stopped at ${part.length()} of ${file.size} bytes; resuming")
                        got = attempt()
                    }
                    (got.exceptionOrNull() as? kotlinx.coroutines.CancellationException)?.let { part.delete(); throw it }
                    if (got.isFailure) {
                        log("${file.name} from ${pick.user} failed: ${got.exceptionOrNull()?.message}")
                        part.delete()
                        downloads.song(request.id, i) { it.copy(state = "waiting", percent = 0, from = "") }
                        client.ended?.let { throw SoulseekException(it) }
                        break
                    }
                    log("Got ${file.name} from ${pick.user}")
                    // A song that can't be saved is missed on its own; the rest of the album carries on.
                    val saved = runCatching { save(part, request, file, settings, trackIndex = i) }
                    part.delete()
                    if (saved.isFailure) {
                        log("Couldn't save ${file.name}: ${saved.exceptionOrNull()?.message}")
                        downloads.song(request.id, i) { it.copy(state = "waiting", percent = 0, from = "") }
                        continue
                    }
                    request.tracks[i].replaces?.let { old -> takeOver(old, saved.getOrThrow(), request) }
                    downloads.song(request.id, i) { it.copy(state = "done", percent = 100) }
                    fromPeer++
                    needed -= i
                    done++
                }
            }
            val viaYouTube = fromYouTube(request, needed)
            done += viaYouTube
            needed.retainAll(notDone(request).toSet())
            val missing = needed.size
            for (i in needed) downloads.song(request.id, i) { it.copy(state = "missing", percent = 0) }
            finish(when {
                missing == 0 && viaYouTube > 0 -> "Downloaded ${request.label} (${if (viaYouTube == done) "from YouTube" else "$viaYouTube from YouTube"})"
                missing == 0 -> "Downloaded ${request.label}"
                done == 0 -> "Couldn't download ${request.label}: nobody sharing it answered"
                else -> "Downloaded $done of $total songs of ${request.label}"
            }, request, when { missing == 0 -> "done"; done == 0 -> "failed"; else -> "partial" }, offerSeeker = missing > 0,
                // One song missing: look for that song; more: the album.
                seekerQuery = needed.singleOrNull()?.let { com.local.hive.mobile.stream.Seeker.albumQuery(request.artist, request.tracks[it].title) })
            if (done > 0) newSongs(request)
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Stopped by Android (it runs again later, keeping the songs already in): not a failure.
            log("Paused: $e")
            downloads.update(request.id) { j -> j.copy(state = "queued", message = "Waiting", songs = j.songs.map { if (it.state == "downloading") it.copy(state = "waiting", percent = 0) else it }) }
            throw e
        } catch (e: Exception) {
            if (downloads.isCancelled(request.id)) { if (done > 0) newSongs(request); return Result.success() }
            log("Stopped: $e")
            val viaYouTube = runCatching { fromYouTube(request, notDone(request)) }.getOrDefault(0)
            if (viaYouTube > 0) { newSongs(request); if (notDone(request).isEmpty()) { finishWithYouTube(request, viaYouTube, ""); return Result.success() } }
            // A dropped connection (screen off / Wi-Fi sleep / a server hiccup) with songs still to go: ask
            // WorkManager to re-run us when the network is back (the CONNECTED constraint gates it) so the
            // album finishes itself after the phone is reopened, resuming the not-yet-done songs from their
            // part files — instead of giving up. Capped so a genuinely-unreachable Soulseek eventually stops.
            val transient = e is SoulseekException || e is java.io.IOException
            if (transient && notDone(request).isNotEmpty() && runAttemptCount < 12) {
                log("Lost the connection — will retry (attempt ${runAttemptCount + 1})")
                downloads.update(request.id) { j -> j.copy(state = "queued", message = "Lost the connection — will finish when you're back online",
                    songs = j.songs.map { if (it.state == "done") it else it.copy(state = "waiting", percent = 0) }) }
                if (done > 0) newSongs(request)
                return Result.retry()
            }
            downloads.update(request.id) { j -> j.copy(songs = j.songs.map { if (it.state == "done") it else it.copy(state = "missing", percent = 0) }) }
            finish("Soulseek: ${e.message ?: "download failed"}", request, if (done > 0) "partial" else "failed", offerSeeker = true)
            if (done > 0) newSongs(request)
        } finally {
            runCatching { wifiLock?.release() }
            runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
            watcher.cancel()
            client.close()
            File(applicationContext.cacheDir, "soulseek").listFiles()?.forEach { if (downloads.isCancelled(request.id)) it.delete() }
        }
        return Result.success()
    }

    /**
     * The requested songs the library already has a playable copy of ON THE SAME ALBUM: same album, same
     * title, the artist among its artists, a real length (Android could read it), and the same length give
     * or take 10 s. A copy of the song on a DIFFERENT album (another release) does NOT count -- an album
     * download always pulls that album's own copy of every track, even one you already have elsewhere.
     */
    private suspend fun alreadyHave(request: SoulseekRequest): Set<Int> {
        if (request.keepBoth) return emptySet()
        val library = runCatching { (applicationContext as SoulseekHost).dao.allTracks() }.getOrDefault(emptyList())
        val artists = com.local.hive.mobile.data.TrackMatcher.artistParts(request.artist)
        val byTitle = library.filter { it.durationMs > 0 && it.sizeBytes > 0 }.groupBy { com.local.hive.mobile.data.TrackMatcher.normalize(it.title) }
        return request.tracks.indices.filterTo(HashSet()) { i ->
            val t = request.tracks[i]
            t.replaces == null && byTitle[com.local.hive.mobile.data.TrackMatcher.normalize(t.title)].orEmpty().any { have ->
                sameAlbumCopy(request.album, artists, t.durationMs, have.album, have.artist, have.albumArtist, have.durationMs)
            }
        }
    }

    /** The songs of [request] not yet in. */
    private fun notDone(request: SoulseekRequest): List<Int> {
        val songs = downloads.jobs.value.firstOrNull { it.id == request.id }?.songs.orEmpty()
        return request.tracks.indices.filter { songs.getOrNull(it)?.state != "done" }
    }

    /**
     * Songs Soulseek couldn't give, from YouTube instead ([YouTubeFallback]),
     * tagged from the streaming service. Never for a lossless replacement: a
     * YouTube copy is no better than the song it would replace. Returns how many came.
     */
    private suspend fun fromYouTube(request: SoulseekRequest, indices: Collection<Int>): Int {
        if (request.losslessOnly || downloads.isCancelled(request.id)) return 0
        val todo = indices.filter { request.tracks[it].replaces == null }.sorted()
        if (todo.isEmpty()) return 0
        val settings = SoulseekSettings(applicationContext)
        val temp = File(applicationContext.cacheDir, "youtube").apply { mkdirs() }
        downloads.update(request.id) { it.copy(state = "downloading", message = "Not on Soulseek, getting it from YouTube") }
        title = "Downloading ${request.label}"
        var got = 0
        for (i in todo) {
            if (downloads.isCancelled(request.id)) break
            val t = request.tracks[i]
            downloads.song(request.id, i) { it.copy(state = "downloading", percent = 0, from = "YouTube") }
            line = "${t.title} · from YouTube"
            runCatching { setForeground(foreground()) }
            val result = runCatching {
                val trackToFetch = if (t.artworkUrl.isBlank() && request.artworkUrl.isNotBlank()) t.copy(artworkUrl = request.artworkUrl) else t
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    YouTubeFallback.fetch(applicationContext, request.artist, request.album, trackToFetch, temp) { bytes, size ->
                        if (size > 0) downloads.song(request.id, i) { it.copy(percent = (bytes * 100 / size).toInt()) }
                    }
                }
            }
            (result.exceptionOrNull() as? kotlinx.coroutines.CancellationException)?.let { throw it }
            val file = result.getOrElse {
                log("${t.title} from YouTube failed: ${it.message}")
                downloads.song(request.id, i) { s -> s.copy(state = "waiting", percent = 0, from = "") }
                continue
            }
            if (downloads.isCancelled(request.id)) { file.delete(); break }
            val trackPrefix = if (request.kind == "album" && t.trackNumber > 0) "%02d ".format(t.trackNumber) else ""
            val saved = runCatching { save(file, request, "$trackPrefix${t.artist.ifBlank { request.artist }} - ${t.title}.m4a", "m4a", settings) }
            file.delete()
            if (saved.isFailure) {
                log("Couldn't save ${t.title}: ${saved.exceptionOrNull()?.message}")
                downloads.song(request.id, i) { s -> s.copy(state = "waiting", percent = 0, from = "") }
                continue
            }
            log("Got ${t.title} from YouTube")
            downloads.song(request.id, i) { s -> s.copy(state = "done", percent = 100, from = "YouTube") }
            got++
        }
        return got
    }

    /** The outcome once YouTube has had its turn at the songs Soulseek didn't have ([failure]: why Soulseek couldn't). */
    private fun finishWithYouTube(request: SoulseekRequest, viaYouTube: Int, failure: String) {
        val missing = notDone(request)
        for (i in missing) downloads.song(request.id, i) { it.copy(state = "missing", percent = 0) }
        when {
            missing.isEmpty() -> finish("Downloaded ${request.label}${if (viaYouTube > 0) " from YouTube" else ""}", request, "done")
            viaYouTube > 0 -> finish("Downloaded ${request.tracks.size - missing.size} of ${request.tracks.size} songs of ${request.label}", request, "partial", offerSeeker = true,
                seekerQuery = missing.singleOrNull()?.let { com.local.hive.mobile.stream.Seeker.albumQuery(request.artist, request.tracks[it].title) })
            else -> finish(failure.ifBlank { "Couldn't download ${request.label}" }, request, "failed", offerSeeker = true)
        }
    }

    /** "Artist Album", then the album alone (some folders leave the artist out). */
    private fun queries(r: SoulseekRequest): List<String> {
        val first = com.local.hive.mobile.stream.Seeker.albumQuery(r.artist, if (r.kind == "track") r.tracks.firstOrNull()?.title.orEmpty() else r.album)
        val alone = com.local.hive.mobile.stream.Seeker.albumQuery("", if (r.kind == "track") r.tracks.firstOrNull()?.title.orEmpty() else r.album)
        return listOf(first, alone).distinct().filter { it.length >= 3 }
    }

    /**
     * The new songs into the library now, then song sync: it takes them to
     * Hive on the PC as soon as the phone is on Wi-Fi and the PC is reachable.
     */
    private suspend fun newSongs(request: SoulseekRequest) {
        val app = applicationContext as SoulseekHost
        runCatching { app.rescan.rescanLibrary() }
        val reqYear = request.tracks.firstNotNullOfOrNull { it.year.trim().toIntOrNull()?.takeIf { y -> y > 0 } }
        if (reqYear != null) {
            runCatching {
                val library = app.dao.allTracks()
                val artists = com.local.hive.mobile.data.TrackMatcher.artistParts(request.artist)
                val titles = request.tracks.mapTo(HashSet()) { com.local.hive.mobile.data.TrackMatcher.normalize(it.title) }
                val landed = library.filter { t ->
                    com.local.hive.mobile.data.TrackMatcher.normalize(t.title) in titles &&
                        com.local.hive.mobile.data.TrackMatcher.artistParts(t.artist.ifBlank { t.albumArtist }).any { it in artists }
                }
                val albumId = landed.groupingBy { it.albumId }.eachCount().maxByOrNull { it.value }?.key
                if (albumId != null) app.dao.setAlbumYear(albumId, reqYear)
            }
        }
        if (app.linkStore.songSync) com.local.hive.mobile.link.SongSync.schedule(applicationContext, now = true)
        runCatching { convertLikedAlbumToLocal(request, app) }
    }

    /**
     * A liked Apple Music/Spotify album, once downloaded, becomes the local album in Favorites — so the
     * streaming tile and the local album aren't both shown. Only fires when that album was actually
     * liked (its FavoriteItem still exists), so a download that was never favorited stays un-favorited.
     */
    private suspend fun convertLikedAlbumToLocal(request: SoulseekRequest, app: SoulseekHost) {
        if (request.kind != "album" || request.favoriteItemKey.isBlank()) return
        val dao = app.dao
        if (dao.favoriteItemsOnce().none { it.key == request.favoriteItemKey }) return
        // Find where the download landed: match the request's tracks to library songs, take their
        // majority albumId, then key the favorite the way AlbumSummary does (album name + the album
        // artist if any, else the artist) so the tile resolves to the local album even when the
        // streaming name differed (edition suffixes, featured artists).
        val library = runCatching { dao.allTracks() }.getOrDefault(emptyList())
        val artists = com.local.hive.mobile.data.TrackMatcher.artistParts(request.artist)
        val titles = request.tracks.mapTo(HashSet()) { com.local.hive.mobile.data.TrackMatcher.normalize(it.title) }
        val landed = library.filter { t ->
            com.local.hive.mobile.data.TrackMatcher.normalize(t.title) in titles &&
                com.local.hive.mobile.data.TrackMatcher.artistParts(t.artist.ifBlank { t.albumArtist }).any { it in artists }
        }
        val albumId = landed.groupingBy { it.albumId }.eachCount().maxByOrNull { it.value }?.key ?: return
        val tracks = library.filter { it.albumId == albumId }
        val name = tracks.mapNotNull { it.album.ifBlank { null } }.maxOrNull() ?: request.album
        val albumArtist = tracks.mapNotNull { it.albumArtist.ifBlank { null } }.maxOrNull()
        val artist = albumArtist ?: tracks.mapNotNull { it.artist.ifBlank { null } }.maxOrNull() ?: request.artist
        if (name.isBlank() || artist.isBlank()) return
        dao.upsertFavoriteAlbum(com.local.hive.mobile.data.FavoriteAlbum(
            com.local.hive.mobile.data.FavoriteAlbum.keyOf(name, artist), name, artist, System.currentTimeMillis()))
        dao.deleteFavoriteItem(request.favoriteItemKey)
    }

    private fun formatName(format: String) = when (format) {
        "lossless" -> "FLAC"; "lossless-hi" -> "FLAC 24-bit"; "mp3-320" -> "MP3 320"; "mp3-v0" -> "MP3 V0"; "mp3-256" -> "MP3 256"; "aac" -> "AAC"; else -> format.uppercase()
    }

    private fun jobFor(r: SoulseekRequest) = DownloadJob(r.id, r.artist, r.album, r.label, r.tracks.map { DownloadSong(it.title) }, message = "Waiting", request = Json.encodeToString(SoulseekRequest.serializer(), r))

    private val coverCache = HashMap<String, ByteArray>()

    /** Into Music/<folder>/<artist>/<album>/ on the chosen storage, through MediaStore, where the library (and song sync) find it. */
    private fun save(part: File, request: SoulseekRequest, file: SharedFile, settings: SoulseekSettings, trackIndex: Int = -1): android.net.Uri =
        save(part, request, file.name, file.extension, settings, trackIndex)

    private fun save(part: File, request: SoulseekRequest, name: String, extension: String, settings: SoulseekSettings, trackIndex: Int = -1): android.net.Uri {
        fun safe(s: String) = s.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().trimEnd('.').ifBlank { "Unknown" }.take(80)
        val base = settings.folder.split('/').filter { it.isNotBlank() }.joinToString("/") { safe(it) }
        val folder = listOf("Music", base, safe(request.artist), safe(if (request.kind == "track") "Singles" else request.album)).filter { it.isNotBlank() }.joinToString("/", postfix = "/")
        val mime = when (extension) { "flac" -> "audio/flac"; "mp3" -> "audio/mpeg"; "m4a", "aac", "alac" -> "audio/mp4"; "ogg" -> "audio/ogg"; "opus" -> "audio/opus"; "wav" -> "audio/wav"; else -> "audio/*" }
        val resolver = applicationContext.contentResolver
        val reqYear = request.tracks.firstNotNullOfOrNull { it.year.trim().toIntOrNull()?.takeIf { y -> y > 0 } }
        if (!AudioSecurity.isAuthenticAudio(part, extension)) {
            runCatching { part.delete() }
            throw SoulseekException("Downloaded file $name is not a valid audio container ($extension)")
        }
        val reqTrack = request.tracks.getOrNull(trackIndex)
        val artUrl = reqTrack?.artworkUrl?.ifBlank { null } ?: request.artworkUrl.ifBlank { null }
        val coverBytes = if (artUrl != null && artUrl.startsWith("https://")) {
            coverCache[artUrl] ?: runCatching { YouTubeFallback.image(artUrl) }.getOrNull()?.also { coverCache[artUrl] = it }
        } else null
        if (artUrl != null && coverBytes == null) log("Couldn't fetch the album cover for $name; keeping the file's own")
        // Tag it as the album the user picked off Apple Music / Spotify (its recording is duration-matched),
        // strip the uploader's Love/rating, and give it that album's cover — all in one write. Authoritative:
        // the chosen release wins over whatever the uploader had tagged.
        YouTubeFallback.cleanAndTagDownload(
            file = part,
            title = reqTrack?.title.orEmpty(),
            artist = reqTrack?.artist?.ifBlank { null } ?: request.artist,
            album = reqTrack?.album?.ifBlank { null } ?: request.album,
            albumArtist = request.artist,
            year = reqTrack?.year?.ifBlank { null } ?: reqYear?.toString().orEmpty(),
            trackNumber = reqTrack?.trackNumber ?: 0,
            cover = coverBytes,
            authoritative = true,
            onError = { log("Couldn't tag $name: ${it.message ?: it}") },
        )
        // Confirm the tags actually took on this device: a silent tag-library failure would leave the
        // uploader's album, cover and Love. If the chosen album didn't stick, the log says so.
        if (reqTrack != null) runCatching {
            val back = org.jaudiotagger.audio.AudioFileIO.read(part).tag
            val wantAlbum = reqTrack.album.ifBlank { request.album }.trim()
            val gotAlbum = back?.getFirst(org.jaudiotagger.tag.FieldKey.ALBUM)?.trim().orEmpty()
            if (wantAlbum.isNotBlank() && !gotAlbum.equals(wantAlbum, ignoreCase = true))
                log("Tag check: $name still reads album [$gotAlbum], wanted [$wantAlbum]")
            else if (com.local.hive.mobile.data.LoveTag.read(back))
                log("Tag check: $name kept a previous owner's Love")
        }
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, safe(name.substringBeforeLast('.')).take(120) + "." + extension)
            put(MediaStore.Audio.Media.MIME_TYPE, mime)
            put(MediaStore.Audio.Media.RELATIVE_PATH, folder)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
            if (reqYear != null) put(MediaStore.Audio.Media.YEAR, reqYear)
        }
        val uri = resolver.insert(MediaStore.Audio.Media.getContentUri(settings.volumeNow(applicationContext)), values) ?: throw SoulseekException("Couldn't save $name")
        try {
            resolver.openOutputStream(uri)!!.use { out -> part.inputStream().use { it.copyTo(out) } }
            // Clear IS_PENDING AND rescan from disk: on some devices the clear alone leaves the item stuck
            // pending and invisible to the library though its bytes are on disk. See MediaStorePending.
            com.local.hive.mobile.data.MediaStorePending.finalize(applicationContext, uri)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        // The permanent record of what Soulseek saved, so a wrong download can be undone exactly.
        DownloadLog(applicationContext).add(DownloadLog.Entry(
            batch = request.batch.ifBlank { request.id },
            batchLabel = request.batchLabel.ifBlank { request.label },
            kind = request.kind,
            artist = reqTrack?.artist?.ifBlank { null } ?: request.artist,
            album = reqTrack?.album?.ifBlank { null } ?: request.album,
            title = reqTrack?.title?.ifBlank { null } ?: name.substringBeforeLast('.'),
            uri = uri.toString(),
            path = folder + safe(name.substringBeforeLast('.')).take(120) + "." + extension,
            at = System.currentTimeMillis(),
        ))
        return uri
    }

    /**
     * The new copy takes the old one's place: its Favorites date and its playlist slots. Then the
     * old file is deleted (Hive saved it, so Android lets Hive delete it), and song sync sends its
     * copy on the PC to the PC's Trash.
     */
    private suspend fun takeOver(oldId: Long, newUri: android.net.Uri, request: SoulseekRequest) {
        val app = applicationContext as SoulseekHost
        val dao = app.dao
        val newId = android.content.ContentUris.parseId(newUri)
        val old = dao.allTracks().firstOrNull { it.id == oldId }
        dao.love(oldId)?.let { dao.upsertLove(listOf(it.copy(trackId = newId, pending = true))) }
        dao.moveTrackInPlaylists(oldId, newId)
        val gone = runCatching {
            applicationContext.contentResolver.delete(android.content.ContentUris.withAppendedId(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), oldId), null, null) > 0
        }.getOrElse { log("Couldn't delete the old copy: $it"); false }
        log(if (gone) "Replaced ${old?.fileName ?: oldId}" else "Kept the old copy of ${old?.fileName ?: oldId}")
        if (gone && old != null) app.linkStore.replacedSongs = app.linkStore.replacedSongs +
            com.local.hive.mobile.link.SongPlanner.replaceLedgerEntry(old.title, old.artist, old.albumArtist, old.durationMs, old.album)
    }

    /** Kept in logcat (tag HiveSoulseek) and download-log.txt, for when a download doesn't go as planned. */
    private fun log(line: String) {
        android.util.Log.i("HiveSoulseek", line)
        runCatching { logFile()?.appendText("${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())} $line\n") }
    }

    /** The latest download's log (download-log.txt, readable over USB); each download starts it afresh. */
    private fun logFile() = applicationContext.getExternalFilesDir(null)?.let { File(it, "download-log.txt") }

    private fun percent(bytes: Long, size: Long) = if (size > 0) "${bytes * 100 / size}%" else ""

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground()

    private fun channel(): NotificationManager {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Albums and songs downloading from Soulseek"
                setShowBadge(false)
            })
        }
        return nm
    }

    private fun foreground(bytes: Long = 0, size: Long = 0): ForegroundInfo {
        channel()
        val progress = if (total > 0) ((done + if (size > 0) bytes.toDouble() / size else 0.0) * 1000 / total).toInt() else 0
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(com.local.hive.mobile.core.R.drawable.ic_stat_hive)
            .setContentTitle(if (total > 0) "$title · ${done + 1} of $total" else title)
            .setContentText(line)
            .setProgress(1000, progress, total == 0)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ForegroundInfo(PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(PROGRESS_ID, notification)
    }

    /** The outcome, as its own notification; when songs are missing, a tap opens Seeker's search to pick them by hand. */
    private fun finish(message: String, request: SoulseekRequest, state: String, offerSeeker: Boolean = false, seekerQuery: String? = null) {
        runCatching { requestFile(applicationContext, request.id).delete() }
        if (downloads.isCancelled(request.id)) return
        downloads.update(request.id) { it.copy(state = state, message = message) }
        val nm = channel()
        val ctx = applicationContext
        val query = seekerQuery ?: com.local.hive.mobile.stream.Seeker.albumQuery(request.artist, if (request.kind == "track") request.tracks.firstOrNull()?.title.orEmpty() else request.album)
        // Not found here: Seeker opens on it, to pick by hand. Android lets Hive open it from the
        // background with "Display over other apps" (the lock player's permission); else the notification does.
        if (offerSeeker) com.local.hive.mobile.stream.Seeker.search(ctx, query)
        val seeker = if (offerSeeker && com.local.hive.mobile.stream.Seeker.installed(ctx)) PendingIntent.getActivity(
            ctx, request.id.hashCode(),
            Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(com.local.hive.mobile.stream.Seeker.PACKAGE)
                .putExtra(Intent.EXTRA_SUBJECT, "$query - SoundCloud").putExtra(Intent.EXTRA_TEXT, query).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ) else null
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(com.local.hive.mobile.core.R.drawable.ic_stat_hive)
            .setContentTitle(message)
            .setContentText(if (seeker != null) "Tap to look for it in Seeker" else "In ${SoulseekSettings(ctx).where(ctx)}; song sync takes it to Hive on Wi-Fi")
            .setAutoCancel(true)
            .apply { if (seeker != null) setContentIntent(seeker) }
            .build()
        runCatching { nm.notify(request.id.hashCode(), n) }
    }

    companion object {
        private const val KEY = "request"
        private const val KEY_ID = "request_id"
        private const val CHANNEL = "hive-downloads-2"
        // Not 4712-4713: song sync's.
        private const val PROGRESS_ID = 4720
        /** How long a peer that hasn't sent anything yet may take to start: past this, the next folder is tried. */
        private const val FIRST_START_MS = 40_000L
        /** Once a peer is sending the album, its later songs may wait in its queue longer. */
        private const val NEXT_START_MS = 300_000L

        fun requestFile(context: Context, id: String): File {
            val dir = File(context.filesDir, "soulseek_requests").apply { if (!exists()) mkdirs() }
            val safe = id.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            return File(dir, "$safe.json")
        }

        /** Queues [request] behind any download already running (or replaces any stalled work if [replace] is true). */
        fun enqueue(context: Context, request: SoulseekRequest, replace: Boolean = false) {
            val downloads = (context.applicationContext as SoulseekHost).downloads
            val serialized = Json.encodeToString(SoulseekRequest.serializer(), request)
            if (downloads.jobs.value.none { it.id == request.id }) {
                downloads.add(
                    DownloadJob(request.id, request.artist, request.album, request.label, request.tracks.map { DownloadSong(it.title) }, message = "Waiting",
                        request = serialized))
            } else {
                downloads.update(request.id) { j ->
                    j.copy(
                        state = "queued",
                        message = "Waiting",
                        cancelled = false,
                        request = serialized,
                        songs = j.songs.map { if (it.state == "done") it else it.copy(state = "waiting", percent = 0) }
                    )
                }
            }
            // Persist the full request to a dedicated file so arbitrary-length album tracklists never exceed
            // WorkManager's strict 10KB (10240 bytes) inputData serialization limit.
            runCatching { requestFile(context, request.id).writeTextAtomic(serialized) }

            val dataBuilder = Data.Builder().putString(KEY_ID, request.id)
            // Only embed directly in inputData if safely within WorkManager's 10KB ceiling (<= 8KB)
            if (serialized.length <= 8000) {
                dataBuilder.putString(KEY, serialized)
            }
            val work = OneTimeWorkRequestBuilder<SoulseekWorker>()
                .setInputData(dataBuilder.build())
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
                .build()
            val policy = if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE
            WorkManager.getInstance(context).enqueueUniqueWork("soulseek", policy, work)
        }

        /**
         * Re-runs [id] immediately, replacing any pending retry backoff or stalled work.
         */
        fun retry(context: Context, id: String) {
            val downloads = (context.applicationContext as SoulseekHost).downloads
            val job = downloads.jobs.value.firstOrNull { it.id == id } ?: return
            val request = job.request.takeIf { it.isNotBlank() }
                ?.let { runCatching { Json.decodeFromString(SoulseekRequest.serializer(), it) }.getOrNull() }
                ?: SoulseekRequest(
                    artist = job.artist,
                    album = job.album,
                    tracks = job.songs.map { SoulseekRequest.Track(it.title) },
                    kind = if (job.songs.size <= 1) "track" else "album",
                )
            enqueue(context, request, replace = true)
        }

        /**
         * Re-queues every download that isn't finished (interrupted, failed, or still partway) so Hive
         * resumes them on its own after a restart/reboot — the user never has to re-find and re-download
         * the album. WorkManager already restarts work that was mid-flight; this also recovers downloads
         * whose worker had ended (e.g. a failed one). Each re-queued request keeps its stable id, so it
         * reuses the existing download entry and skips the songs already on disk.
         */
        fun resumeUnfinished(context: Context) {
            val downloads = (context.applicationContext as SoulseekHost).downloads
            val items = resumable(downloads.jobs.value)
            items.forEachIndexed { index, (staleId, request) ->
                // A reconstructed legacy job has a stable id that won't match its old random one, so enqueue
                // adds a fresh entry rather than updating it. Retire the stale entry so it doesn't keep
                // respawning the download on every launch; the fresh entry now carries the request and
                // resumes itself in place.
                if (staleId != null) downloads.cancel(staleId)
                enqueue(context, request, replace = (index == 0))
            }
        }

        /**
         * The downloads to resume (from the saved list), each paired with the id of a stale legacy entry to
         * retire first (null when none). A job saved by a newer build carries its full request; one from an
         * older build (before the request was stored) is reconstructed from what the job itself remembers, so
         * even those resume and the user never has to go re-find the album. (The reconstruction can't recover
         * per-track durations/replaces or losslessOnly — fine for a resume: the worker still matches by title
         * and skips songs already on disk.) Pure, so it is unit-tested without WorkManager/Context.
         */
        fun resumable(jobs: List<DownloadJob>): List<Pair<String?, SoulseekRequest>> = jobs.mapNotNull { job ->
            if (job.cancelled || job.state == "done") return@mapNotNull null
            if (job.songs.isNotEmpty() && job.songs.all { it.state == "done" }) return@mapNotNull null
            val request = job.request.takeIf { it.isNotBlank() }
                ?.let { runCatching { Json.decodeFromString(SoulseekRequest.serializer(), it) }.getOrNull() }
                ?: SoulseekRequest(
                    artist = job.artist,
                    album = job.album,
                    tracks = job.songs.map { SoulseekRequest.Track(it.title) },
                    kind = if (job.songs.size <= 1) "track" else "album",
                )
            val staleId = if (job.request.isBlank() && job.id != request.id) job.id else null
            staleId to request
        }
    }
}
