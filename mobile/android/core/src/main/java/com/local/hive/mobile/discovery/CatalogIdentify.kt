package com.local.hive.mobile.discovery

import com.local.hive.mobile.art.ArtNet
import com.local.hive.mobile.art.string
import com.local.hive.mobile.data.hasCompilationKeywords
import com.local.hive.mobile.data.hasDerivativeKeywords
import com.local.hive.mobile.data.similarity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * The canonical identity of a recording in Apple's catalogue: the exact track's title, its performer and the
 * album it belongs to. Used to stream the RIGHT version of a spoken "play X" instead of whatever loose words
 * happen to match on YouTube Music.
 */
data class CatalogSong(val title: String, val artist: String, val album: String, val year: String)

/**
 * Identifies a spoken "play X" against Apple's public, keyless iTunes catalogue BEFORE streaming it, so Hive
 * streams the exact recording on its real album — not whatever a loose YouTube Music search turns up (a live
 * take, a lyric video, a sped-up edit, a karaoke cover, a greatest-hits rip). The same catalogue Hive already
 * uses for cover search, Auto-tag and the podcast directory; no key, no account.
 *
 * Release fidelity is the user's rule — a song keeps its release — so a derivative (instrumental, karaoke,
 * slowed, sped up, nightcore…) is never chosen as the identity unless the spoken words asked for one, and a
 * compilation (greatest hits / best of / various artists) only wins when no proper release of the song matches.
 *
 * [identify] returns null when nothing matches confidently, so the caller keeps its existing behaviour (stream
 * the raw spoken words) and the feature never regresses offline or for tracks the catalogue doesn't carry.
 */
class CatalogIdentify(private val base: String = "https://itunes.apple.com") {

    /** The canonical recording the spoken words name, from the catalogue, or null if none matches confidently. */
    suspend fun identify(spokenTitle: String, spokenArtist: String = ""): CatalogSong? = withContext(Dispatchers.IO) {
        val title = spokenTitle.trim()
        if (title.isBlank()) return@withContext null
        val term = listOf(spokenArtist.trim(), title).filter { it.isNotBlank() }.joinToString(" ")
        val url = "$base/search?media=music&entity=song&limit=25&term=" + ArtNet.enc(term)
        val results = ((ArtNet.limited { ArtNet.getJson(url) } as? JsonObject)?.get("results") as? JsonArray)
            .orEmpty().mapNotNull { it as? JsonObject }
        val candidates = results.mapNotNull { r ->
            val t = r.string("trackName")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            CatalogSong(
                title = t,
                artist = r.string("artistName").orEmpty(),
                album = r.string("collectionName").orEmpty(),
                year = r.string("releaseDate").orEmpty().take(4),
            )
        }
        chooseBest(title, spokenArtist.trim(), candidates)
    }

    internal companion object {
        /** The least combined title+artist match to accept as the same recording. */
        private const val CONFIDENT = 0.5
        /** How much a greatest-hits/best-of/various-artists album is docked, so a proper release of the same
         *  song outranks it but a compilation-only song can still clear the bar. */
        private const val COMPILATION_PENALTY = 0.15

        /**
         * The catalogue entry that is the recording the words name, or null if none is a confident match. Pure
         * (no network), so the release-fidelity rules are under test: derivatives are rejected outright, and a
         * compilation only wins when no proper release of the song does.
         */
        fun chooseBest(spokenTitle: String, spokenArtist: String, candidates: List<CatalogSong>): CatalogSong? {
            val want = spokenTitle.trim()
            if (want.isBlank() || candidates.isEmpty()) return null
            val wantsDerivative = hasDerivativeKeywords(want)
            val wantsCompilation = hasCompilationKeywords(want)
            val haveArtist = spokenArtist.isNotBlank()

            val best = candidates.asSequence()
                // Never identify the song AS an instrumental/karaoke/slowed/sped-up derivative unless asked.
                .filterNot { !wantsDerivative && hasDerivativeKeywords(it.title) }
                .map { c ->
                    val titleSim = similarity(want, c.title)
                    val artistSim = if (haveArtist) similarity(spokenArtist, c.artist) else 0.0
                    // With a spoken artist, weigh both; without one, judge on the title alone.
                    var score = if (haveArtist) 0.6 * titleSim + 0.4 * artistSim else titleSim
                    if (!wantsCompilation && hasCompilationKeywords(c.album)) score -= COMPILATION_PENALTY
                    c to score
                }
                .maxByOrNull { it.second } ?: return null

            if (best.second < CONFIDENT) return null
            // The title itself must genuinely match; a confident artist can carry a slightly looser title.
            val titleFloor = if (haveArtist) 0.34 else 0.6
            return if (similarity(want, best.first.title) >= titleFloor) best.first else null
        }
    }
}
