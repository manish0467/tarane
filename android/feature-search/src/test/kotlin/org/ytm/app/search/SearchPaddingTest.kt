package org.ytm.app.search

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchPaddingTest {
    @Test
    fun keyboard_closed_keeps_chrome_plus_breathing_room() {
        assertEquals(184.dp, searchListBottomPadding(chromeBottom = 168.dp, imeBottom = 0.dp))
    }

    @Test
    fun keyboard_rising_below_chrome_avoids_jump() {
        val ime = 90.dp
        val padding = searchListBottomPadding(chromeBottom = 168.dp, imeBottom = ime)
        assertEquals(184.dp, ime + padding)
    }

    @Test
    fun keyboard_open_above_chrome_leaves_free_space_above_keyboard() {
        assertEquals(16.dp, searchListBottomPadding(chromeBottom = 168.dp, imeBottom = 320.dp))
    }
}
