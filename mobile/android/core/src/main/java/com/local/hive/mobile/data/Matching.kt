package com.local.hive.mobile.data

import java.text.Normalizer

/** Title/artist text matching, shared by the cover engine and the streaming services. */

/** A comparable title or artist: no "(feat. …)", "[Mixed]", "- Remastered 2011" or punctuation. */
fun normalise(text: String): String = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "")
    .replace(Regex("""[(\[](feat\.?|ft\.?|with|mixed|explicit|clean|official[^)\]]*|audio|lyrics?[^)\]]*)[^)\]]*[)\]]"""), " ")
    .replace(Regex("""\s+-\s+(\d{4}\s+)?remaster(ed)?.*$"""), " ")
    .replace(Regex("""\s+(feat\.?|ft\.?)\s+.*$"""), " ")
    .replace("&", " and ")
    .replace(Regex("[^a-z0-9]+"), " ").trim()

private fun words(text: String) = normalise(text).split(' ').filter { it.isNotEmpty() }.toSet()

fun similarity(a: String, b: String): Double {
    val x = words(a); val y = words(b)
    if (x.isEmpty() || y.isEmpty()) return 0.0
    return 2.0 * x.count { it in y } / (x.size + y.size)
}

/** Share of the wanted words found in [text] (YouTube lists every featured artist). */
fun containment(wanted: String, text: String): Double {
    val x = words(wanted); val y = words(text)
    return if (x.isEmpty()) 0.0 else x.count { it in y }.toDouble() / x.size
}

fun firstArtist(artist: String) = artist.split(Regex(",|&| x | and | feat\\.? | ft\\.? ", RegexOption.IGNORE_CASE)).first().trim()

val DERIVATIVE_REGEX = Regex("""\b(?:instrumentals?|inst|acapellas?|a\s+cappellas?|acappellas?|karaoke|slowed(?:\s*(?:\+|and)\s*reverb)?|sped\s+up|speed\s+up|nightcore|chopped\s+and\s+screwed|screwed\s+and\s+chopped)\b""", RegexOption.IGNORE_CASE)

val CLEAN_REGEX = Regex(
    """(?:[(\[]\s*(?:clean(?:\s+(?:album\s+)?(?:version|edit))?|radio\s*(?:edit|version|mix)|censored(?:\s+(?:version|edit))?)\s*[)\]]|-\s*(?:clean(?:\s+(?:album\s+)?(?:version|edit))?|radio\s*edit|censored)\b|\b(?:clean\s+(?:album\s+)?(?:version|edit)|radio\s+(?:edit|version)|censored\s+(?:version|edit))\b)""",
    RegexOption.IGNORE_CASE
)

// The uncensored cut: "(Explicit)", "(Explicit Album Version)", Apple's "[E]", "- Explicit Content".
val EXPLICIT_REGEX = Regex(
    """(?:[(\[]\s*(?:explicit(?:\s+(?:album\s+)?version)?|uncensored|e)\s*[)\]]|-\s*explicit\b|\b(?:explicit(?:\s+(?:content|(?:album\s+)?version))?|uncensored)\b)""",
    RegexOption.IGNORE_CASE
)

// A "greatest hits", best-of, various-artists or chart compilation. A song that has a proper album of
// its own is NOT taken from one of these ("a song keeps its release"): the download picker uses a
// compilation folder only as a last resort, when no proper release of the song is being shared.
val COMPILATION_REGEX = Regex(
    """(?:\bgreatest\s+hits\b|\b(?:the\s+)?(?:very\s+)?best\s+of\b|\bb-?sides\b|\brarities\b|\banthology\b|\bcompilations?\b|\bvarious\s+artists\b|\bvarious\b|\bv\.\s*a\.|\bva\b|\bessentials?\b|\bcollection\b|\bnow\s+that'?s\s+what\s+i\s+call\b|\bnumber\s+ones?\b|\bno\.?\s*1'?s\b|#\s*1'?s|\bhits\b)""",
    RegexOption.IGNORE_CASE
)

fun hasDerivativeKeywords(text: String): Boolean = DERIVATIVE_REGEX.containsMatchIn(text)

/**
 * Profanity masked with symbols — "N****z", "f***", "sh#t", and the underscore form "N____z" that Windows
 * rips use because "*" is illegal in a filename — is a censored (clean) edit whose title carries no
 * "clean"/"radio edit" word to catch it. Two or more masking symbols in a row next to a letter are required,
 * so stylised names with a single symbol ("P!nk", "Ke$ha", "A$AP Rocky", "Wu-Tang") are never mistaken for it;
 * underscores must sit between two letters (mid-word, "N____z"), so a single "_" standing in for a space or an
 * illegal character ("Where's Jermaine_ (Skit)") is left alone.
 */
val CENSOR_MASK_REGEX = Regex("[A-Za-z][*#@\$!]{2,}|[*#@\$!]{2,}[A-Za-z]|[A-Za-z]_{2,}[A-Za-z]")

fun hasCleanKeywords(text: String): Boolean = CLEAN_REGEX.containsMatchIn(text) || CENSOR_MASK_REGEX.containsMatchIn(text)

/**
 * Did the listener deliberately ask for the clean cut? Only spelled-out "clean" / "radio edit" / "censored"
 * wording counts. Symbol-masked profanity ("Rich N****z") does NOT: that is merely how a censored catalogue
 * (Apple Music, iTunes) writes the title, not a request for that edit. A wanted song whose only "clean" signal
 * is a masked title must therefore still reject censored copies and hold out for the explicit one — otherwise
 * the mask in the user's own library entry silently switches off clean-rejection for the whole download/stream
 * (the "Rich N****z" bug). Candidate files keep using [hasCleanKeywords]: a masked file name IS a clean copy.
 */
fun wantsCleanEdit(text: String): Boolean = CLEAN_REGEX.containsMatchIn(text)

/**
 * When a wanted title is symbol-masked ("Rich N****z", "Rich N____z"), a regex that matches its uncensored
 * form ("Rich Niggaz") once both sides are reduced to bare lowercase [a-z0-9]: each masked run becomes a
 * wildcard. This is why a censored title in the user's own library can still be matched to — and downloaded
 * as — the real explicit release instead of falling through to a fallback. Returns null when the title has no
 * mask (callers keep their exact/substring matching) or when too little literal text flanks the mask to match
 * safely (a mostly-masked title would otherwise match almost anything). Operates on masked runs only, so a
 * single "_" standing in for a space is untouched.
 */
fun maskedTitleRegex(title: String): Regex? {
    if (!CENSOR_MASK_REGEX.containsMatchIn(title)) return null
    val wild = '\u0001'
    val masked = title.lowercase()
        .replace(Regex("[*#@\$!]{2,}"), wild.toString())
        .replace(Regex("(?<=[a-z0-9])_{2,}(?=[a-z0-9])"), wild.toString())
    val reduced = Normalizer.normalize(masked, Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "")
        .filter { it == wild || it in 'a'..'z' || it in '0'..'9' }
    val parts = reduced.split(wild)
    if (parts.size < 2 || parts.sumOf { it.length } < 4) return null
    return Regex("^" + parts.joinToString(".*") { Regex.escape(it) } + "$")
}

/** A greatest-hits / best-of / various-artists / chart compilation (not a proper album release). */
fun hasCompilationKeywords(text: String): Boolean = COMPILATION_REGEX.containsMatchIn(text)

/** The uncensored cut, as a (Clean) copy's opposite -- preferred, never required. */
fun hasExplicitKeywords(text: String): Boolean = EXPLICIT_REGEX.containsMatchIn(text)

/** True when one side is an instrumental/acapella/derivative and the other is not. */
fun isDerivativeMismatch(wanted: String, candidate: String, wantedAllowed: Boolean = false): Boolean {
    if (wantedAllowed) return false
    val wantHas = hasDerivativeKeywords(wanted)
    val candHas = hasDerivativeKeywords(candidate)
    return wantHas != candHas
}

/** True when the candidate is a clean/censored/radio edit version but the wanted query did not ask for clean. */
fun isCleanMismatch(wanted: String, candidate: String): Boolean {
    // Wanted side uses [wantsCleanEdit], not [hasCleanKeywords]: a masked title in the wanted song ("Rich
    // N****z") must not be read as "the user wants clean", or a censored candidate would never be rejected.
    val wantClean = wantsCleanEdit(wanted)
    val candClean = hasCleanKeywords(candidate)
    return !wantClean && candClean
}

