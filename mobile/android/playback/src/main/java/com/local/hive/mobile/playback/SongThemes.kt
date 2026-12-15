package com.local.hive.mobile.playback

import com.local.hive.mobile.data.Track

/**
 * Seasonal / thematic tags a song carries, read from its own title and genre — no network, no service.
 *
 * Auto DJ matches by artist and genre, which cannot tell that "Last Christmas" (Wham!, tagged Pop),
 * "Father Christmas" (The Kinks, Rock) and "A Christmas Fucking Miracle" (Run The Jewels, Hip-Hop) belong
 * together. A theme does: play one Christmas song and the rest of the library's Christmas songs come with
 * it, whatever their artist or genre. Detection is deliberately high-precision — a false match drags an
 * unrelated song into a themed queue — so it leans on the unambiguous roots ("christmas", "xmas") plus a
 * curated list of standards whose titles name no month, and on explicit holiday genre tags.
 */
object SongThemes {
    enum class Theme { CHRISTMAS }

    fun themesOf(track: Track): Set<Theme> {
        val out = HashSet<Theme>(2)
        if (isChristmas(track.title, track.genre)) out += Theme.CHRISTMAS
        return out
    }

    /** True when the title or genre marks this as a Christmas / holiday song. */
    fun isChristmas(title: String, genre: String): Boolean =
        christmasGenre(genre) || christmasTitle(title)

    private fun christmasGenre(genre: String): Boolean {
        val g = genre.lowercase()
        return CHRISTMAS_GENRES.any { g.contains(it) }
    }

    fun christmasTitle(title: String): Boolean {
        val lower = title.lowercase()
        // "christmas"/"xmas" as substrings are unambiguous — nothing else contains them — so they also
        // catch "christmastime", "christmassy", "x-mas".
        if (ROOTS.any { lower.contains(it) }) return true
        // Everything else must match as whole words, so "Santa Monica" or "Carol" (a name) don't trip it.
        val padded = " " + lower.replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim() + " "
        return PHRASES.any { padded.contains(" $it ") }
    }

    private val CHRISTMAS_GENRES = listOf("christmas", "xmas", "holiday")
    private val ROOTS = listOf("christmas", "xmas")

    /** Christmas standards and classics whose titles name no month — matched as whole words/phrases. */
    private val PHRASES = listOf(
        "santa claus", "santa baby", "santa tell me", "here comes santa", "dear santa", "up on the housetop",
        "mistletoe", "sleigh ride", "sleigh bells", "jingle bell", "jingle bells", "jingle bell rock",
        "winter wonderland", "let it snow", "frosty the snowman", "frosty the snow man", "deck the halls",
        "silent night", "o holy night", "holy night", "little drummer boy", "drummer boy",
        "feliz navidad", "noel", "the first noel", "rudolph", "reindeer", "grandma got run over",
        "auld lang syne", "holly jolly", "fairytale of new york", "do they know it", "carol of the bells",
        "we three kings", "god rest ye", "hark the herald", "o come all ye faithful", "o come o come emmanuel",
        "away in a manger", "good king wenceslas", "ding dong merrily", "once in royal", "coventry carol",
        "we wish you a merry", "the little drummer", "wonderful christmastime", "step into christmas",
    )
}
