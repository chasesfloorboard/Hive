package com.local.hive.mobile.discovery

import com.local.hive.mobile.data.containment
import com.local.hive.mobile.data.firstArtist
import com.local.hive.mobile.data.normalise
import com.local.hive.mobile.data.similarity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs

/** A song's or album's page on Apple Music and on Spotify, and a song.link page that opens on any service. */
data class MusicLinks(val apple: String? = null, val spotify: String? = null, val anyService: String? = null)

/**
 * Finds the real Apple Music and Spotify pages for a song or album in the library, so Share can send a
 * friend a link that opens it (not a search). Both editions: it only looks a link up, it imports nothing.
 * Apple's public iTunes Search finds the Apple Music page; Odesli (song.link, free, no key) turns that into
 * the Spotify page.
 */
class MusicLinkFinder(
    private val http: OkHttpClient = com.local.hive.mobile.data.defaultHttp(),
    private val itunes: String = "https://itunes.apple.com",
    private val odesli: String = "https://api.song.link",
    private val country: String = Locale.getDefault().country.ifBlank { "US" },
) {
    private val cache = HashMap<String, MusicLinks>()

    suspend fun song(artist: String, title: String, album: String, durationMs: Long): MusicLinks =
        cached("s\u0000$artist\u0000$title\u0000$album") {
            val hits = MusicLinkParse.itunes(get("$itunes/search?media=music&entity=song&limit=15&country=${enc(country)}&term=${enc(artist + " " + title)}"), album = false)
            val apple = MusicLinkParse.pickSong(hits, artist, title, album, durationMs)?.url
            withService(apple)
        }

    suspend fun album(artist: String, album: String): MusicLinks =
        cached("a\u0000$artist\u0000$album") {
            val hits = MusicLinkParse.itunes(get("$itunes/search?media=music&entity=album&limit=15&country=${enc(country)}&term=${enc(artist + " " + album)}"), album = true)
            val apple = MusicLinkParse.pickAlbum(hits, artist, album)?.url
            withService(apple)
        }

    /** Both services' pages from one service's page (a streamed song's own Spotify or Apple Music link). */
    suspend fun fromLink(url: String): MusicLinks = cached("u\u0000$url") { odesliFor(url) }

    private suspend fun withService(apple: String?): MusicLinks {
        if (apple == null) return MusicLinks()
        val other = runCatching { odesliFor(apple) }.getOrNull()
        return MusicLinks(apple = apple, spotify = other?.spotify, anyService = other?.anyService)
    }

    private suspend fun odesliFor(url: String): MusicLinks =
        MusicLinkParse.odesli(get("$odesli/v1-alpha.1/links?userCountry=${enc(country)}&url=${enc(url)}"))

    private suspend fun cached(key: String, find: suspend () -> MusicLinks): MusicLinks {
        synchronized(cache) { cache[key] }?.let { return it }
        val found = runCatching { find() }.getOrDefault(MusicLinks())
        // Only a found link is kept: a failed lookup (offline, rate-limited) is tried again next time.
        if (found.apple != null || found.spotify != null) synchronized(cache) { cache[key] = found }
        return found
    }

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            r.body.string()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}

/** The parsing and matching, apart from the network so it can be tested. */
object MusicLinkParse {
    private val json = Json { ignoreUnknownKeys = true }

    data class Hit(val artist: String, val title: String, val album: String, val durationMs: Long, val url: String)

    /** iTunes Search results: songs (their own page) or albums (the album page). */
    fun itunes(body: String, album: Boolean): List<Hit> {
        val results = runCatching { json.parseToJsonElement(body) as JsonObject }.getOrNull()?.get("results") as? JsonArray ?: return emptyList()
        return results.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val url = s(if (album) "collectionViewUrl" else "trackViewUrl").ifBlank { return@mapNotNull null }
            Hit(s("artistName"), s("trackName"), s("collectionName"), s("trackTimeMillis").toLongOrNull() ?: 0L, appleUrl(url))
        }
    }

    /** The song itself: same title and artist; then the closest length, then the same album. */
    fun pickSong(hits: List<Hit>, artist: String, title: String, album: String, durationMs: Long): Hit? =
        hits.filter { sameName(it.title, title) && sameArtist(it.artist, artist) }
            .minByOrNull { h ->
                val off = if (durationMs > 0 && h.durationMs > 0) abs(h.durationMs - durationMs) / 1000.0 else 5.0
                off - (if (album.isNotBlank()) similarity(h.album, album) * 10 else 0.0)
            }

    fun pickAlbum(hits: List<Hit>, artist: String, album: String): Hit? =
        hits.filter { sameName(it.album, album) && sameArtist(it.artist, artist) }
            .maxByOrNull { similarity(it.album, album) }

    /** Odesli's answer: the Spotify and Apple Music pages, and its own page that opens on any service. */
    fun odesli(body: String): MusicLinks {
        val o = runCatching { json.parseToJsonElement(body) as JsonObject }.getOrNull() ?: return MusicLinks()
        val links = o["linksByPlatform"] as? JsonObject
        fun url(platform: String) = ((links?.get(platform) as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull
        return MusicLinks(
            apple = url("appleMusic")?.let(::appleUrl),
            spotify = url("spotify"),
            anyService = (o["pageUrl"] as? JsonPrimitive)?.contentOrNull,
        )
    }

    /** Apple's links carry a tracking parameter (uo=4); a link to send a friend doesn't need it. */
    fun appleUrl(url: String): String {
        val q = url.indexOf('?')
        if (q < 0) return url
        val kept = url.substring(q + 1).split('&').filter { it.isNotBlank() && !it.startsWith("uo=") }
        return url.substring(0, q) + if (kept.isEmpty()) "" else "?" + kept.joinToString("&")
    }

    private fun sameName(found: String, wanted: String): Boolean =
        normalise(found) == normalise(wanted) || similarity(found, wanted) >= 0.8

    private fun sameArtist(found: String, wanted: String): Boolean =
        containment(firstArtist(wanted), found) >= 0.75 || containment(firstArtist(found), wanted) >= 0.75
}
