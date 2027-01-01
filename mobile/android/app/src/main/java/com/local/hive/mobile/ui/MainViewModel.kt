package com.local.hive.mobile.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import com.local.hive.mobile.HiveApp
import com.local.hive.mobile.data.AlbumSummary
import com.local.hive.mobile.data.ArtistSummary
import com.local.hive.mobile.data.FavoriteAlbum
import com.local.hive.mobile.data.NamedCount
import com.local.hive.mobile.data.Playlist
import com.local.hive.mobile.data.PlaylistEntry
import com.local.hive.mobile.data.PlaylistRow
import com.local.hive.mobile.data.PlaylistSummary
import com.local.hive.mobile.data.StreamTrack
import com.local.hive.mobile.data.Track
import com.local.hive.mobile.data.applying
import com.local.hive.mobile.link.DiscoveredHive
import com.local.hive.mobile.link.HiveLinkClient
import com.local.hive.mobile.data.TrackMatcher
import com.local.hive.mobile.playback.toMediaItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as HiveApp
    private val dao = app.database.dao()

    private fun <T> Flow<T>.state(initial: T): StateFlow<T> = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    /** Seeds for [rememberCached]: the last result of each heavy tab derivation (album sections, liked
     *  albums/artists). Held here so it outlives a screen, letting a returning tab paint instantly without
     *  recomputing on the main thread. Never holds nulls, so [java.util.concurrent.ConcurrentHashMap] is fine. */
    val tabCache: MutableMap<String, Any?> = java.util.concurrent.ConcurrentHashMap()

    /** Whether Hive may read this phone's music. The empty states read it so that, when it's denied, they
     *  offer the permission instead of a misleading "no music here yet". MainActivity keeps it current and
     *  owns the actual OS request (set via [requestAudioPermission]). */
    val hasAudioPermission = kotlinx.coroutines.flow.MutableStateFlow(app.canReadMusic)
    fun refreshAudioPermission() { hasAudioPermission.value = app.canReadMusic }
    var requestAudioPermission: () -> Unit = {}

    /**
     * Sorted the way people read titles: leading punctuation and "The" are
     * ignored, numbers sort naturally, case and accents don't matter.
     */
    /** False until the library has been read once, so empty states don't flash during loading. */
    // One read of the 30,000-row table, shared; sorting runs off the main thread.
    private val trackRows = dao.tracks().shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)
    val libraryLoaded: StateFlow<Boolean> = trackRows.map { true }.state(false)

    val tracks = trackRows.map { list -> LibrarySort.sorted(list) { it.title } }.flowOn(Dispatchers.Default).state(emptyList())
    val favorites = dao.lovedTracks().state(emptyList())
    /** When each favorite was favorited, for ordering Favorites with liked streamed songs among them. */
    val favoritedAt: StateFlow<Map<Long, Long>> = dao.loveStates().map { l -> l.filter { it.loved }.associate { it.trackId to it.changedAt } }.flowOn(Dispatchers.Default).state(emptyMap())
    /**
     * Liked Apple Music and Spotify songs (shared with Hive on the PC) that aren't favorite files on this phone,
     * each with when it was liked: Favorites lists them with the rest, and they stream as any streamed song does.
     */
    val streamFavorites: StateFlow<List<Pair<StreamTrack, Long>>> = combine(app.streamLoves.loves, favorites) { likes, files ->
        val have = files.mapTo(HashSet()) { com.local.hive.mobile.link.StreamLoves.key(it.artist, it.title) }
        likes.filter { (k, e) -> e.loved && k !in have }.mapNotNull { (_, e) ->
            val key = when {
                e.path.startsWith("ytm:apple:") -> "am:" + e.path.removePrefix("ytm:apple:")
                e.path.startsWith("ytm:spotify:") -> "sp:" + e.path.removePrefix("ytm:spotify:")
                else -> return@mapNotNull null
            }
            StreamTrack(key, if (key.startsWith("am:")) "Apple Music" else "Spotify", e.title, e.artist, e.album, (e.duration * 1000).toLong(), e.artworkUrl, "", "") to e.at
        }
    }.state(emptyList())
    /**
     * Of a given collection's streamed songs (a playlist's, or Favorites'), the Apple Music / Spotify ones
     * this phone doesn't already have — what that collection's "Download streamed songs" action fetches with
     * Soulseek. Scoped to the songs passed in, never the whole library: "pc:" songs are excluded (your own PC
     * files come down through sync, not Soulseek), as is anything already here (a local file matches).
     * Evaluated at tap time against the current library, so a finished download no longer counts.
     */
    fun streamsNotOnDevice(streams: List<StreamTrack>): List<StreamTrack> =
        streams.distinctBy { it.key }.filter { !it.key.startsWith("pc:") && localMatch(it) == null }
    val lovedIds: StateFlow<Set<Long>> = dao.loveStates().map { list -> list.filter { it.loved }.mapTo(HashSet()) { it.trackId } }.flowOn(Dispatchers.Default).state(emptySet())
    val favoriteAlbumKeys: StateFlow<Set<String>> = dao.favoriteAlbums().map { list -> list.mapTo(HashSet()) { it.key } }.flowOn(Dispatchers.Default).state(emptySet())
    val albums: StateFlow<List<AlbumSummary>> = dao.albums().map { list -> LibrarySort.sorted(list) { it.album } }.flowOn(Dispatchers.Default).state(emptyList())
    /**
     * Real albums (named, 2+ tracks) and their track ids — the costly part of the
     * perfect-album check: grouping 30k rows and the name tests. It depends only on the
     * library, so it is NOT recomputed on every Love toggle (only lovedIds changes then).
     */
    private val eligibleAlbumGroups: StateFlow<List<Pair<Long, LongArray>>> = tracks.map { lib ->
        lib.groupBy { it.albumId }
            .asSequence()
            .filter { (id, ts) -> id != 0L && ts.size >= 2 && ts.first().album.isNotBlank() && !ts.first().album.equals("Unknown Album", ignoreCase = true) && !ts.first().album.equals("<unknown>", ignoreCase = true) }
            .map { (id, ts) -> id to LongArray(ts.size) { ts[it].id } }
            .toList()
    }.flowOn(Dispatchers.Default).state(emptyList())
    /** "Perfect" albums: every track loved (a 10/10). Only real albums, as on the PC (isPerfectAlbum). */
    val perfectAlbumIds: StateFlow<Set<Long>> = combine(eligibleAlbumGroups, lovedIds) { groups, loved ->
        groups.asSequence().filter { (_, ids) -> ids.all { it in loved } }.map { it.first }.toHashSet() as Set<Long>
    }.flowOn(Dispatchers.Default).state(emptySet())
    /** Every track on a perfect album, in album then disc/track order — the "Perfect albums" playlist. */
    val perfectAlbumTracks: StateFlow<List<Track>> = combine(tracks, perfectAlbumIds) { lib, ids ->
        lib.filter { it.albumId in ids }.sortedWith(compareBy({ it.album.lowercase() }, { it.discNumber }, { it.trackNumber }, { it.title.lowercase() }))
    }.flowOn(Dispatchers.Default).state(emptyList())
    /**
     * Favorite albums that are on this phone: the most recently hearted first
     * (hearting one again brings it to the top); albums hearted together, as
     * when they were filled in from liked songs, newest to the library first.
     */
    val favoriteAlbums: StateFlow<List<AlbumSummary>> = combine(albums, dao.favoriteAlbums()) { all, favs ->
        val byKey = all.associateBy { FavoriteAlbum.keyOf(it.album, it.artist) }
        favs.mapNotNull { f -> byKey[f.key]?.let { f.addedAt to it } }
            .sortedWith(compareByDescending<Pair<Long, AlbumSummary>> { it.first }.thenByDescending { it.second.added })
            .map { it.second }.distinctBy { it.albumId }
    }.state(emptyList())
    val artists: StateFlow<List<ArtistSummary>> = dao.artists().map { list -> LibrarySort.sorted(list) { it.artist } }.flowOn(Dispatchers.Default).state(emptyList())
    val genres: StateFlow<List<NamedCount>> = dao.genres().state(emptyList())
    /** Each genre's picture: up to four of its albums' covers, the most played first (keyed by the genre in lowercase). */
    val genreCovers: StateFlow<Map<String, List<Any>>> = dao.genreAlbums().map { rows ->
        rows.groupBy { it.genre.lowercase() }.mapValues { (_, albums) ->
            albums.map { it.albumId }.distinct().take(4).map { android.net.Uri.parse("content://media/external/audio/albumart/$it") as Any }
        }
    }.flowOn(Dispatchers.Default).state(emptyMap())
    /** Each artist's picture without a photo: up to four of their albums' covers, the most played first (keyed by the artist's name). */
    val artistCovers: StateFlow<Map<String, List<Any>>> = dao.artistAlbums().map { rows ->
        rows.groupBy { it.genre }.mapValues { (_, albums) ->
            albums.map { it.albumId }.distinct().take(4).map { android.net.Uri.parse("content://media/external/audio/albumart/$it") as Any }
        }
    }.flowOn(Dispatchers.Default).state(emptyMap())
    val folders: StateFlow<List<NamedCount>> = dao.folders().state(emptyList())
    // Recently added keeps going: the whole library, newest first (it stopped at 100). Only the Recently
    // added SCREEN subscribes this (the whole library); the Playlists tile uses the cheap count + preview
    // below instead of holding every track just to show "N tracks" and four covers.
    val recentlyAdded = dao.recentlyAdded(Int.MAX_VALUE).state(emptyList())
    val recentCount: StateFlow<Int> = dao.trackCount().state(0)
    val recentPreview: StateFlow<List<Track>> = dao.recentlyAdded(24).state(emptyList())
    /** The whole library, newest first, fetched once for the tile's long-press Auto DJ. */
    suspend fun recentlyAddedNow(): List<Track> = dao.recentlyAddedNow(Int.MAX_VALUE)
    val mostPlayed = dao.mostPlayed(AUTO_PLAYLIST_SIZE).state(emptyList())
    val topMostPlayed = dao.mostPlayed(25).state(emptyList())
    /** The single most-played album and most-played artist, independent of each other, for the Most Played header.
     *  Resolved to the same summaries the Albums/Artists tabs use, so the tiles and their navigation match. */
    val mostPlayedAlbum: StateFlow<AlbumSummary?> =
        dao.mostPlayedAlbum().combine(albums) { top, list -> top?.let { t -> list.firstOrNull { it.albumId == t.id } } }
            .flowOn(Dispatchers.Default).state(null)
    val mostPlayedArtist: StateFlow<ArtistSummary?> =
        dao.mostPlayedArtist().combine(artists) { top, list -> top?.let { t -> list.firstOrNull { it.artist == t.name } } }
            .flowOn(Dispatchers.Default).state(null)
    /** Recently played, library and streamed songs alike (see [com.local.hive.mobile.data.HistoryEntry]). */
    val recentlyPlayed = dao.history(AUTO_PLAYLIST_SIZE).state(emptyList())

    val nowPlaying = app.player.state
    /** The live playing position (see PlayerConnection.position). */
    val position = app.player.position
    /** Installed plugins & per-plugin settings (Visualizer, verified & community plugins). */
    val plugins = app.plugins

    /** Live cover URI for what is playing now (reconciled with Room so tag edits / rescans never leave a stale cover). */
    val nowArtworkUri: StateFlow<String?> = combine(
        nowPlaying.map { it.trackId to it.artworkUri }.distinctUntilChanged(),
        tracks,
        app.albumCovers.hidden,
    ) { (trackId, playerArt), allTracks, hidden ->
        val track = trackId?.let { id -> allTracks.firstOrNull { it.id == id } }
        com.local.hive.mobile.data.NowArtworkResolver.resolve(playerArt, track, hidden)
    }.distinctUntilChanged().state(null)

    /** Colours of what is playing now, for the aura, the accent, and the Cover art theme. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val aura: StateFlow<AuraColors?> = combine(
        nowArtworkUri,
        com.local.hive.mobile.data.AlbumArtFetcher.onlineCoverVersion,
    ) { uri, _ -> uri }
        .mapLatest { uri -> ArtColors.extract(app, uri?.let(android.net.Uri::parse)) }
        .state(null)

    init {
        // The playing cover and those either side of it, decoded at the player's size before a
        // skip, so the big cover is sharp at once instead of a stretched thumbnail first.
        val loader = coil3.SingletonImageLoader.get(app)
        val px = app.resources.displayMetrics.widthPixels.coerceIn(480, 1440)
        viewModelScope.launch {
            combine(
                nowArtworkUri,
                nowPlaying.map { s -> listOfNotNull(s.nextArtworkUri, s.previousArtworkUri) }.distinctUntilChanged(),
            ) { cur, neighbors -> listOfNotNull(cur) + neighbors }
                .distinctUntilChanged()
                .collect { uris ->
                    uris.forEach { uri ->
                        loader.enqueue(
                            coil3.request.ImageRequest.Builder(app)
                                .data(uri)
                                .size(px, px)
                                .precision(coil3.size.Precision.EXACT)
                                .memoryCacheKeyExtra("quality", "hq")
                                .listener(onSuccess = { r, ok ->
                                    noteLoadedCover(r.data, ok.memoryCacheKey, ok.image.width.toLong() * ok.image.height)
                                })
                                .build()
                        )
                    }
                }
        }
    }

    /** Colours of a cover by its address (a streamed album's). */
    suspend fun coverColors(url: String): AuraColors? = ArtColors.extract(app, android.net.Uri.parse(url))

    suspend fun albumColors(albumId: Long): AuraColors? =
        ArtColors.extract(app, android.net.Uri.parse("content://media/external/audio/albumart/$albumId"))
    val link = app.sync.status
    val colors = app.themes.colors

    val scanning = app.scanning

    fun albumTracks(albumId: Long) = dao.albumTracks(albumId)
    fun artistTracks(artist: String) = dao.artistTracks(artist)
    fun genreTracks(genre: String) = dao.genreTracks(genre)
    fun folderTracks(folder: String) = dao.folderTracks(folder)
    /** Songs whose title, artist or album hold every word of [query], in any order, ignoring case, accents and punctuation: all of them, best matches first. */
    suspend fun search(query: String): List<Track> {
        val q = LibrarySort.words(query)
        if (q.isEmpty()) return emptyList()
        val fqStr = LibrarySort.fold(query)
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val library = tracks.value
            val index = searchIndex?.takeIf { it.first === library }?.second
                ?: library.map { LibrarySort.fold("${it.title}\u0000${it.artist}\u0000${it.album}") }.also { searchIndex = library to it }
            val matching = library.indices.filter { LibrarySort.has(index[it], q) }
            matching.map { library[it] }
                .sortedWith(
                    compareByDescending<Track> { t ->
                        val ftitle = LibrarySort.fold(t.title)
                        val fartist = LibrarySort.fold(t.artist)
                        when {
                            ftitle == fqStr -> 6
                            ftitle.startsWith(fqStr) -> 5
                            fartist == fqStr -> 4
                            fartist.startsWith(fqStr) -> 3
                            t.title.split(Regex("[^\\p{L}\\p{N}]+")).any { w -> LibrarySort.fold(w).startsWith(fqStr) } -> 2
                            else -> 1
                        }
                    }
                )
        }
    }
    private var searchIndex: Pair<List<Track>, List<String>>? = null
    suspend fun playStats(trackId: Long) = dao.playStats(trackId)

    /** Every song's play count, keyed by track id — for plugins granted `library.read`. */
    suspend fun allPlayCounts(): Map<Long, Int> = dao.playCounts().associate { it.trackId to it.plays }

    // ---- ratings ----
    val ratings: StateFlow<Map<Long, Float>> = dao.ratings().map { list -> list.associate { it.trackId to it.stars } }.flowOn(Dispatchers.Default).state(emptyMap())
    val topRated = dao.ratedAtLeast(4f).state(emptyList())
    /** Sets a song's stars; 0 clears it. */
    fun rate(trackId: Long, stars: Float) = viewModelScope.launch {
        // Kept to send to Hive on the PC (a cleared one too, as 0 stars), then synced at once.
        dao.upsertRatings(listOf(com.local.hive.mobile.data.Rating(trackId, stars.coerceAtLeast(0f), System.currentTimeMillis(), pending = true)))
        if (app.linkStore.pairing != null) app.sync.syncNow()
    }
    /** On-demand repair: removes star ratings (and embedded POPM/FMPS rating tags) from all songs that aren't liked. */
    fun clearUnlikedRatings(onDone: (String) -> Unit) = viewModelScope.launch {
        val (cleared, files) = runCatching { app.loveFiles.clearUnlikedRatings() }.getOrDefault(0 to 0)
        if (app.linkStore.pairing != null) app.sync.syncNow()
        val msg = when {
            cleared == 0 && files == 0 -> "No unliked songs had ratings"
            files > 0 -> "Cleared ratings on $cleared unliked song(s) ($files file(s) updated)"
            else -> "Cleared ratings on $cleared unliked song(s)"
        }
        onDone(msg)
    }
    // Artist photos from Deezer (keyless, compliant), or the artist's own album covers — both editions.
    suspend fun artistImage(name: String) = app.artistImages.lookup(name)
    /** Artist photos from the internet (true), or the artist's album covers (false). */
    val artistPhotos: StateFlow<Boolean> = app.artistImages.online
    fun setArtistPhotos(on: Boolean) = app.artistImages.setOnline(on)

    // ---- Yearly Wrap: Hive's own when paired, so phone and PC show the same (see WrapVm) ----
    private val wrapVm = WrapVm(app)
    fun wrap(year: Int) = wrapVm.wrap(year)
    suspend fun wrapMonth(year: Int, month: Int) = wrapVm.wrapMonth(year, month)
    fun wrapYears() = wrapVm.wrapYears()
    suspend fun tracksById(ids: List<Long>): List<Track> = dao.tracks(ids).associateBy { it.id }.let { map -> ids.mapNotNull { map[it] } }

    // ---- playback ----

    fun play(tracks: List<Track>, index: Int = 0, fromSearch: Boolean = false) = app.player.play(tracks, index, fromSearch = fromSearch)
    fun shuffle(tracks: List<Track>, fromSearch: Boolean = false) = app.player.play(tracks, shuffle = true, fromSearch = fromSearch)
    fun playNext(tracks: List<Track>) = app.player.playNext(tracks)
    fun addToQueue(tracks: List<Track>) = app.player.addToQueue(tracks)
    val player get() = app.player

    /** Auto DJ's queue grown from [seeds] (see [com.local.hive.mobile.playback.AutoDj]). */
    suspend fun autoDj(seeds: List<Track>): List<Track> {
        val plays = dao.playCounts().associate { it.trackId to it.plays }
        val library = tracks.value.ifEmpty { dao.allTracks() }
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { com.local.hive.mobile.playback.AutoDj.build(seeds, library, plays, lovedIds.value) }
    }

    // ---- backup and restore (see BackupVm) ----
    private val backupVm = BackupVm(app, viewModelScope)
    val restoreOffer = backupVm.restoreOffer
    fun declineRestore() = backupVm.declineRestore()
    val backupStatus = backupVm.backupStatus
    fun refreshBackupStatus() = backupVm.refreshBackupStatus()
    fun backUpNow(onResult: (String) -> Unit) = backupVm.backUpNow(onResult)
    fun verifyBackup(onResult: (String) -> Unit) = backupVm.verifyBackup(onResult)
    fun backUpToCloud(uri: android.net.Uri) = backupVm.backUpToCloud(uri)
    fun stopCloudBackup() = backupVm.stopCloudBackup()
    fun offerPcBackup(onResult: (String?) -> Unit) = backupVm.offerPcBackup(onResult)
    fun offerBackupFile(uri: android.net.Uri, onError: (String) -> Unit) = backupVm.offerBackupFile(uri, onError)
    fun restoreBackup(offer: com.local.hive.mobile.link.PhoneBackup.Offer, onError: (String) -> Unit) = backupVm.restoreBackup(offer, onError)

    // ---- love ----

    fun setLoved(tracks: List<Track>, loved: Boolean) = viewModelScope.launch { app.sync.setLoved(tracks.map { it.id }, loved) }
    /** Album Favorites stay on this phone and never change the songs' Love. Unliking forgets its saved spot so re-liking moves it to the top. */
    fun toggleFavoriteAlbum(album: String, artist: String) = viewModelScope.launch {
        val key = FavoriteAlbum.keyOf(album, artist)
        val tileKey = "album:$key"
        forgetFavoriteOrderKeys(tileKey)
        // Taken out by hand, an album stays out even though it has liked songs.
        if (key in favoriteAlbumKeys.value) dao.deleteFavoriteAlbum(key)
        else dao.upsertFavoriteAlbum(FavoriteAlbum(key, album, artist, System.currentTimeMillis()))
    }

    /** Liked artists and playlists, the most recently liked first (see the Favorites page). */
    val favoriteItems: StateFlow<List<com.local.hive.mobile.data.FavoriteItem>> = dao.favoriteItems().state(emptyList())
    val favoriteItemKeys: StateFlow<Set<String>> = dao.favoriteItems().map { list -> list.mapTo(HashSet()) { it.key } }.state(emptySet())
    /** Likes [item] (an artist or a playlist), or takes the like back. Unliking forgets its saved position so re-liking moves it to the top. */
    fun toggleFavorite(item: com.local.hive.mobile.data.FavoriteItem) = viewModelScope.launch {
        forgetFavoriteOrderKeys(item.key)
        if (item.key in favoriteItemKeys.value) dao.deleteFavoriteItem(item.key)
        else dao.upsertFavoriteItem(item.copy(addedAt = System.currentTimeMillis()))
    }

    /**
     * The Favorites page's squares after the Favorites one: liked playlists, artists and albums
     * together, the most recently liked first. An album shows only while it's on this phone.
     */
    val favoriteTiles: StateFlow<List<FavoriteTile>> = combine(albums, dao.favoriteAlbums(), dao.favoriteItems(), dao.playlists(), app.pcLibrary.playlists) { all, favAlbums, items, mine, onPc ->
        val byKey = all.associateBy { FavoriteAlbum.keyOf(it.album, it.artist) }
        // An artist shows one of their own album covers: their newest album on the phone.
        val coverOf = all.filter { it.artist.isNotBlank() }.groupBy { it.artist.trim().lowercase() }.mapValues { (_, list) -> list.maxByOrNull { it.added }!!.albumId }
        val albumTiles = favAlbums.mapNotNull { f -> byKey[f.key]?.let { a ->
            FavoriteTile("album:" + f.key, a.album, a.artist, android.net.Uri.parse("content://media/external/audio/albumart/${a.albumId}"), "album", "album/${a.albumId}", f.addedAt)
        } }
        // A liked PC playlist is the same playlist as its twin here (playlists sync both ways), so it
        // opens that one; one the PC no longer has, with no twin here, is gone and leaves Favorites.
        val pcIds = onPc.mapTo(HashSet()) { it.id }
        val mineByName = mine.associateBy { it.name.trim().lowercase() }
        val itemTiles = items.mapNotNull {
            val art: Any? = if (it.kind == "artist") coverOf[it.title.trim().lowercase()]?.let { id -> android.net.Uri.parse("content://media/external/audio/albumart/$id") } else it.artwork
            var route = it.route
            if (it.key.startsWith("playlist:pc:")) {
                val twin = mineByName[it.title.trim().lowercase()]
                if (twin != null) route = "userplaylist/${twin.id}"
                else if (onPc.isNotEmpty() && it.key.removePrefix("playlist:pc:") !in pcIds) return@mapNotNull null
            }
            FavoriteTile(it.key, it.title, it.subtitle, art, it.kind, route, it.addedAt)
        }
        (albumTiles + itemTiles).sortedByDescending { it.addedAt }.distinctBy { it.route }
    }.flowOn(Dispatchers.Default).state(emptyList())

    /** A Favorites square's songs, for picking it (an album, an artist, a playlist of yours). */
    suspend fun tracksForTile(tile: FavoriteTile): List<Track> = when {
        tile.route.startsWith("album/") -> tile.route.removePrefix("album/").toLongOrNull()?.let { dao.albumTracks(it).first() }.orEmpty()
        tile.kind == "artist" -> dao.artistTracks(tile.title).first()
        tile.route.startsWith("userplaylist/") -> tile.route.removePrefix("userplaylist/").toLongOrNull()?.let { id -> dao.playlistRows(id).first().mapNotNull { it.track } }.orEmpty()
        tile.route.startsWith("smart/") -> tile.route.removePrefix("smart/").toLongOrNull()?.let { smartTracks(it).first() }.orEmpty()
        else -> emptyList()
    }

    /** An artist's songs, for picking the artist. */
    suspend fun tracksOfArtist(name: String): List<Track> = dao.artistTracks(name).first()

    // ---- the Favorites page's own order ----

    private val searchHistoryStore = com.local.hive.mobile.data.SearchHistoryStore(app)
    val searchHistory: StateFlow<List<String>> = searchHistoryStore.history
    fun recordSearch(query: String) = searchHistoryStore.record(query)
    fun removeSearchHistory(query: String) = searchHistoryStore.remove(query)
    fun clearSearchHistory() = searchHistoryStore.clear()

    private val favoriteOrderPrefs = app.getSharedPreferences("favorites-order", android.content.Context.MODE_PRIVATE)
    private val _favoriteOrder = MutableStateFlow(favoriteOrderPrefs.getString("keys", "").orEmpty().split('\n').filter { it.isNotBlank() })
    /** The squares' order as the user arranged them (keys); squares liked since then come first. */
    val favoriteOrder: StateFlow<List<String>> = _favoriteOrder
    fun setFavoriteOrder(keys: List<String>) {
        _favoriteOrder.value = keys
        favoriteOrderPrefs.edit().putString("keys", keys.joinToString("\n")).apply()
    }
    private fun forgetFavoriteOrderKeys(vararg keys: String) {
        val next = com.local.hive.mobile.data.FavoriteOrderRules.forgetKeys(_favoriteOrder.value, *keys)
        if (next !== _favoriteOrder.value) setFavoriteOrder(next)
    }

    /** Pictures chosen for playlists (see PlaylistImages). */
    val playlistImages: StateFlow<Map<String, String>> = app.playlistImages.images
    fun setPlaylistImage(key: String, picture: android.net.Uri) = viewModelScope.launch { app.playlistImages.set(key, picture) }
    fun removePlaylistImage(key: String) = viewModelScope.launch { app.playlistImages.remove(key) }

    /** Albums whose cover the user cleared, so they fall back to the placeholder (see AlbumCovers). */
    val hiddenAlbumCovers: StateFlow<Set<Long>> = app.albumCovers.hidden
    fun hideAlbumCover(albumId: Long) = app.albumCovers.hide(albumId)
    fun showAlbumCover(albumId: Long) = app.albumCovers.show(albumId)
    // ---- playlists ----

    val playlists: StateFlow<List<PlaylistSummary>> = dao.playlists().state(emptyList())
    fun playlist(id: Long) = dao.playlist(id)
    fun playlistRows(id: Long) = dao.playlistRows(id)


    /** Spotify songs saved without a cover (playlist pages leave them out) get their album's cover, once. */
    fun fillSpotifyCovers(rows: List<com.local.hive.mobile.data.PlaylistRow>) = viewModelScope.launch {
        val bare = rows.mapNotNull { it.stream }.filter { it.key.startsWith("sp:") && it.artworkUrl.isBlank() }
        if (bare.isEmpty()) return@launch
        val covers = runCatching { app.streamingGateway.spotifyCovers(bare.map { it.key.removePrefix("sp:") }) }.getOrDefault(emptyMap())
        val filled = bare.mapNotNull { s -> covers[s.key.removePrefix("sp:")]?.let { s.copy(artworkUrl = it) } }
        if (filled.isNotEmpty()) dao.upsertStreamTracks(filled)
    }

    /** Creates a playlist (optionally with songs) and reports its id. */
    fun createPlaylist(name: String, tracks: List<Track> = emptyList(), source: String = "", sourceUrl: String = "", imageUrl: String = "", onCreated: (Long) -> Unit = {}) =
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val id = dao.createPlaylist(Playlist(name = name.trim().ifBlank { "New playlist" }, createdAt = now, updatedAt = now, source = source, sourceUrl = sourceUrl, imageUrl = imageUrl), tracks.map { it.id })
            onCreated(id)
        }
    fun addToPlaylist(id: Long, tracks: List<Track>) = viewModelScope.launch { dao.addToPlaylist(id, tracks.map { it.id }, System.currentTimeMillis()) }
    fun renamePlaylist(id: Long, name: String) = viewModelScope.launch { if (name.isNotBlank()) dao.renamePlaylist(id, name.trim(), System.currentTimeMillis()) }
    /** Imports an M3U as a playlist; reports how many of its songs the phone has. */
    fun importM3u(name: String, text: String, onDone: (Long?, String) -> Unit) = viewModelScope.launch {
        val entries = com.local.hive.mobile.data.M3u.parse(text)
        if (entries.isEmpty()) { onDone(null, "That file has no songs in it."); return@launch }
        val library = dao.allTracks()
        // Built only if some entry has to be matched by its tags.
        val index by lazy { TrackMatcher.Index(library.map { TrackMatcher.Candidate(it.id.toString(), it.title, it.artist, it.albumArtist, it.durationMs) }) }
        val byId by lazy { library.associateBy { it.id.toString() } }
        val found = com.local.hive.mobile.data.M3u.match(entries, library) { e ->
            if (e.title.isBlank()) null else index.match(e.title, e.artist, "", if (e.seconds > 0) e.seconds * 1000L else 0)?.let { byId[it.key] }
        }.filterNotNull()
        if (found.isEmpty()) { onDone(null, "None of its songs are on this phone."); return@launch }
        val now = System.currentTimeMillis()
        val id = dao.createPlaylist(Playlist(name = name.ifBlank { "Imported playlist" }, createdAt = now, updatedAt = now, source = "M3U"), found.map { it.id })
        onDone(id, "Imported ${found.size} of ${entries.size} songs")
    }
    suspend fun m3uFor(id: Long): String = com.local.hive.mobile.data.M3u.write(dao.playlistRows(id).first().mapNotNull { it.track })

    fun deletePlaylist(id: Long) = viewModelScope.launch { dao.deletePlaylist(id) }
    /** Saves a playlist in a new order, or without a song; [entries] is the whole playlist as it should be. */
    fun setPlaylistEntries(id: Long, entries: List<PlaylistEntry>) = viewModelScope.launch { dao.setPlaylistEntries(id, entries, System.currentTimeMillis()) }

    /** Library songs play from the phone; a streamed song plays through the PC or as a preview. Songs with neither are skipped. */
    private fun mediaFor(row: PlaylistRow): MediaItem? =
        row.track?.toMediaItem() ?: row.stream?.let { s -> streamUri(s)?.let { s.toMediaItem(it) } }
    fun playRows(rows: List<PlaylistRow>, index: Int = 0, shuffle: Boolean = false, fromSearch: Boolean = false) {
        val items = rows.map(::mediaFor)
        app.player.playMedia(items.filterNotNull(), items.take(index).count { it != null }, shuffle, fromSearch = fromSearch)
    }
    fun playNextRows(rows: List<PlaylistRow>) = app.player.playNextMedia(rows.mapNotNull(::mediaFor))
    fun addToQueueRows(rows: List<PlaylistRow>) = app.player.addToQueueMedia(rows.mapNotNull(::mediaFor))

    // ---- Apple Music and Spotify (streamed-song navigation; the service screens live on StreamingVm) ----

    /**
     * Where "Go to album" takes a streamed song: the album on the phone when it's here, the PC's
     * album for a song from the PC, else the album's own Spotify or Apple Music page. Null when none is found.
     */
    suspend fun streamAlbumRoute(s: StreamTrack): String? {
        fun enc(x: String): String = android.net.Uri.encode(x)
        // Prefer the LOCAL copy the phone already has, even for a song playing FROM a service — downloading
        // an album you'd streamed should take you to your own album, not back to the service's page.
        com.local.hive.mobile.data.LocalAlbumMatch.idFor(s.album, s.artist, dao.albums().first())?.let { return "album/$it" }
        // No local copy: the song's own service album page (the now-playing track carries a blank url, so
        // this routes by its am:/sp: key, not s.url).
        if (s.key.startsWith("am:")) app.streamingGateway.appleAlbumOf(s.key.removePrefix("am:"))?.let { return "apple/c?url=" + enc(it) }
        if (s.key.startsWith("sp:")) app.streamingGateway.spotifyAlbumOf(s.key.removePrefix("sp:"))?.let { return "spotify/c?url=" + enc(it) }
        return when {
            s.key.startsWith(com.local.hive.mobile.link.PcLibrary.MEDIA_PREFIX) -> {
                val t = app.pcLibrary.tracks.value.firstOrNull { com.local.hive.mobile.link.PcLibrary.MEDIA_PREFIX + it.id == s.key } ?: return null
                if (t.album.isBlank()) null else "pc/album?key=" + enc((t.albumArtist.ifBlank { t.artist }).lowercase() + "\u0000" + t.album.lowercase())
            }
            "music.apple.com" in s.url && "/album/" in s.url -> (if (s.source == "Spotify") "spotify/c?url=" else "apple/c?url=") + enc(s.url.substringBefore('?'))
            else -> null
        }
    }

    /** Where "Go to artist" takes a streamed song: the service's own artist page (Apple Music or Spotify),
     *  else that artist's songs on the phone, or null when there are none. */
    suspend fun streamArtistRoute(s: StreamTrack): String? {
        // A song playing from a service goes to that service's own artist page.
        if (s.key.startsWith("am:")) app.streamingGateway.appleArtistOf(s.key.removePrefix("am:"))?.let { return "apple/a?url=" + android.net.Uri.encode(it) }
        if (s.key.startsWith("sp:")) app.streamingGateway.spotifyArtistOf(s.key.removePrefix("sp:"))?.let { return "spotify/a?url=" + android.net.Uri.encode(it) }
        val name = s.artist.split(", ", " & ", " feat. ", " ft. ").first().trim()
        val artists = dao.artists().first()
        val hit = artists.firstOrNull { it.artist.equals(s.artist, true) } ?: artists.firstOrNull { it.artist.equals(name, true) } ?: return null
        return "artist/" + android.net.Uri.encode(hit.artist)
    }
    /** Hive on the PC, while reachable; with it, songs the phone lacks play in full. */
    val pcStreams = app.sync.streams
    val youTubeMusic get() = app.youTubeMusic
    /** Whether songs the phone lacks play in full: through the PC, or from YouTube Music directly. */
    val fullSongs = combine(app.sync.streams, app.youTubeMusic.enabled) { pc, yt -> pc?.songs == true || yt }.state(false)

    /** A streamed song plays in full through the PC when it can, else from YouTube Music (never a preview). */
    private fun streamUri(s: StreamTrack): String? =
        when (com.local.hive.mobile.data.streamAudioSource(s.key, app.youTubeMusic.enabled.value, pcStreams.value?.songs == true)) {
            // A library song of Hive's own, kept in a copied playlist, streams as itself from the PC.
            com.local.hive.mobile.data.StreamAudioSource.PcTrack -> app.pcLibrary.trackUrl(s.key.removePrefix("pc:"))
            // Apple Music / Spotify results in Browse stream their audio from YouTube Music too, even with
            // the PC on — Hive only ever uses Apple/Spotify for playlist data, never for audio.
            com.local.hive.mobile.data.StreamAudioSource.YouTubeMusic -> com.local.hive.mobile.data.ytmUriFor(com.local.hive.mobile.data.WantedSong(s.key, s.title, s.artist, s.album, s.durationMs))
            com.local.hive.mobile.data.StreamAudioSource.PcResolve -> pcStreams.value!!.songUrl(s)
            com.local.hive.mobile.data.StreamAudioSource.None -> null
        }
    private var matchIndex: Triple<List<Track>, TrackMatcher.Index, Map<String, Track>>? = null

    /** The library song a streamed song is, when the phone has it. */
    fun localMatch(title: String, artist: String, durationMs: Long): Track? {
        val library = tracks.value
        val index = matchIndex?.takeIf { it.first === library } ?: Triple(
            library,
            TrackMatcher.Index(library.map { TrackMatcher.Candidate(it.id.toString(), it.title, it.artist, it.albumArtist, it.durationMs) }),
            library.associateBy { it.id.toString() },
        ).also { matchIndex = it }
        return index.second.match(title, artist, "", durationMs)?.let { index.third[it.key] }
    }
    fun localMatch(song: StreamTrack) = localMatch(song.title, song.artist, song.durationMs)

    /** Library songs play in full from the phone; the rest play the service's preview, and songs with neither are skipped. */
    private suspend fun streamMedia(songs: List<StreamTrack>): List<MediaItem?> {
        val matched = songs.map { localMatch(it) to it }
        dao.upsertStreamTracks(matched.filter { it.first == null }.map { it.second })
        // A streamed song you own (it matches a local file) plays that file and shows YOUR OWN album art for
        // it — the same cover on the now-playing screen, the bar, and after a restart. The service's high-res
        // cover is deliberately NOT used for an owned song: it was the one picture that disagreed between the
        // matched and unmatched paths, the later Spotify-cover backfill, and a restart, so the cover kept
        // changing for the same song. A song you don't own (streamed in full) still shows the service's cover.
        return matched.map { (local, song) ->
            local?.toMediaItem()
                ?: streamUri(song)?.let { song.toMediaItem(it) }
        }
    }
    fun playStreams(songs: List<StreamTrack>, index: Int = 0, shuffle: Boolean = false, fromSearch: Boolean = false) = viewModelScope.launch {
        val items = streamMedia(songs)
        app.player.playMedia(items.filterNotNull(), items.take(index).count { it != null }, shuffle, fromSearch = fromSearch)
    }
    fun playNextStreams(songs: List<StreamTrack>) = viewModelScope.launch { app.player.playNextMedia(streamMedia(songs).filterNotNull()) }
    fun addToQueueStreams(songs: List<StreamTrack>) = viewModelScope.launch { app.player.addToQueueMedia(streamMedia(songs).filterNotNull()) }

    /** Imports a service's playlist or album as a Hive playlist, with library songs where the phone has them. */
    fun importStreams(name: String, source: String, url: String, artwork: String, songs: List<StreamTrack>, onDone: (Long, String) -> Unit) = viewModelScope.launch {
        val matched = songs.map { localMatch(it) to it }
        val streams = matched.filter { it.first == null }.map { it.second }
        val slots = matched.map { (local, song) -> PlaylistEntry(playlistId = 0, trackId = local?.id ?: 0, position = 0, streamKey = if (local == null) song.key else "") }
        val now = System.currentTimeMillis()
        val id = dao.createImportedPlaylist(
            Playlist(name = name.ifBlank { "$source playlist" }, createdAt = now, updatedAt = now, source = source, sourceUrl = url, imageUrl = artwork),
            slots, streams,
        )
        val inLibrary = matched.count { it.first != null }
        onDone(id, listOfNotNull("$inLibrary from your library", streams.size.takeIf { it > 0 }?.let { "$it streamed in full" }).joinToString(", "))
    }

    val equaliser get() = app.equaliser
    /** The playing song's genre, for the equaliser's "Auto-Select by Genre". */
    val currentGenre = combine(nowPlaying.map { it.trackId }.distinctUntilChanged(), tracks) { id, list -> list.firstOrNull { it.id == id }?.genre.orEmpty() }.distinctUntilChanged().state("")

    // ---- Hive on the PC: its library, streamed ----
    val pcLibrary get() = app.pcLibrary
    val pcTracks = app.pcLibrary.tracks
    fun playPc(tracks: List<com.local.hive.mobile.link.PcTrack>, index: Int = 0, shuffle: Boolean = false) {
        val items = tracks.map { app.pcLibrary.mediaItem(it) }
        app.player.playMedia(items.filterNotNull(), items.take(index).count { it != null }, shuffle)
    }
    fun playNextPc(tracks: List<com.local.hive.mobile.link.PcTrack>) = app.player.playNextMedia(tracks.mapNotNull { app.pcLibrary.mediaItem(it) })
    fun addToQueuePc(tracks: List<com.local.hive.mobile.link.PcTrack>) = app.player.addToQueueMedia(tracks.mapNotNull { app.pcLibrary.mediaItem(it) })

    // ---- remote control of Hive on the PC ----
    suspend fun pcRemoteState(): com.local.hive.mobile.link.RemoteState? = app.sync.pcConnection()?.let { linkClient.remoteState(it) }
    fun pcRemote(command: String, positionMs: Long? = null, volume: Double? = null) = viewModelScope.launch {
        runCatching { app.sync.pcConnection()?.let { linkClient.remote(it, command, positionMs, volume) } }
    }

    /** Takes over what the PC is playing: the phone's copy if it has one, else streamed from Hive; then the PC pauses. */
    fun playPcHere(state: com.local.hive.mobile.link.RemoteState, onDone: (String) -> Unit) = viewModelScope.launch {
        val local = dao.trackForPc(state.id)
        // The PC says enough about the song to stream it, even before the PC library has been fetched.
        val item = local?.toMediaItem() ?: app.pcLibrary.mediaItem(
            com.local.hive.mobile.link.PcTrack(id = state.id, title = state.title, artist = state.artist, album = state.album, duration = state.duration, cover = state.cover),
        )
        if (item == null) { onDone("This song can't play on the phone"); return@launch }
        app.player.playMedia(listOf(item), startPositionMs = state.position)
        pcRemote("pause")
        onDone(if (local != null) "Playing your copy here" else "Playing here, streamed from your PC")
    }

    // ---- Hive's playlists from the PC ----
    val pcPlaylists = app.pcLibrary.playlists
    /** The phone's playlists and Hive's are one set (see [com.local.hive.mobile.link.PlaylistSync]). */
    val playlistSyncActive = app.playlistSync.active

    /** A streamed song from a PC playlist, as the phone keeps such songs. */
    fun pcStream(s: com.local.hive.mobile.link.PcPlaylistSong) = StreamTrack(
        key = s.key, source = if (s.key.startsWith("am:")) "Apple Music" else "Spotify", title = s.title, artist = s.artist, album = s.album,
        durationMs = s.duration, artworkUrl = app.pcLibrary.coverFor(s.cover).orEmpty(), previewUrl = "", url = "",
    )

    /** The phone's own copies of a PC playlist's songs, in its order: one lookup for the whole list. */
    suspend fun localsFor(songs: List<com.local.hive.mobile.link.PcPlaylistSong>): List<Track?> {
        val ids = songs.filter { it.kind == "track" }.map { it.id }.distinct()
        val copies = HashMap<String, Track>()
        // SQLite takes up to 999 values in one IN (...).
        ids.chunked(900).forEach { chunk -> dao.tracksForPc(chunk).forEach { copies.putIfAbsent(it.pcId, it.track) } }
        return songs.map { s -> if (s.kind == "track") copies[s.id] else localMatch(s.title, s.artist, s.duration) }
    }

    /** A PC playlist's rows as last shown, so opening it again shows them at once. */
    val pcPlaylistRows = java.util.concurrent.ConcurrentHashMap<String, List<Pair<Track?, StreamTrack>>>()

    private suspend fun pcPlaylistMedia(songs: List<com.local.hive.mobile.link.PcPlaylistSong>): List<MediaItem?> {
        val byId = app.pcLibrary.tracks.value.associateBy { it.id }
        val locals = localsFor(songs)
        return songs.mapIndexed { i, s ->
            locals[i]?.toMediaItem() ?: if (s.kind == "track") byId[s.id]?.let { app.pcLibrary.mediaItem(it) }
            else pcStream(s).let { st -> streamUri(st)?.let { st.toMediaItem(it) } }
        }
    }
    fun playPcPlaylist(songs: List<com.local.hive.mobile.link.PcPlaylistSong>, index: Int = 0, shuffle: Boolean = false) = viewModelScope.launch {
        val items = pcPlaylistMedia(songs)
        app.player.playMedia(items.filterNotNull(), items.take(index).count { it != null }, shuffle)
    }

    /** Copies a PC playlist to the phone: the phone's own copies where it has them, the rest kept as streamed songs. */
    fun copyPcPlaylist(p: com.local.hive.mobile.link.PcPlaylist, onDone: (Long, String) -> Unit) = viewModelScope.launch {
        val byId = app.pcLibrary.tracks.value.associateBy { it.id }
        val slots = mutableListOf<PlaylistEntry>(); val streams = mutableListOf<StreamTrack>(); var local = 0
        val locals = localsFor(p.songs)
        for ((i, s) in p.songs.withIndex()) {
            val mine = locals[i]
            when {
                mine != null -> { slots += PlaylistEntry(playlistId = 0, trackId = mine.id, position = 0); local++ }
                s.kind == "stream" -> { val st = pcStream(s); streams += st; slots += PlaylistEntry(playlistId = 0, trackId = 0, position = 0, streamKey = st.key) }
                else -> byId[s.id]?.let { t -> val st = StreamTrack("pc:${t.id}", "Hive", t.title, t.artist, t.album, t.duration, app.pcLibrary.coverUrl(t).orEmpty(), "", ""); streams += st; slots += PlaylistEntry(playlistId = 0, trackId = 0, position = 0, streamKey = st.key) }
            }
        }
        val now = System.currentTimeMillis()
        val id = dao.createImportedPlaylist(Playlist(name = p.name, createdAt = now, updatedAt = now, source = "Hive on your PC"), slots, streams)
        onDone(id, "$local of ${p.songs.size} songs are on this phone; the rest play through Hive on your PC")
    }

    val sleep = app.player.sleep
    fun setSleepTimer(minutes: Int) = app.player.setSleepTimer(minutes)
    fun sleepAtEndOfSong() = app.player.sleepAtEndOfSong()
    fun cancelSleepTimer() = app.player.cancelSleepTimer()
    fun toggleLoved(trackId: Long) = viewModelScope.launch { app.sync.setLoved(listOf(trackId), trackId !in lovedIds.value) }

    /** Likes for streamed songs, by StreamLoves key. */
    val streamLikes = app.streamLoves.loves

    /**
     * The heart for what's playing, the same on the player, the lock screen and
     * the notification: a library song's Love, a streamed song's like (shared
     * with Hive on the PC), or null for radio and podcasts.
     */
    val nowLoved: StateFlow<Boolean?> = combine(app.player.state, lovedIds, streamLikes, app.pcLibrary.lovedIds) { now, loved, likes, pc ->
        if (now.mediaId?.startsWith(com.local.hive.mobile.link.PcLibrary.MEDIA_PREFIX) == true) viewModelScope.launch { app.pcLibrary.load() }
        com.local.hive.mobile.data.heartFor(now.mediaId, now.title, now.artist, loved, likes, pc)
    }.state(null)

    /** Likes a streamed song (shared with Hive on the PC). */
    fun likeStream(s: StreamTrack) = app.sync.setStreamLoved(s.title, s.artist, s.album, s.durationMs, s.artworkUrl, s.key, true)
    fun setStreamLiked(s: StreamTrack, liked: Boolean) = app.sync.setStreamLoved(s.title, s.artist, s.album, s.durationMs, s.artworkUrl, s.key, liked)

    fun toggleNowLoved() {
        val now = player.state.value
        val loved = nowLoved.value ?: return
        val id = now.mediaId?.substringAfterLast('|')?.toLongOrNull()
        if (id != null) toggleLoved(id)
        else app.sync.setStreamLoved(now.title, now.artist, now.album, now.durationMs, now.artworkUri.orEmpty(), now.mediaId ?: return, !loved)
    }

    // ---- library ----

    fun rescan() = app.requestRescan(delayMs = 0)

    /** The whole library in numbers, for Settings › Library. */
    data class LibraryInfo(val songs: Int, val albums: Int, val artists: Int, val lengthMs: Long, val bytes: Long, val formats: List<Pair<String, Int>>, val lossless: Int)
    val libraryInfo: StateFlow<LibraryInfo?> = tracks.map { list ->
        LibraryInfo(
            songs = list.size, albums = list.distinctBy { it.albumId }.size, artists = list.mapTo(HashSet()) { it.displayAlbumArtist.lowercase() }.size,
            lengthMs = list.sumOf { it.durationMs }, bytes = list.sumOf { it.sizeBytes },
            formats = list.groupingBy { it.fileName.substringAfterLast('.', "?").uppercase() }.eachCount().entries.sortedByDescending { it.value }.map { it.key to it.value },
            lossless = list.count { it.fileName.substringAfterLast('.', "").lowercase() in com.local.hive.mobile.data.SmartPlaylist.LOSSLESS },
        )
    }.flowOn(Dispatchers.Default).state(null)

    // ---- editing tags and covers (see TagEditVm) ----
    private val tagEdit = TagEditVm(app, viewModelScope)
    fun saveEdits(edits: Map<Track, com.local.hive.mobile.data.TagEdit>, covers: com.local.hive.mobile.data.CoverEdit? = null, onDone: (String) -> Unit) = tagEdit.saveEdits(edits, covers, onDone)
    suspend fun pictures(track: Track) = tagEdit.pictures(track)
    suspend fun fullCover(track: Track): ByteArray? = tagEdit.fullCover(track)
    fun savePicture(bytes: ByteArray, name: String, onDone: (String) -> Unit) = tagEdit.savePicture(bytes, name, onDone)
    suspend fun download(url: String): ByteArray? = tagEdit.download(url)

    // ---- per-song start/stop trim (play only a slice of the file; see [com.local.hive.mobile.data.SongTrim]) ----
    /** The song's current start and stop, as friendly m:ss text for the editor (blank when unset). */
    suspend fun trimText(trackId: Long): Pair<String, String> =
        dao.trim(trackId)?.let { com.local.hive.mobile.data.SongTrim.display(it.startMs) to com.local.hive.mobile.data.SongTrim.display(it.endMs) } ?: ("" to "")

    /**
     * Validates and saves (or clears, when blank/no-op) the song's start/stop, then sends the same slice to
     * Hive on the PC as a `START_TIME`/`END_TIME` tag edit (the trim travels on the ordinary tag-edit pipe;
     * see [TagEditVm]/`PcEdits`). The row is marked `pending` so a sync can't overwrite it before the PC has
     * it. [onDone] gets the validation error, else a confirmation.
     */
    fun setTrim(track: Track, startText: String, endText: String, onDone: (String) -> Unit) = viewModelScope.launch {
        com.local.hive.mobile.data.SongTrim.validate(startText, endText, track.durationMs)?.let { onDone(it); return@launch }
        val trim = com.local.hive.mobile.data.SongTrim.from(startText, endText, track.durationMs)
        val now = System.currentTimeMillis()
        val message: String
        if (trim == null) {
            // Nothing to trim. If a trim existed, hold the clear as a (0, 0) pending row so it reaches the PC
            // instead of the PC's old value re-adopting on the next sync; if there was never one, do nothing.
            if (dao.trim(track.id) == null) { onDone("Plays the whole song"); return@launch }
            dao.upsertTrim(com.local.hive.mobile.data.TrackTrim(track.id, 0L, 0L, now, pending = true))
            message = "Start/stop cleared — plays the whole song"
        } else {
            dao.upsertTrim(com.local.hive.mobile.data.TrackTrim(track.id, trim.startMs, trim.endMs, now, pending = true))
            val from = com.local.hive.mobile.data.SongTrim.display(trim.startMs).ifBlank { "the start" }
            val to = com.local.hive.mobile.data.SongTrim.display(trim.endMs).ifBlank { "the end" }
            message = "Plays $from to $to"
        }
        // Carry the trim to the PC on the next sync (blank clears the PC's tag). PcEdits no-ops when unpaired.
        val edit = com.local.hive.mobile.data.TagEdit(
            startTime = com.local.hive.mobile.data.SongTrim.tagValue(trim?.startMs ?: 0L),
            endTime = com.local.hive.mobile.data.SongTrim.tagValue(trim?.endMs ?: 0L),
        )
        app.pcEdits.addTags(mapOf(track.id to edit))
        app.sync.matchAgainNextSync()
        if (app.linkStore.pairing != null) viewModelScope.launch { kotlinx.coroutines.delay(3_000); app.sync.syncNow() }
        onDone(message)
    }
    // ---- compliant, keyless discovery (metadata, covers, lyrics, radio, podcasts) — both editions ----
    // Lives in its own holder [DiscoveryVm] now; MainViewModel delegates so screens keep calling
    // vm.searchAlbums / vm.radio / vm.podcasts / … unchanged while the concern leaves this file.
    val discovery = DiscoveryVm(app)
    suspend fun searchAlbums(query: String) = discovery.searchAlbums(query)
    suspend fun searchAlbums(artist: String, album: String) = discovery.searchAlbums(artist, album)
    suspend fun albumDetails(id: String) = discovery.albumDetails(id)
    suspend fun searchCovers(query: String) = discovery.searchCovers(query)
    suspend fun searchCovers(artist: String, album: String, title: String = "") = discovery.searchCovers(artist, album, title)
    suspend fun albumYear(artist: String, album: String): Int? = discovery.albumYear(artist, album)
    suspend fun setAlbumYear(albumId: Long, year: Int) = dao.setAlbumYear(albumId, year)
    suspend fun lyrics(now: com.local.hive.mobile.playback.NowPlaying) = discovery.lyrics(now)
    suspend fun saveOwnLyrics(artist: String, title: String, text: String) = discovery.saveOwnLyrics(artist, title, text)
    val radio get() = discovery.radio
    val savedStations get() = discovery.savedStations
    fun toggleStation(s: com.local.hive.mobile.discovery.Station) = discovery.toggleStation(s)
    fun playStation(s: com.local.hive.mobile.discovery.Station) = discovery.playStation(s)
    val podcasts get() = discovery.podcasts
    val podcastSubscriptions get() = discovery.podcastSubscriptions
    val podcastProgress get() = discovery.podcastProgress
    fun togglePodcast(p: com.local.hive.mobile.discovery.Podcast) = discovery.togglePodcast(p)
    fun markEpisode(e: com.local.hive.mobile.discovery.Episode, played: Boolean) = discovery.markEpisode(e, played)
    /** Plays an episode, then the older ones after it, as a podcast app does. */
    fun playEpisodes(episodes: List<com.local.hive.mobile.discovery.Episode>, index: Int) = discovery.playEpisodes(episodes, index)

    suspend fun track(id: Long) = dao.track(id)


    // ---- smart playlists ----

    val smartPlaylists = app.smartPlaylists.list
    fun saveSmartPlaylist(p: com.local.hive.mobile.data.SmartPlaylist) = app.smartPlaylists.save(p)
    fun deleteSmartPlaylist(id: Long) = app.smartPlaylists.delete(id)

    /** What a smart playlist holds now, kept up to date with the library, ratings, plays and Favorites. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun smartTracks(id: Long): Flow<List<Track>> = combine(smartPlaylists, tracks, ratings, lovedIds) { list, library, stars, loved -> SmartInput(list.firstOrNull { it.id == id }, library, stars, loved) }
        .mapLatest { input ->
            val p = input.playlist ?: return@mapLatest emptyList()
            val plays = dao.playCounts().associate { it.trackId to it.plays }
            kotlinx.coroutines.withContext(Dispatchers.Default) { p.select(input.library, plays, input.ratings, input.loved) }
        }
    private data class SmartInput(val playlist: com.local.hive.mobile.data.SmartPlaylist?, val library: List<Track>, val ratings: Map<Long, Float>, val loved: Set<Long>)

    // ---- playlist extras ----

    /** A copy of a playlist, every slot in order, named "… copy". */
    fun duplicatePlaylist(id: Long, onCreated: (Long) -> Unit) = viewModelScope.launch {
        val p = dao.playlist(id).first() ?: return@launch
        val rows = dao.playlistRows(id).first()
        val now = System.currentTimeMillis()
        val copy = dao.createImportedPlaylist(p.copy(id = 0, name = "${p.name} copy", createdAt = now, updatedAt = now), rows.map { it.entry }, emptyList())
        onCreated(copy)
    }

    /** A photo from the phone as the playlist's picture (copied into Hive's files), or none. */
    fun setPlaylistPhoto(id: Long, photo: android.net.Uri?) = viewModelScope.launch {
        val dir = java.io.File(app.filesDir, "playlist-photos").apply { mkdirs() }
        dir.listFiles { f -> f.name.startsWith("$id-") }?.forEach { it.delete() }
        val url = photo?.let { uri ->
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val f = java.io.File(dir, "$id-${System.currentTimeMillis()}.jpg")
                    app.contentResolver.openInputStream(uri)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
                    android.net.Uri.fromFile(f).toString()
                }.getOrNull()
            }
        }.orEmpty()
        dao.setPlaylistImage(id, url, System.currentTimeMillis())
    }

    // ---- Hive Link ----

    private val _discovered = MutableStateFlow<List<DiscoveredHive>>(emptyList())
    val discovered = _discovered.asStateFlow()
    private val _discovering = MutableStateFlow(false)
    val discovering = _discovering.asStateFlow()
    private val linkClient = HiveLinkClient()

    fun discover() = viewModelScope.launch {
        _discovering.value = true
        try { _discovered.value = linkClient.discover() } finally { _discovering.value = false }
    }

    private val _pairing = MutableStateFlow(false)
    val pairing = _pairing.asStateFlow()
    private val _pairError = MutableStateFlow<String?>(null)
    val pairError = _pairError.asStateFlow()

    /** Pairs in the ViewModel's scope, so the request outlives the pairing card it came from. */
    fun pair(host: String, port: Int, code: String) = viewModelScope.launch {
        _pairing.value = true
        _pairError.value = null
        try {
            _pairError.value = app.sync.pair(host.trim(), port, code).exceptionOrNull()?.let { it.message ?: "Pairing failed." }
        } finally {
            _pairing.value = false
        }
    }

    fun unpair() = viewModelScope.launch { setSongSync(false); app.sync.unpair() }
    fun syncNow() = viewModelScope.launch { app.sync.syncNow() }

    // ---- connect automatically ----

    private val _autoConnect = MutableStateFlow(app.linkStore.autoConnect)
    val autoConnect: StateFlow<Boolean> = _autoConnect.asStateFlow()
    private val _betaUpdates = MutableStateFlow(app.linkStore.betaUpdates)
    val betaUpdates: StateFlow<Boolean> = _betaUpdates.asStateFlow()
    /** Whether this edition updates itself (Hive Mobile) or not (Hive Clean, the Play Store build). */
    val selfUpdates: Boolean get() = app.selfUpdates
    fun setBetaUpdates(on: Boolean) {
        app.linkStore.betaUpdates = on
        _betaUpdates.value = on
        // Check straight away so turning it on finds a newer beta build (or turning it off re-checks stable).
        if (app.selfUpdates) app.appUpdater.checkAnywhere(force = true)
    }
    fun setAutoConnect(on: Boolean) {
        app.linkStore.autoConnect = on
        _autoConnect.value = on
        if (on) viewModelScope.launch { app.sync.autoConnect() }
    }

    // ---- song sync ----

    val songSync = app.songSync.state

    /** This phone's own numbers for the developer menu (nothing leaves the phone). */
    suspend fun developerStats(): DevStats = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val tracks = dao.allTracks()
        val loves = dao.allLove()
        val root = runCatching { com.local.hive.mobile.link.FileMirror(app).root() }.getOrNull()
        val bin = root?.let { java.io.File(it, com.local.hive.mobile.link.FileMirror.DELETED_FOLDER) }?.takeIf { it.isDirectory }
        val binFiles = bin?.walkTopDown()?.filter { it.isFile && it.name != ".nomedia" }?.toList().orEmpty()
        val rt = Runtime.getRuntime()
        DevStats(
            songs = tracks.size,
            librarySizeBytes = tracks.sumOf { it.sizeBytes },
            loved = loves.count { it.loved },
            lovesWaiting = loves.count { it.pending },
            playsWaiting = runCatching { dao.unsentPlays().size }.getOrDefault(-1),
            playsTotal = runCatching { dao.playCounts().sumOf { it.plays } }.getOrDefault(-1),
            mirrorFolder = root?.path ?: "Not set",
            mirrorAgreed = runCatching { com.local.hive.mobile.link.FileMirror(app).ledger().size }.getOrDefault(-1),
            deletedKept = binFiles.size,
            deletedKeptBytes = binFiles.sumOf { it.length() },
            memoryUsedMb = ((rt.totalMemory() - rt.freeMemory()) / 1_048_576).toInt(),
            memoryMaxMb = (rt.maxMemory() / 1_048_576).toInt(),
        )
    }
    /** Songs deleted on one side, waiting for the user's decision (see [DeletionsSheet]). */
    val deletions = app.songSync.deletions
    val songSyncOps get() = app.songSync
    /** Set when the deleted-songs notification is tapped. */
    val openDeletions = MutableStateFlow(false)
    /** Bumped to send the UI back to the home screen (e.g. unlocking the phone from the lock player). */
    val goHomeTick = MutableStateFlow(0)
    fun goHome() { goHomeTick.value++ }
    /** A Spotify/Apple Music link to open — set from a tapped web link or a shared link; cleared once shown. */
    val openLink = MutableStateFlow<String?>(null)
    private val _songSyncOn = MutableStateFlow(app.linkStore.songSync)
    val songSyncOn: StateFlow<Boolean> = _songSyncOn.asStateFlow()
    fun checkSongs() = viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) { app.songSync.check() }
    fun setSongSync(on: Boolean) {
        app.linkStore.songSync = on
        _songSyncOn.value = on
        if (on) com.local.hive.mobile.link.SongSync.schedule(app, now = true) else com.local.hive.mobile.link.SongSync.cancel(app)
    }
    fun syncSongsNow() {
        if (!app.linkStore.songSync) {
            app.linkStore.songSync = true
            _songSyncOn.value = true
        }
        com.local.hive.mobile.link.SongSync.schedule(app, now = true, allowMetered = true)
    }

    // ---- theme ----

    val themeName = app.themes.name
    val themes get() = app.themes
    val themePacks get() = app.themes.packs
    fun applyTheme(p: com.local.hive.mobile.ui.theme.ThemePack) = if (p.name == com.local.hive.mobile.ui.theme.ThemeStore.COVER_ART) app.themes.reset() else app.themes.apply(p.css, p.name)

    companion object {
        const val AUTO_PLAYLIST_SIZE = 100
    }
}

/** A square on the Favorites page: a liked album, artist or playlist, and the route that opens it. */
data class FavoriteTile(val key: String, val title: String, val subtitle: String, val art: Any?, val kind: String, val route: String, val addedAt: Long)

data class DevStats(
    val songs: Int, val librarySizeBytes: Long, val loved: Int, val lovesWaiting: Int, val playsWaiting: Int, val playsTotal: Int,
    val mirrorFolder: String, val mirrorAgreed: Int, val deletedKept: Int, val deletedKeptBytes: Long,
    val memoryUsedMb: Int, val memoryMaxMb: Int,
)
