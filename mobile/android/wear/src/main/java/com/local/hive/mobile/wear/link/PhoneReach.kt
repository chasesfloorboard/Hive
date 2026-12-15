package com.local.hive.mobile.wear.link

/**
 * Whether the watch shows "Phone out of reach", and when it looks for the phone again.
 *
 * One missed check (a Bluetooth blip, Play services slow to answer) doesn't put the message up; two in a
 * row do. While the phone looks out of reach the watch keeps checking -- soon at first, then every 15 s --
 * so the message clears by itself once the phone answers. Anything heard from the phone clears it at once.
 */
class PhoneReach {
    var reachable = true
        private set
    private var misses = 0

    /** The phone was found, or sent something. */
    fun heard() {
        misses = 0
        reachable = true
    }

    /** A check found no phone running Hive. */
    fun missed() {
        misses++
        if (misses >= MISSES_BEFORE_OUT_OF_REACH) reachable = false
    }

    /** How long to wait before checking again, or null when the phone is answering and no recheck is due. */
    fun recheckInMs(): Long? = when {
        misses == 0 -> null
        misses < MISSES_BEFORE_OUT_OF_REACH -> 1_000L
        misses <= 4 -> 3_000L
        else -> 15_000L
    }

    companion object {
        const val MISSES_BEFORE_OUT_OF_REACH = 2
    }
}
