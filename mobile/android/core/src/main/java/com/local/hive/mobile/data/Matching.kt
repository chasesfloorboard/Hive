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
 * Profanity masked with symbols — "N****z", "f***", "sh#t" — is a censored (clean) edit whose title carries
 * no "clean"/"radio edit" word to catch it. Needs two or more masking symbols in a row next to a letter, so
 * stylised names with a single symbol ("P!nk", "Ke$ha", "A$AP Rocky", "Wu-Tang") are never mistaken for it.
 */
val CENSOR_MASK_REGEX = Regex("[A-Za-z][*#@\$!]{2,}|[*#@\$!]{2,}[A-Za-z]")

fun hasCleanKeywords(text: String): Boolean = CLEAN_REGEX.containsMatchIn(text) || CENSOR_MASK_REGEX.containsMatchIn(text)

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
    val wantClean = hasCleanKeywords(wanted)
    val candClean = hasCleanKeywords(candidate)
    return !wantClean && candClean
}

