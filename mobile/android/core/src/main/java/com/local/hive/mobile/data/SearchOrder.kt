package com.local.hive.mobile.data

/**
 * A search inside a list (Favorites, a playlist) shows the matches first and then the rest of the list,
 * dimmed, so playing a match plays on into the rest instead of stopping after the matches. Returns the
 * reordered list and where the rest starts (the first dimmed row). Each part keeps the list's own order.
 */
fun <T> matchesFirst(items: List<T>, isMatch: (T) -> Boolean): Pair<List<T>, Int> {
    val (matches, rest) = items.partition(isMatch)
    return (matches + rest) to matches.size
}
