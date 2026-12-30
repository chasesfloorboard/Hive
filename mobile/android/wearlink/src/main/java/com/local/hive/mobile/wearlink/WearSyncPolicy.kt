package com.local.hive.mobile.wearlink

/**
 * How much Hive pushes to the watch over the Wear Data Layer. Kept deliberately light: large, urgent, or
 * back-to-back transfers over Bluetooth can choke the Wear link and make it drop — and a reconnect then
 * flushes the whole backlog at once, knocking it straight back out (the phone↔watch disconnect
 * investigation, 2026-12-29). These are pure constants in one place, shared by the phone's publisher and
 * the watch, so the policy is easy to find, unit-tested, and can't drift between the two sides.
 */
object WearSyncPolicy {
    /** How many songs ahead of the current one the phone keeps full-quality covers on the watch for. One,
     *  not a long run-up, so a reconnect never has to flush a pile of large cover assets in one burst. */
    const val COVERS_AHEAD = 1

    /** Mark cover / now-playing DataItem puts "urgent"? No — urgent jumps the Bluetooth transfer queue and
     *  competes with the connection handshake itself. The live now-playing update already rides a separate
     *  small message, so the covers can sync in the background without hogging a fragile link. */
    const val URGENT_ASSETS = false

    /** Let the phone stream the whole watch-app APK over the link automatically? No — a multi-megabyte
     *  transfer over a shaky link can take the connection down. Watch-app updates are handled out of band. */
    const val AUTO_PUSH_WATCH_APK = false
}
