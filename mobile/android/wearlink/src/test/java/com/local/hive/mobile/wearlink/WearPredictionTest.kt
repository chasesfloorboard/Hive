package com.local.hive.mobile.wearlink

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WearPredictionTest {
    private val a = WearState(hasSong = true, title = "A", artist = "X", isPlaying = true, positionMs = 30_000,
        upNext = listOf(WearSong("B", "Y")))

    @Test fun `play-pause stays predicted until the phone has actually paused`() {
        val predicted = a.copy(isPlaying = false)
        // The phone's next update is still "playing" (sent before it acted on the tap): keep the prediction.
        assertFalse(WearPrediction.settled(WearTap.TOGGLE, a, predicted, a.copy(positionMs = 31_000)))
        assertTrue(WearPrediction.settled(WearTap.TOGGLE, a, predicted, a.copy(isPlaying = false)))
    }

    @Test fun `next stays on the predicted song until the phone is on it`() {
        val predicted = WearLink.advanceToNext(a)
        assertFalse(WearPrediction.settled(WearTap.NEXT, a, predicted, a))
        assertTrue(WearPrediction.settled(WearTap.NEXT, a, predicted, a.copy(title = "B", artist = "Y", positionMs = 0, upNext = emptyList())))
    }

    @Test fun `previous settles on a restart or on the song before`() {
        val predicted = a.copy(positionMs = 0)
        assertFalse(WearPrediction.settled(WearTap.PREVIOUS, a, predicted, a.copy(positionMs = 30_500)))
        assertTrue(WearPrediction.settled(WearTap.PREVIOUS, a, predicted, a.copy(positionMs = 200)))
        assertTrue(WearPrediction.settled(WearTap.PREVIOUS, a, predicted, a.copy(title = "Z", artist = "W")))
    }
}
