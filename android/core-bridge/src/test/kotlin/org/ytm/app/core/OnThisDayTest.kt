package org.ytm.app.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class OnThisDayTest {
    private fun play(id: String) = PlayRow(
        videoId = id, title = id, artist = "a", artistId = null, album = null, albumId = null, cover = null,
        durationMs = 180_000, playedAt = 0, listenedMs = 180_000,
    )

    @Test
    fun years_come_before_months_and_thin_days_are_left_out() {
        val today = LocalDate.of(2026, 12, 8)
        val log = mapOf(
            LocalDate.of(2025, 12, 8) to listOf(play("a"), play("b"), play("a"), play("c")),
            LocalDate.of(2026, 9, 8) to listOf(play("x"), play("y"), play("z")),
            // Two songs only: not enough.
            LocalDate.of(2026, 12, 1) to listOf(play("p"), play("q"), play("p")),
        )
        val memories = OnThisDay.memories(today) { log[it].orEmpty() }
        assertEquals(listOf("1 year ago", "3 months ago"), memories.map { it.label })
        // Played twice that day, so it leads.
        assertEquals(listOf("a", "b", "c"), memories[0].songs.map { it.videoId })
        assertEquals(12, memories[0].minutes)
    }

    @Test
    fun a_leap_day_looks_back_to_the_28th() {
        val days = OnThisDay.candidates(LocalDate.of(2028, 2, 29)).map { it.second }
        assertEquals(LocalDate.of(2027, 2, 28), days.first())
        assertEquals(days.distinct(), days)
    }
}
