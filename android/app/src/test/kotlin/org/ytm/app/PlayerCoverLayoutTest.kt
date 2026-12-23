package org.ytm.app

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerCoverLayoutTest {
    @Test
    fun usesFullWidthWhenVerticalSpaceAllows() {
        assertEquals(
            1059,
            nowPlayingCoverSidePx(availableWidthPx = 1059, availableHeightPx = 1140, maxSidePx = 1320),
        )
    }

    @Test
    fun shrinksToRemainingHeightWhenLyricsReduceVerticalSpace() {
        assertEquals(
            915,
            nowPlayingCoverSidePx(availableWidthPx = 1059, availableHeightPx = 915, maxSidePx = 1320),
        )
    }

    @Test
    fun respectsMaxCoverCapOnWideScreens() {
        assertEquals(
            1320,
            nowPlayingCoverSidePx(availableWidthPx = 1800, availableHeightPx = 1600, maxSidePx = 1320),
        )
    }

    @Test
    fun clampsNonPositiveSpaceToZero() {
        assertEquals(
            0,
            nowPlayingCoverSidePx(availableWidthPx = 1059, availableHeightPx = -24, maxSidePx = 1320),
        )
    }
}
