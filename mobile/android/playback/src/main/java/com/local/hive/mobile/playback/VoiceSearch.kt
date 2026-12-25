package com.local.hive.mobile.playback

import com.local.hive.mobile.data.Track
import com.local.hive.mobile.data.TrackMatcher
import com.local.hive.mobile.data.WantedSong
import kotlin.random.Random

/**
 * "Hey Google, play …" for Hive: what to play for a spoken request, from the phone's library. The assistant
 * hands over the words (often misheard) and sometimes what they name (an artist, an album, a song). Matching
 * is fuzzy (see [VoiceMatch]) so a dropped letter or a near-homophone still finds the right thing: an artist
 * or genre plays shuffled, an album in order, a song followed by the rest of its album.
 *
 * [pickBest] carries a [Confidence] so the caller can do the Spotify-ish thing: play a confident local match,
 * fall back to streaming (or the closest local guess) when nothing local fits, and — when it's a near miss —
 * offer the closest guess as "did you mean …?" rather than silently playing the wrong thing. [pick] keeps the
 * old shape (the matched tracks, or empty) for callers that just want something to play.
 */
object VoiceSearch {
    /** What the assistant says the words name, when it knows. */
    data class Hint(val artist: String = "", val album: String = "", val title: String = "", val genre: String = "")

    enum class Confidence { Confident, Unsure, None }

    /**
     * The outcome of a spoken request. [tracks] is what to play ([what] names it, e.g. "Either/Or by Elliott
     * Smith"); empty with [Confidence.None] when nothing in the library fits. [Confidence.Unsure] is a near
     * miss — a plausible match the caller may play, or offer as "did you mean …?".
     */
    data class Outcome(val tracks: List<Track>, val what: String, val confidence: Confidence) {
        companion object { val none = Outcome(emptyList(), "", Confidence.None) }
    }

    private val PREFIX = Regex(
        """^(?:(?:can|could|would)\s+you\s+)?(?:please\s+)?(?:i\s+(?:want|would like|'d like|id like)\s+to\s+)?(?:play|listen to|put on|shuffle|start|hear)\s+(?:(?:some|any)\s+)?(?:music\s+by\s+|songs\s+by\s+|tracks\s+by\s+|the\s+album\s+|the\s+song\s+)?""",
        RegexOption.IGNORE_CASE
    )
    private val SUFFIX = Regex(
        """(?:\s+(?:while\s+i(?:'m|\s+am)?\s+driving|in\s+(?:the|my)\s+car|for\s+(?:the|my)\s+drive|during\s+(?:the|my)\s+drive|while\s+driving|on\s+the\s+road|on\s+(?:the|my)\s+drive))*(?:\s+(?:on|in|from|using|with)\s+hive(?:\s+mobile)?)*(?:\s+(?:and\s+)?not\s+(?:an?\s+)?album)*(?:\s+(?:right\s+now|now|please|for\s+me|already))*(?:\s+(?:while\s+i(?:'m|\s+am)?\s+driving|in\s+(?:the|my)\s+car|for\s+(?:the|my)\s+drive|during\s+(?:the|my)\s+drive|while\s+driving|on\s+the\s+road|on\s+(?:the|my)\s+drive))*$""",
        RegexOption.IGNORE_CASE
    )
    private val LEADING_SOME = Regex("""^(?:some|any)\s+""", RegexOption.IGNORE_CASE)
    private val bySplit = Regex("""\s+by\s+""", RegexOption.IGNORE_CASE)

    // A voice assistant (Gemini especially) sometimes glues its own spoken reply onto the end of the query:
    // the real request "Christmas Wrapping" arrives as "Christmas Wrapping.Sure, I can help with that" (seen
    // in the wild). Left in, the filler words ("sure i can help …") drag the match onto whatever track shares
    // them and bury the real request. These cut a trailing acknowledgement so only the request is matched/
    // streamed. Two signatures, both deliberately conservative so real titles survive:
    //  - ACK_TAIL: an acknowledgement opener (Sure/Okay/Alright…) that follows sentence punctuation — the
    //    run-on Gemini emits. Requiring the punctuation keeps "Sure Shot"/"OK Computer"/"Alright" (no leading
    //    punctuation) intact, since the opener there isn't preceded by . ! ? or a comma.
    //  - PHRASE_TAIL: an assistant-only phrase ("I can help …", "is there anything else …") that no music
    //    request contains, stripped with or without punctuation.
    private val ACK_TAIL = Regex(
        """[.!?,]+\s*(?:sure|okay|ok|alright|all\s*right|absolutely|certainly|of\s+course|no\s+problem|sure\s+thing|you\s+got\s+it|got\s+it|here\s+you\s+go|happy\s+to\s+help|glad\s+to\s+help|i\s+can\s+help|i(?:'|’)?ll\b|now\s+playing|playing\b)\b.*$""",
        RegexOption.IGNORE_CASE,
    )
    private val PHRASE_TAIL = Regex(
        """[\s.!?,]+(?:i\s+can\s+help(?:\s+with\s+(?:that|this|it))?|is\s+there\s+anything\s+else|anything\s+else\s+i\s+can|let\s+me\s+(?:play|do|know)|i(?:'|’)?ll\s+(?:play|get|do)\s+(?:that|it))\b.*$""",
        RegexOption.IGNORE_CASE,
    )

    /** Removes a voice assistant's own reply when it is appended to the request; keeps the request untouched. */
    private fun stripAssistantReply(words: String): String {
        var w = words
        ACK_TAIL.replace(w, "").trim().takeIf { it.isNotBlank() }?.let { w = it }
        PHRASE_TAIL.replace(w, "").trim().takeIf { it.isNotBlank() }?.let { w = it }
        return w
    }

    private val SHUFFLE_WORDS = setOf("music", "somemusic", "mymusic", "hive", "songs", "anything", "allmusic", "something", "")
    private val FAVORITE_WORDS = setOf("favorites", "favourites", "myfavorites", "myfavourites", "likedsongs", "mylikedsongs", "lovedsongs", "mylovedsongs")

    /** Strips conversational prefixes ("play", "can you play some") and car/driving suffixes ("while I'm driving"). */
    fun clean(query: String): String {
        var w = query.trim()
        w = stripAssistantReply(w)
        w = PREFIX.replace(w, "").trim()
        w = SUFFIX.replace(w, "").trim()
        w = LEADING_SOME.replace(w, "").trim()
        return w
    }

    /** The matched tracks (confident or a near miss), or empty when nothing in the library fits. */
    fun pick(
        tracks: List<Track>,
        query: String,
        hint: Hint = Hint(),
        random: Random = Random.Default,
        favorites: Set<Long> = emptySet(),
    ): List<Track> = pickBest(tracks, query, hint, random, favorites).tracks

    /** The full outcome, with a [Confidence] the caller can act on (play / stream / ask). */
    fun pickBest(
        tracks: List<Track>,
        query: String,
        hint: Hint = Hint(),
        random: Random = Random.Default,
        favorites: Set<Long> = emptySet(),
    ): Outcome {
        if (tracks.isEmpty()) return Outcome.none
        val cands = candidates(tracks)

        // What the assistant named (its own parse of the words) and the raw spoken words are each matched;
        // the stronger wins, so a bad hint can't bury a good spoken match and vice versa. A tie goes to the
        // hint (usually the cleaner of the two).
        val hintTokens = VoiceMatch.tokens(hint.artist) + VoiceMatch.tokens(hint.album) + VoiceMatch.tokens(hint.title)
        val fromHint = when {
            hintTokens.isNotEmpty() -> best(cands, hintTokens, random) ?: genreOutcome(cands, hintTokens, random)
            hint.genre.isNotBlank() -> genreOutcome(cands, VoiceMatch.tokens(hint.genre), random)
            else -> null
        }
        val fromWords = spoken(cands, tracks, query, random, favorites)
        return listOfNotNull(fromHint, fromWords).maxByOrNull { rank(it.confidence) } ?: Outcome.none
    }

    private fun rank(c: Confidence) = when (c) { Confidence.Confident -> 2; Confidence.Unsure -> 1; Confidence.None -> 0 }

    /** The outcome for the raw spoken words: keyword shortcuts first ("music", "favourites"), then a fuzzy match. */
    private fun spoken(cands: Candidates, tracks: List<Track>, query: String, random: Random, favorites: Set<Long>): Outcome {
        val words = clean(query)
        val q = TrackMatcher.normalize(words)
        if (q in SHUFFLE_WORDS) return Outcome(tracks.shuffled(random), "your music", Confidence.Confident)
        if (favorites.isNotEmpty() && q in FAVORITE_WORDS) {
            tracks.filter { it.id in favorites }.takeIf { it.isNotEmpty() }
                ?.let { return Outcome(it.shuffled(random), "your favourites", Confidence.Confident) }
        }
        val qTokens = VoiceMatch.tokens(words)
        if (qTokens.isEmpty()) return Outcome.none
        return best(cands, qTokens, random) ?: genreOutcome(cands, qTokens, random) ?: Outcome.none
    }

    // ---- candidates and scoring ----

    private class Candidates(
        val artists: List<Entity>,
        val albums: List<Entity>,
        val songs: List<SongEntity>,
        val genres: List<Entity>,
    )

    private class Entity(val tokens: List<String>, val label: String, val tracks: List<Track>)
    private class SongEntity(val tokens: List<String>, val label: String, val track: Track, val album: List<Track>)

    private fun candidates(tracks: List<Track>): Candidates {
        // Sort each album ONCE here (reused for the one song that wins), never once per track.
        val ordered = tracks.groupBy { it.albumId }.mapValues { it.value.inAlbumOrder() }
        // A blank album name is MediaStore's catch-all bucket: many unrelated album-less songs share one
        // albumId (that's why a track can carry its own art — see Track.songArtUri). So it is never an album,
        // and an album-less song's "album" is just itself — not the whole bucket of strangers.
        val albums = ordered.values.filter { it.first().album.isNotBlank() }
            .map { ts -> val f = ts.first(); Entity(VoiceMatch.tokens(f.displayAlbumArtist) + VoiceMatch.tokens(f.album), label(f.album, f.displayAlbumArtist), ts) }
        val artists = tracks.groupBy { it.displayAlbumArtist }.filterKeys { it.isNotBlank() && it != "<unknown>" }
            .map { (artist, ts) -> Entity(VoiceMatch.tokens(artist), artist, ts) }
        val songs = tracks.map { t ->
            val album = if (t.album.isBlank()) listOf(t) else ordered[t.albumId].orEmpty()
            SongEntity(VoiceMatch.tokens(t.displayAlbumArtist) + VoiceMatch.tokens(t.title), label(t.title, t.displayAlbumArtist), t, album)
        }
        val genres = tracks.filter { it.genre.isNotBlank() }.groupBy { it.genre }
            .map { (g, ts) -> Entity(VoiceMatch.tokens(g), g, ts) }
        return Candidates(artists, albums, songs, genres)
    }

    private fun label(name: String, artist: String) =
        listOf(name, artist).filter { it.isNotBlank() }.joinToString(" by ")

    /** The best artist/album/song for the query tokens, or null when nothing lines up at all. */
    private fun best(c: Candidates, q: List<String>, random: Random): Outcome? {
        // Artists and albums are few — score them first; songs (many) only if nothing confident turned up.
        val artist = c.artists.bestBy { VoiceMatch.score(q, it.tokens) }
        val album = c.albums.bestBy { VoiceMatch.score(q, it.tokens) }
        var bestKind = 0 // 1 artist, 2 album, 3 song
        var bestEntity: Entity? = null
        var bestSong: SongEntity? = null
        var bestScore = 0.0
        artist?.let { if (it.second > bestScore) { bestScore = it.second; bestEntity = it.first; bestKind = 1 } }
        album?.let { if (it.second > bestScore) { bestScore = it.second; bestEntity = it.first; bestKind = 2 } }
        val confidentCore = bestEntity?.let { VoiceMatch.strongCoverage(q, it.tokens) >= 0.8 && bestScore >= 1.0 } == true
        if (!confidentCore) {
            val song = c.songs.bestBy { VoiceMatch.score(q, it.tokens) }
            song?.let { if (it.second > bestScore) { bestScore = it.second; bestSong = it.first; bestEntity = null; bestKind = 3 } }
        }
        if (bestKind == 0) return null
        val tracks: List<Track>
        val what: String
        val tokens: List<String>
        when (bestKind) {
            1 -> { val e = bestEntity!!; tracks = e.tracks.shuffled(random); what = e.label; tokens = e.tokens }
            2 -> { val e = bestEntity!!; tracks = e.tracks; what = e.label; tokens = e.tokens }
            else -> { val s = bestSong!!; tracks = listOf(s.track) + s.album.filter { it.id != s.track.id }; what = s.label; tokens = s.tokens }
        }
        // Confident needs nearly every spoken word heard CLEARLY (strong), not just loosely matched; a near
        // miss is Unsure so the caller offers it as "did you mean …?" instead of playing it silently.
        val confidence = when {
            VoiceMatch.strongCoverage(q, tokens) >= 0.8 && bestScore >= 1.0 -> Confidence.Confident
            VoiceMatch.coverage(q, tokens) >= 0.5 -> Confidence.Unsure
            else -> return null
        }
        return Outcome(tracks, what, confidence)
    }

    private fun genreOutcome(c: Candidates, q: List<String>, random: Random): Outcome? {
        val g = c.genres.maxOfWithOrNull(compareBy { it.second }) { it to VoiceMatch.coverage(q, it.tokens) } ?: return null
        if (g.second < 0.8) return null
        return Outcome(g.first.tracks.shuffled(random), g.first.label, Confidence.Confident)
    }

    private inline fun <T> List<T>.bestBy(score: (T) -> Double): Pair<T, Double>? {
        if (isEmpty()) return null
        var bestItem = this[0]
        var bestScore = score(this[0])
        for (i in 1 until size) {
            val s = score(this[i])
            if (s > bestScore) { bestScore = s; bestItem = this[i] }
        }
        return bestItem to bestScore
    }

    private fun List<Track>.inAlbumOrder() = sortedWith(compareBy({ it.discNumber }, { it.trackNumber }, { it.title.lowercase() }))

    /**
     * A spoken request the phone's library didn't have: the song to stream from YouTube Music instead (Hive
     * always streams audio from YouTube), or null when the words name nothing specific to stream. [query] is
     * the spoken words; [hint] is what the assistant said they name.
     */
    fun streamFallback(query: String, hint: Hint = Hint()): WantedSong? {
        val n = TrackMatcher::normalize
        val titleHint = hint.title.trim()
        val artistHint = hint.artist.trim()
        val (title, artist) = when {
            titleHint.isNotEmpty() -> titleHint to artistHint
            else -> {
                val words = clean(query)
                bySplit.split(words, 2).takeIf { it.size == 2 }?.let { (what, who) -> what.trim() to who.trim() }
                    ?: (words to artistHint)
            }
        }
        if (title.isBlank()) return null
        val key = "ytmq:" + n(listOf(artist, title).filter { it.isNotBlank() }.joinToString(" "))
        return WantedSong(key, title, artist, hint.album.trim(), 0)
    }
}
