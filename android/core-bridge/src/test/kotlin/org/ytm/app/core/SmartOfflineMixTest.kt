package org.ytm.app.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SmartOfflineMixTest {
    /** Songs as "artist:n", best first. */
    private fun mix(ranked: List<String>, size: Int) = SmartOffline.diversify(ranked, size) { it.substringBefore(':') }

    @Test
    fun one_artist_cant_fill_the_mix_while_others_wait() {
        val ranked = (1..8).map { "a:$it" } + listOf("b:1", "c:1")
        // Four places: at most two for one artist while b and c are left out.
        val picked = mix(ranked, 4)
        assertEquals(listOf("a:1", "a:2", "b:1", "c:1"), picked)
    }

    @Test
    fun songs_held_back_fill_the_mix_when_nothing_else_is_left() {
        val ranked = (1..5).map { "a:$it" } + listOf("b:1")
        assertEquals(listOf("a:1", "a:2", "b:1", "a:3"), mix(ranked, 4))
    }

    @Test
    fun a_short_list_is_kept_whole() {
        val ranked = listOf("a:1", "a:2", "a:3")
        assertEquals(ranked, mix(ranked, 5))
    }
}
