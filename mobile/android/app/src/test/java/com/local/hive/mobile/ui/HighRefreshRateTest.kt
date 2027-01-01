package com.local.hive.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [pickHighestRefreshMode] chooses the fastest display mode at the CURRENT resolution so Hive runs at
 * 120 Hz on a Pixel without ever switching resolution (which would blur the UI and cost power).
 */
class HighRefreshRateTest {
    // A Pixel-like panel: 60/90/120 Hz at full res, plus a lower-res 120 Hz mode that must be ignored.
    private val pixel = listOf(
        DisplayModeSpec(modeId = 1, width = 1344, height = 2992, refreshRate = 60f),
        DisplayModeSpec(modeId = 2, width = 1344, height = 2992, refreshRate = 90f),
        DisplayModeSpec(modeId = 3, width = 1344, height = 2992, refreshRate = 120f),
        DisplayModeSpec(modeId = 4, width = 1008, height = 2244, refreshRate = 120f),
    )

    @Test fun picksTheFastestModeAtTheCurrentResolution() {
        assertEquals(3, pickHighestRefreshMode(pixel, currentModeId = 1)) // from 60 Hz -> 120 Hz, same res
    }

    @Test fun neverSwitchesResolutionToGoFaster() {
        // Current mode is the lower-res 120 Hz one; there is no faster mode at THAT resolution, so leave it.
        assertNull(pickHighestRefreshMode(pixel, currentModeId = 4))
    }

    @Test fun noChangeWhenAlreadyAtTheTopRate() {
        assertNull(pickHighestRefreshMode(pixel, currentModeId = 3)) // already 120 Hz
    }

    @Test fun fractionalRatesAreNotAnUpgrade() {
        val modes = listOf(
            DisplayModeSpec(1, 1080, 1920, 59.94f),
            DisplayModeSpec(2, 1080, 1920, 60.0f),
        )
        assertNull(pickHighestRefreshMode(modes, currentModeId = 1)) // 59.94 -> 60 is not worth a switch
    }

    @Test fun aSixtyHertzPanelHasNothingToDo() {
        val sixtyOnly = listOf(DisplayModeSpec(1, 1080, 1920, 60f))
        assertNull(pickHighestRefreshMode(sixtyOnly, currentModeId = 1))
    }

    @Test fun unknownCurrentModeIsLeftAlone() {
        assertNull(pickHighestRefreshMode(pixel, currentModeId = 99))
    }
}
