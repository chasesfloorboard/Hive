package com.local.hive.mobile.playback

import java.text.Normalizer

/**
 * Fuzzy matching for spoken music requests — tolerant of the way a voice assistant mishears names.
 * "Elliot Smith Either Or" should still find "Elliott Smith — Either/Or"; "government plates" should find
 * the album even when a word is heard slightly wrong. Pure and allocation-light so it runs over a whole
 * library in one shot off the main thread.
 *
 * The unit is a token (one word, normalized). A request and a candidate (an artist, an album = its artist +
 * title, a song = its artist + title) are each a bag of tokens; [score] rewards how much of what the user
 * SAID is accounted for by the candidate, with a bonus when the candidate itself is fully named. Two tokens
 * match when they are equal, one is a prefix of the other, or they are within a small edit distance — so a
 * dropped letter or a near-homophone still lines up.
 */
object VoiceMatch {

    // Word boundaries a tagger or a speaker uses: whitespace and the usual between-name separators. A dot
    // inside a word ("D.C.") is NOT a boundary — it is stripped so "D.C." becomes one token "dc".
    private val SPLIT = Regex("""[\s/\\|,;&×·+]+""")
    private val MARKS = Regex("""\p{M}+""")
    private val NON_ALNUM = Regex("""[^\p{L}\p{N}]+""")
    // Connector words that carry no identity; dropped so "The Love Below" and "love below" line up, and an
    // "and"/"the" the assistant adds doesn't count against the match. Never drop them all (a band could BE
    // "The The"): fall back to the raw tokens when every token is a connector.
    private val STOP = setOf("the", "a", "an", "and", "of", "feat", "ft", "with", "n", "by")

    /** One request or name split into normalized word tokens, connectors dropped. */
    fun tokens(value: String): List<String> {
        val folded = Normalizer.normalize(value.lowercase(), Normalizer.Form.NFKD).replace(MARKS, "")
        val raw = SPLIT.split(folded).map { it.replace(NON_ALNUM, "") }.filter { it.isNotEmpty() }
        val kept = raw.filterNot { it in STOP }
        return kept.ifEmpty { raw }
    }

    /** Levenshtein edit distance, abandoned early once it exceeds [cap] (returns cap + 1). */
    fun editDistance(a: String, b: String, cap: Int): Int {
        if (a == b) return 0
        if (kotlin.math.abs(a.length - b.length) > cap) return cap + 1
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            var rowMin = curr[0]
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
                if (curr[j] < rowMin) rowMin = curr[j]
            }
            if (rowMin > cap) return cap + 1
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[b.length]
    }

    /** Whether two tokens are the same word allowing for a mishearing (equal, a prefix, or a near miss). */
    fun tokenMatch(a: String, b: String): Boolean = tokenSimilarity(a, b) > 0.0

    /**
     * How alike two tokens are: 1.0 identical, a little less for a prefix or an edit away, 0.0 when they are
     * different words. Graded so an exact hit outranks a fuzzy one — the album literally named "War" should
     * beat one merely containing "Warning" when the user says "war".
     */
    fun tokenSimilarity(a: String, b: String): Double {
        if (a == b) return 1.0
        val max = maxOf(a.length, b.length)
        val min = minOf(a.length, b.length)
        if (max < 4) return 0.0 // short words must be exact (don't fuse "or"/"of", "go"/"to")
        if (min >= 3 && (a.startsWith(b) || b.startsWith(a))) return 0.9
        val cap = if (max >= 8) 2 else 1
        val d = editDistance(a, b, cap)
        return if (d <= cap) 0.9 - 0.1 * d else 0.0
    }

    /**
     * How well a candidate's [entity] tokens account for the [query] tokens, 0 when nothing lines up. The
     * main term is the share of spoken tokens matched (did we hear the user out); a smaller bonus is the
     * share of the candidate's own tokens matched (prefer the thing that is fully named over one that merely
     * contains a word). Range ~0.0 – 1.3.
     */
    fun score(query: List<String>, entity: List<String>): Double {
        if (query.isEmpty() || entity.isEmpty()) return 0.0
        // Each spoken token earns its best similarity to any entity token (exact worth more than fuzzy).
        val said = query.sumOf { q -> entity.maxOf { tokenSimilarity(q, it) } } / query.size
        if (said == 0.0) return 0.0
        val named = entity.sumOf { e -> query.maxOf { tokenSimilarity(it, e) } } / entity.size
        return said + 0.3 * named
    }

    /** The share of spoken tokens a candidate matched at all — the "did we hear the whole request" signal. */
    fun coverage(query: List<String>, entity: List<String>): Double {
        if (query.isEmpty() || entity.isEmpty()) return 0.0
        return query.count { q -> entity.any { tokenMatch(q, it) } }.toDouble() / query.size
    }

    /**
     * The share of spoken tokens matched STRONGLY — an exact word or a prefix, similarity ≥ 0.9. Used to gate
     * a confident ("just play it") match: a request is only confident when nearly every word was heard
     * clearly, so a single word that is merely one substitution away ("wars" → "ward") stays a near miss and
     * gets the "did you mean …?" treatment instead of silently playing the wrong thing.
     */
    fun strongCoverage(query: List<String>, entity: List<String>): Double {
        if (query.isEmpty() || entity.isEmpty()) return 0.0
        return query.count { q -> entity.any { tokenSimilarity(q, it) >= 0.9 } }.toDouble() / query.size
    }
}
