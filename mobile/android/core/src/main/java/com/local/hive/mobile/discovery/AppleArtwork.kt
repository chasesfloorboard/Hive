package com.local.hive.mobile.discovery

/**
 * Apple's cover-art URLs carry a size segment — `.../100x100bb.jpg` — and the CDN serves whatever square size
 * is asked for. [appleArtworkUrl] swaps that segment for [px] so Hive can fetch a cover at exactly the
 * resolution it means to keep. A URL with no size segment (or not Apple's) comes back unchanged.
 */
fun appleArtworkUrl(url: String, px: Int): String =
    if (url.startsWith("https://")) url.replace(Regex("""/\d+x\d+bb\."""), "/${px}x${px}bb.") else url

/**
 * The square cover size Auto-tag embeds into a song's file: the largest the embed pipeline keeps
 * ([coverJpeg] in the tag editor caps at this), so an auto-tagged song carries a cover crisp enough for a
 * phone screen and a watch face — not the smaller one the album look-up shows in its row. Apple serves this
 * size for essentially every release.
 */
const val AUTO_TAG_COVER_PX = 1600
