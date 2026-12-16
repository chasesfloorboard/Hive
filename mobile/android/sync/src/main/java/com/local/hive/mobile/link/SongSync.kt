package com.local.hive.mobile.link
import com.local.hive.mobile.data.TrackMatcher
import com.local.hive.mobile.data.LinkStore

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.local.hive.mobile.data.MusicHome
import com.local.hive.mobile.data.LibraryDao
import com.local.hive.mobile.data.SyncedSong
import com.local.hive.mobile.data.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** What song sync would copy: PC songs this phone lacks, and phone songs Hive lacks. */
data class SongPlan(
    val toPhone: List<PcTrack>,
    val toPc: List<Track>,
    /** Ledger keys of songs on both sides right now. */
    val onBoth: Set<String>,
    /** Each PC song's ledger key, and each phone song's. */
    val pcKeys: Map<String, String> = emptyMap(),
    val phoneKeys: Map<Long, String> = emptyMap(),
    /** For each phone song to send: how many copies of it Hive holds for the phone's other files. */
    val pcCopies: Map<Long, Int> = emptyMap(),
    /** Songs on both sides before that are gone from one now: still on this phone, deleted on the PC... */
    val goneFromPc: List<Track> = emptyList(),
    /** ...and still on the PC, deleted on this phone. */
    val goneFromPhone: List<PcTrack> = emptyList(),
    /** Ledger keys of the gone songs whose copy may be deleted too without losing music (see [SongPlanner.plan]). */
    val deletable: Set<String> = emptySet(),
) {
    val bytesToPhone: Long get() = toPhone.sumOf { it.size }
    val bytesToPc: Long get() = toPc.sumOf { it.sizeBytes }
}

/**
 * Song sync's decisions, kept free of Android so they can be tested.
 *
 * The phone and the PC are kept one to one, file for file: each phone file is
 * paired with at most one PC file that is the same song ([TrackMatcher]: tags,
 * not files, as the phone keeps m4a where Hive keeps mp3), closest in length
 * first. Every file left without a partner is copied to the other side, so a
 * single and its album version, a remaster, or a song kept twice, are kept
 * twice on both. A file that has been on both before (the ledger) was deleted
 * on the side that lacks it, and stays deleted.
 */
object SongPlanner {
    /** A song as one side tags it, without its length (see [versionKey] for ledger keys). */
    fun keyOf(title: String, artist: String, albumArtist: String): String =
        TrackMatcher.normalize(title) + "|" + TrackMatcher.artistParts(albumArtist.ifBlank { artist }).sorted().joinToString(",")

    /** How far apart two readings of one file's length can be (decoders differ by a few frames). */
    private const val EXACT_COPY_MS = 2_000L

    /** One version of a song: its key and length in whole seconds. */
    fun versionKey(title: String, artist: String, albumArtist: String, durationMs: Long): String =
        keyOf(title, artist, albumArtist) + "|" + (durationMs + 500) / 1000

    /** Separates the version key from the replaced copy's album in a replace-ledger entry. It cannot occur
     *  in a tag, so an entry WITHOUT it is a legacy (pre-album) entry whose album is unknown. */
    private const val ALBUM_SEP = '\u0001'

    /** A replace-ledger entry: a song's version key plus the album the replaced copy came from. Carrying the
     *  album lets a replace retire ONLY that release's copy on the PC, never a same-titled copy on another
     *  album (e.g. HAD ENOUGH on JACKBOYS must not be trashed when replacing the Heaven or Hell copy). */
    fun replaceLedgerEntry(title: String, artist: String, albumArtist: String, durationMs: Long, album: String): String =
        versionKey(title, artist, albumArtist, durationMs) + ALBUM_SEP + TrackMatcher.normalize(album)

    /** The version key of a ledger entry (a legacy entry is itself the version key). */
    fun ledgerVersionKey(entry: String): String = entry.substringBefore(ALBUM_SEP)

    /** The replaced copy's normalized album, or null for a legacy entry that recorded none. */
    fun ledgerAlbum(entry: String): String? = if (entry.indexOf(ALBUM_SEP) >= 0) entry.substringAfter(ALBUM_SEP) else null

    /** Game mod audio (Elden Ring, the Nurse Harrow mod) that landed among the music: not music. */
    private val NOT_MUSIC = Regex("elden\\s*ring|nurse\\s*harrow", RegexOption.IGNORE_CASE)
    fun isNotMusic(vararg fields: String): Boolean = fields.any { NOT_MUSIC.containsMatchIn(it) }

    /** Two files of one side that are the same song: an exact copy, or the same title and artist and length. */
    private fun sameSong(sizeA: Long, sizeB: Long, a: Triple<String, String, Long>, b: Triple<String, String, Long>): Boolean {
        if (kotlin.math.abs(a.third - b.third) > EXACT_COPY_MS) return false
        if (sizeA > 0 && sizeA == sizeB) return true
        val title = TrackMatcher.normalize(a.first)
        return title.isNotEmpty() && title == TrackMatcher.normalize(b.first) &&
            TrackMatcher.artistParts(a.second).any { it in TrackMatcher.artistParts(b.second) }
    }

    fun plan(phone: List<Track>, pc: List<PcTrack>, ledger: Set<String>, known: Map<Long, String> = emptyMap()): SongPlan {
        // Ledger keys per file; files that are the same version get #2, #3... in a fixed order.
        fun <T> numbered(items: List<T>, prefix: String, id: (T) -> Comparable<*>, key: (T) -> String): Map<T, String> {
            val count = HashMap<String, Int>()
            return items.sortedWith(compareBy { id(it) }).associateWith { t ->
                val k = prefix + key(t)
                val n = count.merge(k, 1, Int::plus)!!
                if (n == 1) k else "$k#$n"
            }
        }
        val phoneKeys = numbered(phone, "p:", { it.id }) { versionKey(it.title, it.artist, it.albumArtist, it.durationMs) }
        val pcKeys = numbered(pc, "c:", { it.id }) { versionKey(it.title, it.artist, it.albumArtist, it.duration) }

        // Pairs, closest in length first, each file used once.
        val pcIndex = TrackMatcher.Index(pc.map { TrackMatcher.Candidate(it.id, it.title, it.artist, it.albumArtist, it.duration, it.album) })
        val pcById = pc.associateBy { it.id }
        val candidates = ArrayList<Triple<Track, String, Long>>()
        val copiesOf = HashMap<Long, List<String>>()
        for (t in phone) {
            val found = pcIndex.matches(t.title, t.artist, t.albumArtist, t.durationMs, t.album, strictAlbum = true)
            copiesOf[t.id] = found.map { it.key }
            found.forEach { c -> candidates += Triple(t, c.key, kotlin.math.abs(c.durationMs - t.durationMs)) }
        }
        candidates.sortWith(compareBy({ it.third }, { it.first.id }, { it.second }))
        val pairedPhone = HashSet<Long>()
        val pairedPc = HashSet<String>()
        val onBoth = HashSet<String>()
        // A pairing already recorded on a past sync wins first: once this phone song and that PC file
        // were known to be the same song, a tag/cover edit on the phone (which changes title, album or
        // artist, so the heuristics below would no longer match them) must not orphan it into a fresh
        // copy on the PC. Length doesn't change when tags do, so require it still matches as a guard
        // against a stale id pointing at a different song; a mismatch falls through to the heuristics.
        for (t in phone.sortedBy { it.id }) {
            val pcId = known[t.id] ?: continue
            if (t.id in pairedPhone || pcId in pairedPc) continue
            val twin = pcById[pcId] ?: continue
            if (twin.duration > 0 && t.durationMs > 0 && kotlin.math.abs(twin.duration - t.durationMs) > EXACT_COPY_MS) continue
            pairedPhone += t.id; pairedPc += twin.id
            onBoth += phoneKeys.getValue(t); onBoth += pcKeys.getValue(twin)
        }
        // First, exact copies: a file and its copy are the same size to the byte (and length), whatever
        // either side reads from their tags. Android reads some tags differently from Hive (old ID3v1,
        // damaged ID3v2: a title cut to 30 letters, no artist), so tags alone can miss a copy.
        val pcBySize = pc.filter { it.size > 0 }.groupBy { it.size }
        for (t in phone.sortedBy { it.id }) {
            if (t.sizeBytes <= 0) continue
            val twin = pcBySize[t.sizeBytes].orEmpty()
                .filter { it.id !in pairedPc && (it.duration <= 0 || t.durationMs <= 0 || kotlin.math.abs(it.duration - t.durationMs) <= EXACT_COPY_MS) }
                .minByOrNull { if (TrackMatcher.normalize(it.title) == TrackMatcher.normalize(t.title)) 0 else 1 } ?: continue
            pairedPhone += t.id; pairedPc += twin.id
            onBoth += phoneKeys.getValue(t); onBoth += pcKeys.getValue(twin)
        }
        // Then the same file name and length: the phone's library was copied from the PC, so a song
        // whose tags one side reads badly, or that was retagged on one side since, still has its name.
        val pcByName = pc.filter { it.id !in pairedPc && it.file.isNotBlank() }.groupBy { it.file.lowercase() }
        for (t in phone.sortedBy { it.id }) {
            if (t.id in pairedPhone || t.fileName.isBlank()) continue
            val twin = pcByName[t.fileName.lowercase()].orEmpty()
                .firstOrNull { it.id !in pairedPc && it.duration > 0 && t.durationMs > 0 && kotlin.math.abs(it.duration - t.durationMs) <= EXACT_COPY_MS } ?: continue
            pairedPhone += t.id; pairedPc += twin.id
            onBoth += phoneKeys.getValue(t); onBoth += pcKeys.getValue(twin)
        }
        for ((t, pcId, _) in candidates) {
            if (t.id in pairedPhone || pcId in pairedPc) continue
            pairedPhone += t.id; pairedPc += pcId
            onBoth += phoneKeys.getValue(t)
            pcById[pcId]?.let { onBoth += pcKeys.getValue(it) }
        }
        val (wasOnBothPhone, toPc) = phone.filter { it.id !in pairedPhone && it.sizeBytes > 0 }.partition { phoneKeys.getValue(it) in ledger }
        val (wasOnBothPc, toPhone) = pc.filter { it.id !in pairedPc }.partition { pcKeys.getValue(it) in ledger }
        // A gone song's other copy may only be deleted when no music is lost: it's a mod file, or
        // the same side keeps another copy of the song. The only copy of a song is never offered.
        fun Track.song() = Triple(title, albumArtist.ifBlank { artist }, durationMs)
        fun PcTrack.song() = Triple(title, albumArtist.ifBlank { artist }, duration)
        val deletable = HashSet<String>()
        for (t in wasOnBothPhone) {
            if (isNotMusic(t.title, t.artist, t.album, t.folder, t.fileName) ||
                phone.any { it.id != t.id && sameSong(t.sizeBytes, it.sizeBytes, t.song(), it.song()) }) deletable += phoneKeys.getValue(t)
        }
        for (t in wasOnBothPc) {
            if (isNotMusic(t.title, t.artist, t.album, t.file) ||
                pc.any { it.id != t.id && sameSong(t.size, it.size, t.song(), it.song()) }) deletable += pcKeys.getValue(t)
        }
        return SongPlan(
            toPhone, toPc, onBoth,
            pcKeys = pcKeys.mapKeys { it.key.id }, phoneKeys = phoneKeys.mapKeys { it.key.id },
            pcCopies = toPc.associate { it.id to copiesOf[it.id].orEmpty().size },
            // Unpaired now, but on both before: its partner was deleted. The user decides (see SongSync.deletions).
            goneFromPc = wasOnBothPhone, goneFromPhone = wasOnBothPc, deletable = deletable,
        )
    }
}

data class SongSyncState(
    val running: Boolean = false,
    val checking: Boolean = false,
    /** The last plan looked at, for the first-run preview and the status line. */
    val plan: PlanSummary? = null,
    val done: Int = 0,
    val total: Int = 0,
    val current: String = "",
    val failed: Int = 0,
    val message: String? = null,
    /** An unusually big copy waiting for the user's go-ahead (how many files), or null. */
    val manyWaiting: Int? = null,
)

/** A song deleted on one side since it was on both: [phone] is the copy left on this phone, or [pc] the one left on the PC. */
data class GoneSong(val key: String, val title: String, val artist: String, val album: String, val phone: Track? = null, val pc: PcTrack? = null, val canDelete: Boolean = false, val file: String? = null)

/** Deleted songs waiting for the user: delete them on the other side too, copy them back, or leave them. */
data class Deletions(val fromPc: List<GoneSong> = emptyList(), val fromPhone: List<GoneSong> = emptyList()) {
    val count get() = fromPc.size + fromPhone.size
}

data class PlanSummary(val toPhone: Int, val bytesToPhone: Long, val toPc: Int, val bytesToPc: Long, val pcTakesSongs: Boolean)

/**
 * Copies songs between this phone and Hive on the PC (see [SongPlanner]).
 * PC songs are saved through MediaStore into the phone's music folder (MusicHome), as <Artist>/<Album>/;
 * phone songs go to Hive's PUT /api/songs, which files them in the library
 * and refuses ones it already has.
 */
class SongSync(
    private val context: Context,
    private val dao: LibraryDao,
    private val store: LinkStore,
    private val client: HiveLinkClient,
    private val sync: SyncEngine,
) {
    private val mutex = Mutex()
    /** The file mirror: used instead of song matching when Hive offers it and Hive may write the music folder. */
    private val mirror = FileMirror(context)
    private val _state = MutableStateFlow(SongSyncState())
    val state: StateFlow<SongSyncState> = _state.asStateFlow()
    private val _deletions = MutableStateFlow(Deletions())
    val deletions: StateFlow<Deletions> = _deletions.asStateFlow()

    /**
     * Takes the plan's deleted songs, minus those the user left as they are, and announces new ones once.
     * Only songs whose copy can go without losing music are asked about: a song whose copy is the
     * only one on its side is kept and never brought up, as a missed pairing looks just like a deletion.
     */
    private fun noteDeletions(plan: SongPlan) {
        val left = store.leftDeleted
        val keep = { key: String -> key !in left && key in plan.deletable }
        val found = Deletions(
            fromPc = plan.goneFromPc.mapNotNull { t -> plan.phoneKeys[t.id]?.takeIf(keep)?.let { GoneSong(it, t.title, t.artist, t.album, phone = t, canDelete = true) } },
            fromPhone = plan.goneFromPhone.mapNotNull { t -> plan.pcKeys[t.id]?.takeIf(keep)?.let { GoneSong(it, t.title, t.artist, t.album, pc = t, canDelete = true) } },
        )
        _deletions.value = found
        if (found.count == 0) runCatching { context.getSystemService(NotificationManager::class.java).cancel(DELETIONS_NOTIFICATION_ID) }
        val announced = store.announcedDeleted
        val fresh = (found.fromPc + found.fromPhone).filter { it.key !in announced }
        if (fresh.isEmpty()) return
        store.announcedDeleted = announced + fresh.map { it.key }
        announce(found)
    }

    /** The file mirror's files gone from one side: asked about like songs, by their paths. */
    private fun noteFileDeletions(plan: MirrorPlan) {
        val left = store.leftDeleted
        fun gone(path: String) = GoneSong(
            FILE_KEY + path, path.substringAfterLast('/').substringBeforeLast('.'), path.substringBeforeLast('/', ""), "",
            canDelete = true, file = path,
        ).takeIf { it.key !in left }
        val found = Deletions(fromPc = plan.goneFromPc.mapNotNull { gone(it) }, fromPhone = plan.goneFromPhone.mapNotNull { gone(it) })
        _deletions.value = found
        if (found.count == 0) runCatching { context.getSystemService(NotificationManager::class.java).cancel(DELETIONS_NOTIFICATION_ID) }
        val announced = store.announcedDeleted
        val fresh = (found.fromPc + found.fromPhone).filter { it.key !in announced }
        if (fresh.isEmpty()) return
        store.announcedDeleted = announced + fresh.map { it.key }
        announce(found)
    }

    private fun leftFiles() = store.leftDeleted.filter { it.startsWith(FILE_KEY) }.mapTo(HashSet()) { it.removePrefix(FILE_KEY) }

    private fun announce(d: Deletions) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(DELETIONS_CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(DELETIONS_CHANNEL, "Deleted songs", NotificationManager.IMPORTANCE_DEFAULT).apply {
                setShowBadge(false)
                description = "Songs deleted on this phone or on your PC, asking whether to delete them on the other side too"
            })
        }
        val open = android.app.PendingIntent.getActivity(
            context, 2,
            android.content.Intent().setClassName(context, "com.local.hive.mobile.MainActivity").putExtra("open_deletions", true)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        fun songs(n: Int) = if (n == 1) "1 song" else "$n songs"
        val text = listOfNotNull(
            d.fromPc.size.takeIf { it > 0 }?.let { "${songs(it)} deleted on your PC" },
            d.fromPhone.size.takeIf { it > 0 }?.let { "${songs(it)} deleted on this phone" },
        ).joinToString(" · ")
        // Many "deletions" at once more likely mean a library that couldn't be read than a person
        // deleting songs: still announced, with a warning to look before deleting anything.
        val unusual = d.count > UNUSUAL_DELETIONS
        val notification = NotificationCompat.Builder(context, DELETIONS_CHANNEL)
            .setSmallIcon(com.local.hive.mobile.core.R.drawable.ic_stat_hive)
            .setContentTitle(if (unusual) "Check these before deleting anything" else "Delete them on the other side too?")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text + if (unusual) "\nThat's a lot at once: a library that couldn't be read looks like this too. Nothing is deleted unless you choose it." else "\nNothing is deleted unless you choose it."))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(DELETIONS_NOTIFICATION_ID, notification) }
    }

    /** Says what was just deleted, and where: every deletion gets a notification, whoever asked for it. */
    fun announceDeleted(songs: List<GoneSong>, where: String) {
        if (songs.isEmpty()) return
        val nm = context.getSystemService(NotificationManager::class.java)
        val names = songs.take(5).joinToString(", ") { "${it.title} — ${it.artist}".trimEnd(' ', '—') } + if (songs.size > 5) " and ${songs.size - 5} more" else ""
        val notification = NotificationCompat.Builder(context, DELETIONS_CHANNEL)
            .setSmallIcon(com.local.hive.mobile.core.R.drawable.ic_stat_hive)
            .setContentTitle((if (songs.size == 1) "1 song" else "${songs.size} songs") + " deleted $where")
            .setContentText(names)
            .setStyle(NotificationCompat.BigTextStyle().bigText(names))
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(DELETED_NOTIFICATION_ID, notification) }
    }

    /** The user looked and said go ahead: the next run copies even an unusually big batch, once. */
    fun allowManyOnce() {
        context.getSharedPreferences("file-mirror", Context.MODE_PRIVATE).edit().putBoolean("allowManyOnce", true).apply()
        _state.update { it.copy(message = null, manyWaiting = null) }
        schedule(context, now = true)
    }

    /** Copy these back to the side they were deleted on, so both sides match again. */
    suspend fun copyBack(songs: List<GoneSong>) {
        mirror.forget(songs.mapNotNull { it.file })
        dao.forgetSyncedSongs(songs.filter { it.file == null }.map { it.key })
        drop(songs)
        if (store.songSync) schedule(context)
    }

    /** Leave these as they are (on one side only), and don't ask about them again. */
    fun leave(songs: List<GoneSong>) {
        store.leftDeleted = store.leftDeleted + songs.map { it.key }
        drop(songs)
    }

    /** Sends these (deleted on this phone) to the Trash on the PC. Returns how many went. */
    suspend fun deleteOnPc(songs: List<GoneSong>): Int {
        val conn = sync.pcConnection() ?: throw IOException("Can't reach Hive on the PC. Is it open?")
        val files = songs.mapNotNull { it.file }
        val filesGone = if (files.isEmpty()) emptySet() else client.deleteFiles(conn, files).toSet().also { mirror.forget(it) }
        val deleted = client.deleteSongs(conn, songs.filter { it.canDelete && it.file == null }.mapNotNull { it.pc?.id }).toSet()
        val gone = songs.filter { it.pc?.id in deleted || it.file in filesGone }
        drop(gone)
        announceDeleted(gone, "on your PC (in its Trash)")
        return gone.size
    }

    /** Files deleted on the PC, deleted from this phone too (the user agreeing). Returns how many went. */
    fun deleteFilesOnPhone(songs: List<GoneSong>): Int {
        val deleted = mirror.deleteOnPhone(songs.mapNotNull { it.file }).toSet()
        val gone = songs.filter { it.file in deleted }
        drop(gone)
        announceDeleted(gone, "from this phone (kept 30 days, recoverable)")
        return gone.size
    }

    /** These were deleted from this phone (after Android asked the user). */
    fun deletedOnPhone(songs: List<GoneSong>) { drop(songs); announceDeleted(songs, "from this phone") }

    private fun drop(songs: List<GoneSong>) {
        val keys = songs.map { it.key }.toSet()
        _deletions.value = Deletions(_deletions.value.fromPc.filter { it.key !in keys }, _deletions.value.fromPhone.filter { it.key !in keys })
    }

    /** Works out what would be copied, without copying anything. */
    suspend fun check(): SongPlan? = mutex.withLock {
        _state.update { it.copy(checking = true, message = null) }
        try {
            val conn = sync.pcConnection() ?: throw IOException("Can't reach Hive on the PC. Is it open?")
            val info = client.info(conn)
            if (mirrors(info)) { mirrorPlan(conn, info); null } else planNow().first
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            _state.update { it.copy(message = e.message ?: e.javaClass.simpleName) }; null
        } finally { _state.update { it.copy(checking = false) } }
    }

    /** Whether this sync keeps the music folders one to one, file for file (see FileMirror). */
    private fun mirrors(info: InfoResponse): Boolean {
        if (!info.files || !FileMirror.available(context)) return false
        if (mirror.root() != null) return true
        // The mirror's folder is away (an SD card not mounted yet): no sync until it's back. The older
        // song sync can't stand in: it doesn't know what the mirror agreed on, so it would copy
        // the whole PC library into the phone's own storage.
        if (mirror.rootChosen()) throw IOException("Song sync is waiting: the phone's music folder can't be reached right now (is the SD card in?).")
        return false
    }

    private suspend fun mirrorPlan(conn: HiveLinkClient.Connection, info: InfoResponse, note: Boolean = true): MirrorPlan {
        val plan = mirror.check(client, conn, leftFiles())
        android.util.Log.i("HiveSongSync", "file mirror: ${plan.toPhone.size} to the phone, ${plan.toPc.size} to the PC, ${plan.goneFromPc.size} gone from the PC, ${plan.goneFromPhone.size} gone from the phone, ${plan.moves.size} moved, ${plan.agreed.size} the same" +
            (plan.toPc + plan.toPhone + plan.goneFromPc + plan.goneFromPhone).take(10).joinToString("") { "\n  $it" })
        if (note) noteFileDeletions(plan)
        _state.update { it.copy(plan = PlanSummary(plan.toPhone.size, plan.bytesToPhone, plan.toPc.size, plan.bytesToPc, true)) }
        return plan
    }

    private suspend fun planNow(): Pair<SongPlan, HiveLinkClient.Connection> {
        val conn = sync.pcConnection() ?: throw IOException("Can't reach Hive on the PC. Is it open?")
        val info = client.info(conn)
        val plan = SongPlanner.plan(dao.allTracks(), client.library(conn).tracks, dao.syncedSongKeys().toHashSet(),
            dao.allMatches().associate { it.trackId to it.pcId })
        val now = System.currentTimeMillis()
        dao.addSyncedSongs(plan.onBoth.map { SyncedSong(it, now) })
        noteDeletions(plan)
        _state.update { it.copy(plan = PlanSummary(plan.toPhone.size, plan.bytesToPhone, plan.toPc.size, plan.bytesToPc, info.songs.receive)) }
        return plan to conn
    }

    /** Copies everything the plan holds. Returns false when it should be tried again later. */
    suspend fun run(onProgress: suspend (SongSyncState) -> Unit = {}): Boolean = mutex.withLock {
        if (!store.songSync) return true
        _state.update { it.copy(running = true, done = 0, total = 0, failed = 0, current = "", message = null) }
        try {
            val conn0 = sync.pcConnection() ?: throw IOException("Can't reach Hive on the PC. Is it open?")
            val info0 = client.info(conn0)
            if (mirrors(info0)) return@withLock runMirror(conn0, info0, onProgress)
            // A mirror-managed phone must never fall back to the older per-song sync. Without the
            // PC's agreed file list it can't tell its organised copies apart from new songs, so it
            // re-uploads them under fresh names on every run (the copy loop). When the PC isn't
            // offering the mirror (the phone isn't trusted there yet), wait and say so instead.
            if (mirror.rootChosen() && !info0.files) {
                _state.update { it.copy(message = "To sync songs, trust this phone in Hive on your PC (Settings › Hive Mobile).") }
                return@withLock true
            }
            sendReplacements()
            val (plan, conn) = planNow()
            if (phoneWinsOnce()) {
                prefs.edit().remove(PHONE_WINS_ONCE).apply()
                // Every song deleted on this phone whose PC copy can go (the planner's safe list), unasked.
                val gone = plan.goneFromPhone.mapNotNull { t -> plan.pcKeys[t.id]?.takeIf { it in plan.deletable }?.let { GoneSong(it, t.title, t.artist, t.album, pc = t, canDelete = true) } }
                if (gone.isNotEmpty()) runCatching { deleteOnPc(gone) }
            }
            val pcTakesSongs = _state.value.plan?.pcTakesSongs == true
            val uploads = if (pcTakesSongs) plan.toPc else emptyList()
            _state.update { it.copy(total = plan.toPhone.size + uploads.size) }
            val free = MusicHome.freeBytes(context, (MusicHome.find(context) ?: MusicHome.Place(MediaStore.VOLUME_EXTERNAL_PRIMARY, "Hive")).volume)
            // Leave room for the phone itself; downloads stop well before the disk is full.
            // Free space that can't be read (an SD card on Android 10) isn't a full phone.
            var budget = if (free == null) Long.MAX_VALUE else free - 2L * 1024 * 1024 * 1024
            for (song in plan.toPhone) {
                if (song.size > budget) { _state.update { it.copy(message = "This phone is nearly full, so some songs from the PC weren't copied.") }; break }
                step("${song.title} — ${song.artist}", onProgress) { download(conn, song, plan) }
                budget -= song.size
            }
            for (track in uploads) step("${track.title} — ${track.artist}", onProgress) { upload(conn, track, plan) }
            // Songs Hive just took are new there: matching again (once Hive has
            // scanned them) lets plays waiting on them count in Hive's Wrap.
            if (uploads.isNotEmpty()) sync.matchAgainNextSync()
            if (!pcTakesSongs && plan.toPc.isNotEmpty()) _state.update { it.copy(message = "Hive on the PC isn't taking songs from the phone (Settings › Connections there).") }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(message = e.message ?: e.javaClass.simpleName) }
            false
        } finally {
            _state.update { it.copy(running = false, current = "") }
        }
    }

    /** The file mirror's run: everything changed on one side copied to the other. */
    private suspend fun runMirror(conn: HiveLinkClient.Connection, info: InfoResponse, onProgress: suspend (SongSyncState) -> Unit): Boolean {
        val free = MusicHome.freeBytes(context, (MusicHome.find(context) ?: MusicHome.Place(MediaStore.VOLUME_EXTERNAL_PRIMARY, "Hive")).volume)
        val budget = if (free == null) Long.MAX_VALUE else free - 2L * 1024 * 1024 * 1024
        val allowMany = context.getSharedPreferences("file-mirror", Context.MODE_PRIVATE).getBoolean("allowManyOnce", false)
        val result = try {
            mirror.run(
                client, conn, leftFiles(), budget, { label, work -> step(label, onProgress, work) }, allowMany, tagSync = info.fileTags,
                phoneWins = phoneWinsOnce(),
                onPlan = { plan ->
                    android.util.Log.i("HiveSongSync", "file mirror: ${plan.toPhone.size} to the phone, ${plan.toPc.size} to the PC, ${plan.goneFromPc.size} gone from the PC, ${plan.goneFromPhone.size} gone from the phone, ${plan.moves.size} moved, ${plan.agreed.size} the same" +
                        (plan.toPc + plan.toPhone + plan.goneFromPc + plan.goneFromPhone).take(10).joinToString("") { "\n  $it" })
                    _state.update {
                        it.copy(
                            plan = PlanSummary(plan.toPhone.size, plan.bytesToPhone, plan.toPc.size, plan.bytesToPc, true),
                            total = plan.toPhone.size + plan.toPc.size,
                        )
                    }
                },
            )
        } catch (e: FileMirror.TooManyCopies) {
            // Said once and left waiting: not tried again and again (each try listing everything) until the user answers.
            _state.update { it.copy(message = e.message, manyWaiting = e.copies) }
            return true
        }
        if (allowMany) context.getSharedPreferences("file-mirror", Context.MODE_PRIVATE).edit().remove("allowManyOnce").apply()
        _state.update { it.copy(manyWaiting = null) }
        if (result.plan.bytesToPhone > budget) _state.update { it.copy(message = "This phone is nearly full, so some files from the PC weren't copied.") }
        // New files on the PC are new songs there: matching again (once Hive has scanned them)
        // lets their Love and plays line up.
        if (result.plan.toPc.isNotEmpty()) sync.matchAgainNextSync()
        applyDeletions(conn, result.plan)
        return true
    }

    /**
     * Files deleted on one side are deleted on the other too: the user allowed this phone to keep its
     * music one to one with the PC, so a deletion syncs like any other change. On the phone the file
     * goes; on the PC it goes to Hive's Deleted songs (recoverable). Each is announced. Unusually many
     * at once (a drive that didn't mount looks the same) are asked about instead.
     */
    private suspend fun applyDeletions(conn: HiveLinkClient.Connection, plan: MirrorPlan) {
        val left = leftFiles().mapTo(HashSet()) { it.lowercase() }
        // Once (see phoneWinsNextSync): every file deleted on this phone goes to the PC's Deleted songs, even
        // ones once chosen to stay there and however many there are; then the PC's own deletions as usual.
        if (phoneWinsOnce()) {
            // Half or more of the shared songs "gone" is a music folder that didn't read (an SD card not
            // mounted), not deletions: keep the one-time pass for a run that reads properly, and ask as usual.
            if (!MirrorPlanner.phoneWinsSafe(plan.goneFromPhone.size, plan.agreed.size, UNUSUAL_DELETIONS)) { noteFileDeletions(plan); return }
            prefs.edit().remove(PHONE_WINS_ONCE).apply()
            if (plan.goneFromPhone.isNotEmpty()) deleteOnPcNow(conn, plan.goneFromPhone)
            return applyDeletions(conn, plan.copy(goneFromPhone = emptyList()))
        }
        val fromPc = plan.goneFromPc.filter { it.lowercase() !in left }
        val fromPhone = plan.goneFromPhone.filter { it.lowercase() !in left }
        if (fromPc.isEmpty() && fromPhone.isEmpty()) { noteFileDeletions(plan); return }
        // Deletions sync both ways at any size (the user's rule: both sides identical, a file deleted on one is
        // deleted on the other). Only half or more of the shared library gone at once is held back and asked
        // about: that's a music folder or drive that didn't read, not a person deleting songs.
        if (!MirrorPlanner.phoneWinsSafe(fromPc.size + fromPhone.size, plan.agreed.size, UNUSUAL_DELETIONS)) { noteFileDeletions(plan); return }
        fun gone(path: String) = GoneSong(FILE_KEY + path, path.substringAfterLast('/').substringBeforeLast('.'), path.substringBeforeLast('/', ""), "", canDelete = true, file = path)
        if (fromPc.isNotEmpty()) {
            val deleted = mirror.deleteOnPhone(fromPc).toSet()
            announceDeleted(fromPc.filter { it in deleted }.map(::gone), "from this phone (deleted on your PC; kept 30 days)")
        }
        if (fromPhone.isNotEmpty()) deleteOnPcNow(conn, fromPhone)
        _deletions.value = Deletions()
        runCatching { context.getSystemService(NotificationManager::class.java).cancel(DELETIONS_NOTIFICATION_ID) }
    }

    /** Files deleted on this phone, deleted on the PC (to Hive's Deleted songs there), and announced. */
    private suspend fun deleteOnPcNow(conn: HiveLinkClient.Connection, fromPhone: List<String>) {
        val deleted = runCatching { client.deleteFiles(conn, fromPhone) }.getOrDefault(emptyList()).toSet()
        mirror.forget(deleted)
        announceDeleted(fromPhone.filter { it in deleted }.map { path ->
            GoneSong(FILE_KEY + path, path.substringAfterLast('/').substringBeforeLast('.'), path.substringBeforeLast('/', ""), "", canDelete = true, file = path)
        }, "on your PC, in Hive's Deleted songs (deleted on this phone)")
    }

    private val prefs get() = context.getSharedPreferences("file-mirror", Context.MODE_PRIVATE)
    private fun phoneWinsOnce() = prefs.getBoolean(PHONE_WINS_ONCE, false)

    /**
     * One time, the next sync makes the PC an exact copy of this phone, without asking (the user's choice):
     * every song deleted on this phone goes to the PC's Trash / Deleted songs, however many, including ones
     * once chosen to stay there; music only on the PC goes there too instead of coming to the phone; songs the
     * PC deleted that the phone has are copied back up (FileMirror, MirrorPlanner.phoneWins). Set by the
     * download mix-up cleanup. Skipped if so much looks gone that the phone's folder didn't read.
     */
    fun phoneWinsNextSync() {
        // Files once "left" on one side would keep the two sides different for good: forgotten, so the exact
        // mirror covers them too.
        store.leftDeleted = store.leftDeleted.filterNot { it.startsWith(FILE_KEY) }.toSet()
        prefs.edit().putBoolean(PHONE_WINS_ONCE, true).apply()
        schedule(context, now = true)
    }

    /**
     * Songs a Soulseek download replaced on this phone (a YouTube download): the new copy goes to
     * the PC in place of the PC's old one, which goes to the PC's Trash. Plain sync can't do it:
     * the two copies look like one song, so the new one isn't sent, and the PC keeps its only copy.
     */
    private suspend fun sendReplacements() {
        val replaced = store.replacedSongs
        if (replaced.isEmpty()) return
        val conn = sync.pcConnection() ?: return
        val pc = client.library(conn).tracks
        val phone = dao.allTracks()
        val left = HashSet<String>()
        val gone = ArrayList<PcTrack>()
        for (entry in replaced) {
            val key = SongPlanner.ledgerVersionKey(entry)
            // Retire only the PC copies from the SAME release as the replaced copy: a same-titled copy on
            // another album (HAD ENOUGH on JACKBOYS vs on Heaven or Hell) must survive. A legacy entry
            // (no album recorded) falls back to matching on the version key alone.
            val albumNorm = SongPlanner.ledgerAlbum(entry)
            val olds = pc.filter {
                SongPlanner.versionKey(it.title, it.artist, it.albumArtist, it.duration) == key &&
                    (albumNorm == null || TrackMatcher.normalize(it.album) == albumNorm)
            }
            // Gone from the PC already, or the new copy is gone from the phone too: nothing to send.
            val name = key.substringBeforeLast('|')
            val seconds = key.substringAfterLast('|').toLongOrNull() ?: 0
            val better = phone.filter { it.sizeBytes > 0 && SongPlanner.keyOf(it.title, it.artist, it.albumArtist) == name }
                .minByOrNull { kotlin.math.abs(it.durationMs / 1000 - seconds) } ?: continue
            for (old in olds) {
                _state.update { it.copy(current = "${better.title} — ${better.artist}") }
                val status = runCatching {
                    client.uploadSong(conn, songMeta(better) + ("replaces" to old.id), better.fileName.substringAfterLast('.', "").lowercase(), better.sizeBytes) {
                        context.contentResolver.openInputStream(better.uri) ?: throw IOException("Couldn't read ${better.fileName}.")
                    }.status
                }.onFailure { android.util.Log.w("HiveSongSync", "Replacing ${old.title} on the PC: ${it.message}") }.getOrNull()
                // An older Hive on the PC answers "exists": it doesn't replace songs yet, so try again later.
                if (status == "replaced") gone += old else left += entry
            }
        }
        // Drop only the keys this run actually finished (replaced on the PC, or nothing left to
        // send), re-reading the current set so a replacement queued while this ran — which isn't
        // in our 'replaced' snapshot — isn't clobbered. 'left' keys stay because they were in
        // 'replaced' and aren't in 'handled'.
        val handled = replaced - left
        store.replacedSongs = store.replacedSongs - handled
        // The new copies are new songs there: matching again (once Hive has scanned them) moves the
        // Love the phone gave them across to the PC.
        if (gone.isNotEmpty()) sync.matchAgainNextSync()
        if (gone.isNotEmpty()) announceDeleted(gone.map { GoneSong("", it.title, it.artist, it.album, pc = it) }, "on your PC (in its Trash), replaced by a better copy")
    }

    /** Runs one copy; false when it failed (counted, logged, and the sync goes on). */
    private suspend fun step(label: String, onProgress: suspend (SongSyncState) -> Unit, work: suspend () -> Unit): Boolean {
        _state.update { it.copy(current = label) }
        onProgress(_state.value)
        val ok = try { work(); true } catch (e: CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.w("HiveSongSync", "$label: ${e.message}")
            _state.update { it.copy(failed = it.failed + 1) }
            false
        }
        _state.update { it.copy(done = it.done + 1) }
        return ok
    }

    private suspend fun download(conn: HiveLinkClient.Connection, song: PcTrack, plan: SongPlan) {
        val resolver = context.contentResolver
        val clean = { v: String, fallback: String -> v.replace(Regex("""[\\/:*?"<>|\x00-\x1f]+"""), "_").trim().trimStart('.').take(120).ifBlank { fallback } }
        val fileExt = song.file.substringAfterLast('.', "mp3").lowercase()
        // A music video kept in Hive's library (.mp4) goes into the phone's music as audio (.m4a):
        // Android files only audio there, and the player plays its sound.
        val ext = if (MimeTypeMap.getSingleton().getMimeTypeFromExtension(fileExt)?.startsWith("audio/") == false) "m4a" else fileExt
        val name = clean(song.file.substringBeforeLast('.') + ".$ext", "${clean(song.title, "Untitled")}.$ext")
        // Into the phone's own music folder (MusicHome: the SD card's library folder, say), as the PC files the phone's.
        val home = MusicHome.find(context) ?: MusicHome.Place(MediaStore.VOLUME_EXTERNAL_PRIMARY, "Hive")
        val folder = "${home.base}/${clean(song.albumArtist.ifBlank { song.artist }, "Unknown Artist")}/${clean(song.album, "Unknown Album")}"
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "audio/mpeg")
            put(MediaStore.Audio.Media.RELATIVE_PATH, folder)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Audio.Media.getContentUri(home.volume), values)
            ?: throw IOException("Android wouldn't make room for the song.")
        try {
            resolver.openOutputStream(uri)?.use { client.downloadTrack(conn, song.id, it) } ?: throw IOException("Couldn't write the song.")
            // Clear IS_PENDING AND rescan from disk: on some devices the clear alone leaves the item stuck
            // pending and invisible to the library though its bytes are on disk. See MediaStorePending.
            com.local.hive.mobile.data.MediaStorePending.finalize(context, uri)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        // The PC's file is on both now; the phone's copy is entered when the next plan pairs it.
        plan.pcKeys[song.id]?.let { dao.addSyncedSongs(listOf(SyncedSong(it, System.currentTimeMillis()))) }
    }

    private suspend fun upload(conn: HiveLinkClient.Connection, track: Track, plan: SongPlan) {
        // How many copies of this song Hive holds for the phone's other files: one more is a version Hive keeps.
        val meta = songMeta(track) + ("have" to (plan.pcCopies[track.id] ?: 0).toString())
        val ext = track.fileName.substringAfterLast('.', "").lowercase()
        val result = client.uploadSong(conn, meta, ext, track.sizeBytes) {
            context.contentResolver.openInputStream(track.uri) ?: throw IOException("Couldn't read ${track.fileName}.")
        }
        if (result.status == "saved" || result.status == "exists") {
            plan.phoneKeys[track.id]?.let { dao.addSyncedSongs(listOf(SyncedSong(it, System.currentTimeMillis()))) }
        }
    }

    /** What Hive on the PC files a song from the phone by. */
    private fun songMeta(track: Track): Map<String, String> = buildMap {
        put("title", track.title); put("artist", track.artist); put("albumArtist", track.albumArtist); put("album", track.album)
        put("duration", track.durationMs.toString())
        if (track.trackNumber > 0) put("track", track.trackNumber.toString())
        if (track.discNumber > 0) put("disc", track.discNumber.toString())
        if (track.year > 0) put("year", track.year.toString())
    }

    companion object {
        private const val WORK = "hive-song-sync"
        private const val DELETIONS_CHANNEL = "hive-song-deletions-2"
        private const val DELETIONS_NOTIFICATION_ID = 4712
        private const val UNUSUAL_DELETIONS = 40
        private const val PHONE_WINS_ONCE = "phoneWinsOnce"
        private const val DELETED_NOTIFICATION_ID = 4713
        /** Deletion keys of the file mirror's files: "f:" and the file's path. */
        const val FILE_KEY = "f:"

        /**
         * Runs song sync in the background on Wi-Fi (or any unmetered network). [now]: Hive was
         * just reached, or new songs are waiting, so a sync held back after an earlier failure
         * starts over at once (one that's running is left to finish). [allowMetered]: only for
         * an explicit user "Sync now" tap so metered Wi-Fi / hotspot / USB doesn't sit idle.
         */
        fun schedule(context: Context, now: Boolean = false, allowMetered: Boolean = false) {
            val wm = WorkManager.getInstance(context)
            val running = runCatching { wm.getWorkInfosForUniqueWork(WORK).get().any { it.state == androidx.work.WorkInfo.State.RUNNING } }.getOrDefault(true)
            val net = if (allowMetered) NetworkType.CONNECTED else NetworkType.UNMETERED
            wm.enqueueUniqueWork(
                WORK, if (now && !running) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<SongSyncWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(net).build())
                    .build(),
            )
        }

        fun cancel(context: Context) = WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }
}

/** Song sync as a foreground data-sync job, so a long copy survives the app being closed. */
class SongSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as SongSyncHost
        // The notification shows only once a song is actually being copied: each sync with Hive
        // looks for songs to copy, and most times there are none, which flashed "Syncing songs".
        val ok = app.songSync.run { state -> runCatching { setForeground(foreground(state)) } }
        return if (ok) Result.success() else Result.retry()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground(SongSyncState())

    private fun foreground(state: SongSyncState): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Song sync", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                description = "Copying songs between this phone and Hive on your PC"
            })
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(com.local.hive.mobile.core.R.drawable.ic_stat_hive)
            .setContentTitle(if (state.total > 0) "Syncing songs with Hive · ${state.done} of ${state.total}" else "Syncing songs with Hive")
            .setContentText(state.current)
            .setProgress(state.total, state.done, state.total == 0)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(NOTIFICATION_ID, notification)
    }

    private companion object {
        const val CHANNEL = "hive-song-sync-2"
        const val NOTIFICATION_ID = 4711
    }
}
