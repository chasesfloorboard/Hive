package com.local.hive.mobile.data

/**
 * A per-song start/stop trim: play only the slice `[startMs, endMs)` of a file.
 *
 * This is the mobile side of Hive desktop's `START_TIME` / `END_TIME` tags
 * (desktop: `app/renderer/renderer.js` `parseTimeValue` + the tag-editor trim
 * fields). Desktop stores a time *string* in those tags and plays the slice;
 * mobile stores the same tags, caches the parsed milliseconds in Room for fast
 * lookup, and applies the slice with media3's `ClippingConfiguration`.
 *
 * Pure and dependency-free so the parsing, validation and clamping are
 * unit-testable without a device; the Room cache, the jaudiotagger read/write
 * and the player wiring are built around it.
 */
object SongTrim {
    /** seconds / `m:ss` / `h:mm:ss`, each optionally with a `.fraction` — the same shape desktop accepts. */
    private val TIME = Regex("""^\d+(?::\d{1,2}(?::\d{1,2})?)?(?:\.\d+)?$""")

    /** A trim in milliseconds. [endMs] `== 0` means "to the natural end of the song". */
    data class Trim(val startMs: Long, val endMs: Long) {
        val isEmpty: Boolean get() = startMs <= 0L && endMs <= 0L
    }

    /**
     * A time the user typed, or a `START_TIME`/`END_TIME` tag value, as milliseconds.
     * Accepts `"83"`, `"83.5"`, `"1:23"`, `"1:02:03"`. Blank → `0`. Malformed → `null`.
     */
    fun parseMs(text: String?): Long? {
        val s = text?.trim().orEmpty()
        if (s.isEmpty()) return 0L
        if (!TIME.matches(s)) return null
        val secs: Double = if (':' in s) {
            val nums = s.split(':').map { it.toDoubleOrNull() ?: return null }
            when (nums.size) {
                2 -> nums[0] * 60 + nums[1]
                3 -> nums[0] * 3600 + nums[1] * 60 + nums[2]
                else -> return null
            }
        } else {
            s.toDoubleOrNull() ?: return null
        }
        return (secs * 1000).toLong().coerceAtLeast(0L)
    }

    /** Milliseconds → a friendly `m:ss` / `h:mm:ss` (with `.d` only when there's a fraction), for the UI. Blank for `<= 0`. */
    fun display(ms: Long): String {
        if (ms <= 0L) return ""
        val whole = ms / 1000
        val frac = ms % 1000
        val h = whole / 3600
        val m = (whole % 3600) / 60
        val sec = whole % 60
        val secStr = if (frac == 0L) "%02d".format(sec) else "%02d.%d".format(sec, frac / 100)
        return if (h > 0) "%d:%02d:%s".format(h, m, secStr) else "%d:%s".format(m, secStr)
    }

    /** Milliseconds → the plain-seconds string written to the file tag (e.g. `"83.5"`); desktop parses it straight back. Blank for `<= 0`. */
    fun tagValue(ms: Long): String {
        if (ms <= 0L) return ""
        val frac = ms % 1000
        return if (frac == 0L) (ms / 1000).toString() else "%.3f".format(ms / 1000.0).trimEnd('0').trimEnd('.')
    }

    /**
     * Validates the two time fields against the song length, mirroring desktop's messages.
     * Returns `null` when valid, else the error to show.
     */
    fun validate(startText: String?, endText: String?, durationMs: Long): String? {
        val start = startText?.trim().orEmpty()
        val end = endText?.trim().orEmpty()
        if ((start.isNotEmpty() && !TIME.matches(start)) || (end.isNotEmpty() && !TIME.matches(end))) {
            return "Start/stop time must be seconds or m:ss / h:mm:ss."
        }
        val startMs = parseMs(start) ?: return "Start/stop time must be seconds or m:ss / h:mm:ss."
        val endMs = parseMs(end) ?: return "Start/stop time must be seconds or m:ss / h:mm:ss."
        if (end.isNotEmpty() && endMs > 0 && start.isNotEmpty() && endMs <= startMs) {
            return "Stop time must be later than start time."
        }
        if (durationMs > 0 && start.isNotEmpty() && startMs >= durationMs) {
            return "Start time must be before the song ends (${display(durationMs)})."
        }
        if (durationMs > 0 && end.isNotEmpty() && endMs > durationMs + 500) {
            return "Stop time is past the end of the song (${display(durationMs)})."
        }
        return null
    }

    /**
     * Normalises raw start/stop milliseconds into an effective [Trim], clamped to the song
     * length, or `null` when there is nothing to trim (start at 0 and stop at/after the end).
     * [durationMs] `<= 0` means the length is unknown, so the stop is left as given.
     */
    fun normalize(startMs: Long, endMs: Long, durationMs: Long): Trim? {
        val start = startMs.coerceAtLeast(0L).let { if (durationMs > 0) it.coerceAtMost(durationMs) else it }
        // A stop at/after the real end is "no stop"; an unknown length keeps whatever was asked for.
        val end = when {
            endMs <= 0L -> 0L
            durationMs > 0 && endMs >= durationMs -> 0L
            else -> endMs
        }.let { if (it > 0 && it <= start) 0L else it }  // a stop that isn't after the start is meaningless
        return if (start <= 0L && end <= 0L) null else Trim(start, end)
    }

    /** Parse both time strings and [normalize]; `null` if blank/no-op/malformed. */
    fun from(startText: String?, endText: String?, durationMs: Long): Trim? {
        val start = parseMs(startText) ?: return null
        val end = parseMs(endText) ?: return null
        return normalize(start, end, durationMs)
    }
}
