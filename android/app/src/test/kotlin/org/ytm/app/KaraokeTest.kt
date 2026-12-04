package org.ytm.app

import org.junit.Assert.assertEquals
import org.junit.Test
import uniffi.ytm_ffi.LyricsPart

class KaraokeTest {
    private fun part(text: String, start: Int, end: Int) = LyricsPart(text, start.toUInt(), end.toUInt())

    private val line = "Hey boy come here"
    private val words = placeParts(line, listOf(part("Hey ", 1000, 1400), part("boy", 1400, 2000), part(" come", 2000, 2200), part("here", 2400, 3000)))

    @Test
    fun words_are_found_in_the_line_in_order() {
        assertEquals(listOf(0..2, 4..6, 8..11, 13..16), words.map { it.range })
    }

    @Test
    fun the_line_fills_as_far_as_the_singing_has_got() {
        assertEquals(-1f, sungChars(words, 900), 0f)
        // Half way through "boy": its first character and a half.
        assertEquals(5.5f, sungChars(words, 1700), 0.01f)
        // Between "come" and "here": "come" whole, "here" not begun.
        assertEquals(12f, sungChars(words, 2300), 0.01f)
        assertEquals(17f, sungChars(words, 5000), 0.01f)
    }

    @Test
    fun a_word_not_in_the_line_is_left_out() {
        assertEquals(listOf(0..2), placeParts("Hey", listOf(part("Hey", 0, 100), part("nope", 100, 200))).map { it.range })
    }
}
