package org.ytm.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SnoozeTest {
    private val now = 1_000_000L

    @Test
    fun a_snooze_survives_storage() {
        val snooze = Snooze(Snooze.Kind.ARTIST, "UC123", "Tab\there", now + 5)
        assertEquals(snooze.copy(label = "Tab here"), Snooze.decode(snooze.encode()))
        assertEquals(null, Snooze.decode("SONG\tabc"))
    }

    @Test
    fun songs_are_covered_by_themselves_or_any_artist_until_it_ends() {
        val list = listOf(
            Snooze(Snooze.Kind.SONG, "song1", "Song", now + 1000),
            Snooze(Snooze.Kind.ARTIST, "UCabc", "Ana", now + 1000),
            Snooze(Snooze.Kind.ARTIST, Snooze.nameKey("Sam  "), "Sam", now + 1000),
            Snooze(Snooze.Kind.SONG, "old", "Old", now - 1),
        )
        assertTrue(list.covers("song1", emptyList(), emptyList(), now))
        assertTrue(list.covers("x", listOf(null, "UCabc"), listOf("Bo", "Ana"), now))
        // Credited without a page: matched by name, case and spaces aside.
        assertTrue(list.covers("x", listOf(null), listOf("SAM"), now))
        assertFalse(list.covers("old", emptyList(), emptyList(), now))
        assertFalse(list.covers("song1", emptyList(), emptyList(), now + 2000))
        assertEquals(3, list.active(now).size)
    }
}
