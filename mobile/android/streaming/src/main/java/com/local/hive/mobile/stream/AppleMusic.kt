package com.local.hive.mobile.stream
import com.local.hive.mobile.data.defaultHttp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** A playlist or album on Apple Music. */
data class AmCard(val kind: String, val id: String, val name: String, val curator: String, val artwork: String, val url: String, val aspect: Float = 1f)

/** A song on Apple Music; [previewUrl] is its 30-second preview, when Apple has one. */
data class AmSong(
    val appleId: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artwork: String,
    val url: String,
    val previewUrl: String = "",
    val year: String = "",
    val genre: String = "",
)

/** A Browse shelf: either cards (playlists, albums) or songs. */
data class AmShelf(val title: String, val cards: List<AmCard> = emptyList(), val songs: List<AmSong> = emptyList(), val hero: Boolean = false)

data class AmCollection(
    val kind: String,
    val id: String,
    val storefront: String,
    val name: String,
    val curator: String,
    val description: String,
    val artwork: String,
    val url: String,
    val songs: List<AmSong>,
    val more: List<AmCard>,
)

data class AmSearch(val playlists: List<AmCard>, val albums: List<AmCard>, val songs: List<AmSong> = emptyList(), val artists: List<AmArtistCard> = emptyList())

/** An artist as a search result or a "similar artists" bubble. */
data class AmArtistCard(val id: String, val name: String, val artwork: String, val url: String)

/** An artist's page: top songs, then shelves of albums, singles, playlists and similar artists. */
data class AmArtist(val name: String, val artwork: String, val url: String, val songs: List<AmSong>, val shelves: List<AmShelf>, val similar: List<AmArtistCard>)

/**
 * Hive's Apple Music browser, as on the PC: Apple Music's public web pages
 * (what music.apple.com shows signed-out visitors) for Browse, search,
 * playlists and albums, and 30-second previews from Apple's public iTunes
 * lookup API. No Apple ID is used, so full songs can't be streamed from
 * Apple: Hive plays matching songs from the library and previews for the rest.
 */
class AppleMusic(private val http: OkHttpClient = defaultHttp()) {
    private var browseCache: Triple<String, Long, List<AmShelf>>? = null

    suspend fun browse(storefront: String = "us"): List<AmShelf> {
        val sf = storefrontOf(storefront)
        browseCache?.let { (cachedSf, at, shelves) -> if (cachedSf == sf && System.currentTimeMillis() - at < 30 * 60_000) return shelves }
        val shelves = parseBrowse(getText("https://music.apple.com/$sf/browse"))
        browseCache = Triple(sf, System.currentTimeMillis(), shelves)
        return shelves
    }

    suspend fun search(term: String, storefront: String = "us"): AmSearch {
        val q = term.trim().take(100)
        if (q.isEmpty()) return AmSearch(emptyList(), emptyList())
        return parseSearch(getText("https://music.apple.com/${storefrontOf(storefront)}/search?term=${URLEncoder.encode(q, "UTF-8")}"))
    }

    /**
     * The release year of an album, from the iTunes Search catalogue, for services that don't give one
     * (Spotify's public pages). Matched to the SAME album and artist — exact album name and a real artist
     * overlap — so it borrows a year, never a different release's; returns "" when it can't be sure.
     */
    suspend fun albumYear(artist: String, album: String): String {
        if (artist.isBlank() || album.isBlank()) return ""
        val term = URLEncoder.encode("$artist ${album.substringBefore(" - ")}", "UTF-8")
        val body = runCatching { getText("https://itunes.apple.com/search?entity=album&limit=15&term=$term") }.getOrNull() ?: return ""
        val results = runCatching { Json.parseToJsonElement(body).obj?.get("results")?.arr }.getOrNull().orEmpty().mapNotNull { it.obj }
        val wanted = com.local.hive.mobile.data.normalise(album.replace(Regex("""\s+-\s+(single|ep)$""", RegexOption.IGNORE_CASE), ""))
        val hit = results.firstOrNull { r ->
            com.local.hive.mobile.data.normalise(r.str("collectionName").orEmpty()) == wanted &&
                com.local.hive.mobile.data.containment(com.local.hive.mobile.data.firstArtist(artist), r.str("artistName").orEmpty()) >= 0.5
        } ?: return ""
        return hit.str("releaseDate")?.take(4).orEmpty()
    }

    /** An artist by their music.apple.com link. */
    suspend fun artist(url: String): AmArtist {
        val m = Regex("""^https://music\.apple\.com/([a-z]{2})/artist/(?:[^/?#]+/)?(\d+)""", RegexOption.IGNORE_CASE).find(url.trim()) ?: throw IOException("Enter a music.apple.com artist link.")
        val (sf, id) = m.destructured
        return parseArtist(getText("https://music.apple.com/${sf.lowercase()}/artist/x/$id"), "https://music.apple.com/${sf.lowercase()}/artist/$id") ?: throw IOException("Apple Music didn't share this artist.")
    }

    /** A playlist or album by its music.apple.com link, with previews filled in. */
    suspend fun collection(url: String): AmCollection {
        val ref = parseUrl(url) ?: throw IOException("Enter a music.apple.com playlist or album link.")
        val page = parseCollection(getText("https://music.apple.com/${ref.storefront}/${ref.kind}/x/${ref.id}"), ref)
            ?: throw IOException("Apple Music did not share this ${ref.kind} publicly.")
        return page.copy(songs = withPreviews(page.songs, ref.storefront))
    }

    /** Fills previews, album, year and genre from the iTunes lookup API, up to 150 songs a call. */
    suspend fun withPreviews(songs: List<AmSong>, storefront: String = "us"): List<AmSong> {
        val out = songs.toMutableList()
        for (start in songs.indices step 150) {
            val batch = songs.subList(start, minOf(songs.size, start + 150))
            val found = runCatching {
                val results = Json.parseToJsonElement(getText("https://itunes.apple.com/lookup?id=${batch.joinToString(",") { it.appleId }}&country=${storefrontOf(storefront)}"))
                    .obj?.get("results")?.arr.orEmpty()
                results.mapNotNull { r -> r.obj?.let { o -> o.str("trackId")?.let { it to o } } }.toMap()
            }.getOrDefault(emptyMap())
            batch.forEachIndexed { i, s ->
                val r = found[s.appleId] ?: return@forEachIndexed
                out[start + i] = s.copy(
                    previewUrl = r.str("previewUrl")?.takeIf { it.startsWith("https://") } ?: s.previewUrl,
                    album = s.album.ifBlank { r.str("collectionName").orEmpty() },
                    year = r.str("releaseDate")?.take(4) ?: s.year,
                    genre = r.str("primaryGenreName") ?: s.genre,
                    durationMs = s.durationMs.takeIf { it > 0 } ?: r.str("trackTimeMillis")?.toLongOrNull() ?: 0,
                )
            }
        }
        return out
    }

    /**
     * The Apple Music album-page and artist-page URLs for a song's Apple id, via the iTunes lookup API (the
     * same one [withPreviews] uses). Used by "Go to album"/"Go to artist" on a streamed song, whose own
     * `url` is blank once it's the now-playing track. Either may be null if Apple doesn't return it.
     */
    suspend fun songLinks(appleId: String): Pair<String?, String?> {
        val r = runCatching {
            Json.parseToJsonElement(getText("https://itunes.apple.com/lookup?id=$appleId"))
                .obj?.get("results")?.arr.orEmpty().firstNotNullOfOrNull { it.obj }
        }.getOrNull() ?: return null to null
        fun clean(u: String?) = u?.substringBefore("?")?.takeIf { it.startsWith("https://music.apple.com/") }
        return clean(r.str("collectionViewUrl")) to clean(r.str("artistViewUrl"))
    }

    private suspend fun getText(url: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url.toHttpUrl()).header("User-Agent", USER_AGENT).header("Accept-Language", "en-US,en;q=0.9").build()
        http.newCall(request).execute().use { res ->
            if (!res.isSuccessful) throw IOException("Apple Music answered ${res.code}")
            res.body.string()
        }
    }

    data class Ref(val storefront: String, val kind: String, val id: String)

    companion object {
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36"
        private val serverData = Regex("""<script[^>]+id="serialized-server-data"[^>]*>([\s\S]*?)</script>""")
        private val linkPattern = Regex("""^https://(?:embed\.)?music\.apple\.com/([a-z]{2})/(playlist|album)/(?:[^/?#]+/)?((?:pl\.[A-Za-z0-9.-]+)|\d+)""", RegexOption.IGNORE_CASE)
        private val tags = Regex("<[^>]+>")
        private val spaces = Regex("""\s+""")


        fun isAppleMusicLink(text: String) = text.trim().startsWith("https://music.apple.com/") || text.trim().startsWith("https://embed.music.apple.com/")

        /** https://music.apple.com/<storefront>/<playlist|album>/<slug>/<id> */
        fun parseUrl(input: String): Ref? = linkPattern.find(input.trim())?.let { m ->
            Ref(m.groupValues[1].lowercase(), m.groupValues[2].lowercase(), m.groupValues[3])
        }

        private fun storefrontOf(sf: String) = sf.lowercase().takeIf { Regex("^[a-z]{2}$").matches(it) } ?: "us"

        private fun sections(html: String): List<JsonObject> {
            val data = serverData.find(html)?.groupValues?.get(1)?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } ?: return emptyList()
            val root = data.obj?.get("data")
            val page = (root as? JsonArray)?.firstOrNull() ?: root
            return page?.obj?.get("data")?.obj?.get("sections")?.arr.orEmpty().mapNotNull { it.obj }
        }

        /** The artwork object that actually carries the url (Apple nests it under "dictionary" on some items). */
        private fun artworkObj(artwork: JsonElement?): JsonObject? {
            val top = artwork?.obj ?: return null
            val dict = top["dictionary"]?.obj
            return when {
                dict?.str("url") != null -> dict
                top.str("url") != null -> top
                else -> null
            }
        }

        /**
         * Apple artwork URLs are templates: .../{w}x{h}bb.{f}. Requested with [size] as the longer side
         * and the art's own shape kept — Apple's editorial cards (e.g. an "Essentials" playlist) aren't
         * always square, and forcing {w}x{h} to size×size letterboxed them. 1:1 art is unchanged.
         */
        private fun artworkUrl(artwork: JsonElement?, size: Int): String {
            val a = artworkObj(artwork) ?: return ""
            val url = a.str("url") ?: return ""
            if (!url.startsWith("https://")) return ""
            val w = a.str("width")?.toDoubleOrNull()
            val h = a.str("height")?.toDoubleOrNull()
            val (rw, rh) = if (w != null && h != null && w > 0 && h > 0) {
                if (w >= h) size to Math.round(size * h / w).toInt() else Math.round(size * w / h).toInt() to size
            } else size to size
            return url.replace("{w}", "$rw").replace("{h}", "$rh").replace("{f}", "jpg").replace("{c}", "bb")
        }

        /** The shape of [artwork] as width / height (1f when square or unknown), so a card can match it. */
        private fun artworkAspect(artwork: JsonElement?): Float {
            val a = artworkObj(artwork) ?: return 1f
            val w = a.str("width")?.toDoubleOrNull() ?: return 1f
            val h = a.str("height")?.toDoubleOrNull() ?: return 1f
            return if (w > 0 && h > 0) (w / h).toFloat() else 1f
        }

        private fun linkTitles(links: JsonElement?): List<String> = links?.arr.orEmpty().mapNotNull { it.obj?.str("title")?.trim()?.ifBlank { null } }

        private fun card(item: JsonObject): AmCard? {
            val cd = item["contentDescriptor"]?.obj ?: return null
            val id = cd["identifiers"]?.obj?.str("storeAdamID").orEmpty()
            val kind = cd.str("kind").orEmpty()
            if (id.isEmpty() || kind !in setOf("playlist", "album")) return null
            val name = linkTitles(item["titleLinks"]).firstOrNull() ?: item.str("title") ?: item.str("headline").orEmpty()
            val curator = linkTitles(item["subtitleLinks"]).joinToString(", ").ifBlank { item.str("subtitle").orEmpty() }
            return AmCard(kind, id, name, curator, artworkUrl(item["artwork"], 1000), cd.str("url").orEmpty(), artworkAspect(item["artwork"]))
        }

        private fun song(item: JsonObject, requireSongKind: Boolean): AmSong? {
            val cd = item["contentDescriptor"]?.obj ?: return null
            val id = cd["identifiers"]?.obj?.str("storeAdamID").orEmpty()
            val title = item.str("title").orEmpty()
            if (id.isEmpty() || title.isEmpty() || (requireSongKind && cd.str("kind") != "song")) return null
            return AmSong(
                appleId = id, title = title,
                artist = linkTitles(item["subtitleLinks"]).joinToString(", "),
                album = linkTitles(item["tertiaryLinks"]).firstOrNull().orEmpty(),
                durationMs = item.str("duration")?.toDoubleOrNull()?.toLong() ?: 0,
                artwork = artworkUrl(item["artwork"], 1400),
                url = cd.str("url").orEmpty(),
            )
        }

        private fun artistCard(item: JsonObject): AmArtistCard? {
            val cd = item["contentDescriptor"]?.obj ?: return null
            val id = cd["identifiers"]?.obj?.str("storeAdamID").orEmpty()
            if (id.isEmpty() || cd.str("kind") != "artist") return null
            return AmArtistCard(id, item.str("title") ?: linkTitles(item["titleLinks"]).firstOrNull().orEmpty(), artworkUrl(item["artwork"], 600), cd.str("url").orEmpty())
        }

        fun parseArtist(html: String, url: String): AmArtist? {
            val sections = sections(html)
            val header = sections.firstOrNull { it.str("itemKind") == "artistDetailHeader" }?.get("items")?.arr?.firstOrNull()?.obj
            val name = header?.str("title").orEmpty()
            val songs = sections.flatMap { s ->
                val items = s["items"]?.arr.orEmpty().mapNotNull { it.obj }
                when (s.str("itemKind")) {
                    "artistFeaturedContentAndTracks" -> items.flatMap { it["tracks"]?.arr.orEmpty().mapNotNull { t -> t.obj } }
                    "trackLockup" -> items
                    else -> emptyList()
                }
            }.mapNotNull { item ->
                // On an artist's page a song's second line is its album and year, not its artist.
                song(item, requireSongKind = true)?.copy(artist = name, album = linkTitles(item["subtitleLinks"]).firstOrNull().orEmpty().replace(Regex("""\s*·\s*\d{4}$"""), ""))
            }.distinctBy { it.appleId }.take(20)
            val shelves = sections.filter { it.str("itemKind") == "squareLockup" }.mapNotNull { s ->
                val title = s["header"]?.obj?.get("item")?.obj?.get("titleLink")?.obj?.str("title").orEmpty()
                s["items"]?.arr.orEmpty().mapNotNull { it.obj?.let(::card) }.distinctBy { it.id }.takeIf { it.isNotEmpty() }?.let { AmShelf(title, cards = it) }
            }
            val similar = sections.filter { it.str("itemKind") == "bubbleLockup" }.flatMap { s -> s["items"]?.arr.orEmpty().mapNotNull { it.obj?.let(::artistCard) } }.distinctBy { it.id }
            if (header == null && songs.isEmpty() && shelves.isEmpty()) return null
            return AmArtist(name, artworkUrl(header?.get("artwork"), 1000), url, songs, shelves, similar)
        }

        /** Search finds artists, songs, albums and playlists, as music.apple.com does. */
        fun parseSearch(html: String): AmSearch {
            val playlists = mutableListOf<AmCard>()
            val albums = mutableListOf<AmCard>()
            val songs = mutableListOf<AmSong>()
            val artists = mutableListOf<AmArtistCard>()
            for (section in sections(html)) for (item in section["items"]?.arr.orEmpty()) {
                val o = item.obj ?: continue
                when (section.str("itemKind")) {
                    "trackLockup" -> { song(o, requireSongKind = true)?.let { if (songs.none { x -> x.appleId == it.appleId }) songs += it }; continue }
                    "bubbleLockup" -> { artistCard(o)?.let { if (artists.none { x -> x.id == it.id }) artists += it }; continue }
                }
                val c = item.obj?.let(::card) ?: continue
                val list = if (c.kind == "playlist") playlists else albums
                val seen = list.indexOfFirst { it.id == c.id }
                if (seen < 0) list += c else if (list[seen].curator.isBlank() && c.curator.isNotBlank()) list[seen] = c
            }
            return AmSearch(playlists, albums, songs, artists)
        }

        fun parseBrowse(html: String): List<AmShelf> = sections(html).mapNotNull { section ->
            // The flowcase is Apple's hero shelf — the only one shown as a full-width swipe banner; every
            // other wide shelf (charts, editorial rows) becomes a row of square tiles in the UI.
            val isHero = section.str("itemKind") == "flowcaseLockup"
            val title = section["header"]?.obj?.get("item")?.obj?.get("titleLink")?.obj?.str("title")
                ?: if (isHero) "Featured" else ""
            val items = section["items"]?.arr.orEmpty().mapNotNull { it.obj }
            if (section.str("itemKind") == "trackLockup") {
                items.mapNotNull { song(it, requireSongKind = true) }.take(20).takeIf { it.isNotEmpty() }?.let { AmShelf(title, songs = it) }
            } else {
                items.mapNotNull(::card).filter { it.name.isNotBlank() }.distinctBy { it.id }.take(20).takeIf { it.isNotEmpty() }?.let { AmShelf(title, cards = it, hero = isHero) }
            }
        }

        fun parseCollection(html: String, ref: Ref): AmCollection? {
            val sections = sections(html)
            val header = sections.firstOrNull { it.str("id").orEmpty().contains("detail-header") }?.get("items")?.arr?.firstOrNull()?.obj
            val songs = sections.filter { it.str("itemKind") == "trackLockup" }
                .flatMap { s -> s["items"]?.arr.orEmpty().mapNotNull { it.obj?.let { o -> song(o, requireSongKind = false) } } }
            // Album pages list songs without their own artist or artwork; the header carries them.
            val headerArtist = linkTitles(header?.get("subtitleLinks")).joinToString(", ")
            val headerArt = artworkUrl(header?.get("artwork"), 1400)
            val isAlbum = ref.kind == "album"
            val filled = songs.map { s ->
                s.copy(
                    artist = s.artist.ifBlank { headerArtist },
                    artwork = s.artwork.ifBlank { headerArt },
                    album = s.album.ifBlank { if (isAlbum) header?.str("title").orEmpty() else "" },
                )
            }
            val more = sections.filter { it.str("itemKind") == "squareLockup" }
                .flatMap { s -> s["items"]?.arr.orEmpty().mapNotNull { it.obj?.let(::card) } }.distinctBy { it.id }.take(16)
            if (header == null && filled.isEmpty()) return null
            val description = header?.get("description")?.let { d -> d.obj?.str("standard") ?: d.obj?.str("short") ?: (d as? JsonPrimitive)?.contentOrNull }.orEmpty()
            return AmCollection(
                kind = ref.kind, id = ref.id, storefront = ref.storefront,
                name = header?.str("title").orEmpty(),
                curator = headerArtist,
                description = description.replace(tags, " ").replace(spaces, " ").trim(),
                artwork = artworkUrl(header?.get("artwork"), 1400),
                url = "https://music.apple.com/${ref.storefront}/${ref.kind}/${ref.id}",
                songs = filled, more = more,
            )
        }

        private val JsonElement.obj: JsonObject? get() = this as? JsonObject
        private val JsonElement.arr: JsonArray? get() = this as? JsonArray
        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    }
}

/** How Hive keeps an Apple Music song that isn't in the library. */
fun AmSong.toStream() = com.local.hive.mobile.data.StreamTrack(
    key = "am:$appleId", source = "Apple Music", title = title, artist = artist, album = album,
    durationMs = durationMs, artworkUrl = artwork, previewUrl = previewUrl, url = url,
)
