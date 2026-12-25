package com.local.hive.mobile.playback

/**
 * Circuit-breaker for the Always-On-Display / doze wake loop.
 *
 * While the phone is locked and dozing on a charger (or docked in the car) with music playing, the
 * lock-screen player can be auto-launched by a doze->on / dreaming-stopped signal, be covered again by
 * the keyguard within a few hundred ms, close, let the screen re-doze, and then be launched again on the
 * next flip -- a self-sustaining storm. Each cycle restarts playback, so the music never plays for more
 * than a moment. (Confirmed from a real car-log: dozens of open->cover->close cycles with ~60 playback
 * restarts across a night docked.)
 *
 * The signature that tells a loop apart from ordinary use is simple: in the loop the card is covered
 * almost immediately, over and over, and never stays up for the user; a real wake the user looks at
 * keeps the card resumed for seconds. So: count "launched, then covered within the re-assert window"
 * events; once [strikesToTrip] land inside [windowMs], suppress further auto-launches for [cooldownMs]
 * so playback and the dozing screen are left alone. A healthy show (the card actually stayed up) clears
 * the strikes at once, and the suppression auto-expires, so a genuine wake is missed for at most one
 * cooldown even if the loop never recurs.
 *
 * Pure: no Android types, the caller passes the clock, so it is unit-tested directly.
 */
class WakeLoopGuard(
    private val windowMs: Long = 90_000L,
    private val strikesToTrip: Int = 3,
    private val cooldownMs: Long = 90_000L,
) {
    private val immediateCovers = ArrayDeque<Long>()
    private var suppressUntil = 0L

    /** True while auto-launches are being suppressed to break a wake loop. */
    fun suppressed(now: Long): Boolean = now < suppressUntil

    /**
     * The card opened but the keyguard covered it again within the re-assert window (the loop signature).
     * Prunes strikes older than [windowMs]; once [strikesToTrip] remain, trips the breaker for [cooldownMs].
     */
    fun recordImmediateCover(now: Long) {
        if (now < suppressUntil) return // already tripped; don't re-arm off the storm it is suppressing
        immediateCovers.addLast(now)
        while (immediateCovers.isNotEmpty() && now - immediateCovers.first() > windowMs) immediateCovers.removeFirst()
        if (immediateCovers.size >= strikesToTrip) {
            suppressUntil = now + cooldownMs
            immediateCovers.clear()
        }
    }

    /** The card actually stayed up for the user (resumed well past the re-assert window): not a loop. */
    fun recordHealthyShow(now: Long) {
        immediateCovers.clear()
        suppressUntil = 0L
    }
}
