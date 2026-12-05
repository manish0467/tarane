package org.ytm.app.search

import org.junit.Assert.assertEquals
import org.junit.Test
import uniffi.ytm_ffi.Link
import uniffi.ytm_ffi.Track

class OfflineSearchTest {
    private fun song(id: String, title: String, artist: String, album: String? = null) =
        Track(id, title, listOf(Link(artist, null)), album?.let { Link(it, null) }, null, emptyList(), null, null, false, false, false, null)

    private val phone = listOf(
        song("a", "honeybee", "The Head and the Heart"),
        song("b", "Going Bad (feat. Drake)", "Meek Mill", "Championships"),
        song("c", "deja vu", "Olivia Rodrigo", "SOUR"),
    )

    private fun ids(query: String) = songsMatching(phone, query).map { it.id }

    @Test
    fun finds_by_title_artist_or_album() {
        assertEquals(listOf("a"), ids("honey"))
        assertEquals(listOf("b"), ids("meek"))
        assertEquals(listOf("c"), ids("sour"))
    }

    @Test
    fun every_word_has_to_match_the_start_of_a_word() {
        assertEquals(listOf("b"), ids("going drake"))
        assertEquals(emptyList<String>(), ids("going olivia"))
        assertEquals(emptyList<String>(), ids("oney"))
    }

    @Test
    fun case_and_punctuation_dont_matter() {
        assertEquals(listOf("c"), ids("DEJA VU"))
        assertEquals(listOf("b"), ids("feat drake"))
    }

    @Test
    fun nothing_typed_matches_nothing() {
        assertEquals(emptyList<String>(), ids("   "))
    }
}
