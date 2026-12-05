package org.ytm.app.core

import org.junit.Assert.assertEquals
import org.junit.Test

class JamStatsTest {
    private val min = 60_000L

    private fun play(id: String, jam: String?, at: Long, by: String? = null) = PlayRow(
        videoId = id, title = id, artist = "a", artistId = null, album = null, albumId = null, cover = null,
        durationMs = 3 * min, playedAt = at, listenedMs = 3 * min, jamId = jam, addedBy = by,
    )

    private fun member(jam: String, id: String, name: String, from: Long, to: Long?, you: Boolean = false) =
        JamMemberRow(jamId = jam, memberId = id, name = name, you = you, joinedAt = from, leftAt = to)

    @Test
    fun a_jam_the_app_was_stopped_in_ends_at_its_last_sign_of_life() {
        val jams = listOf(JamRow("old", "AAA", true, 0, null), JamRow("live", "BBB", true, 100 * min, null))
        val plays = listOf(play("s", "old", 10 * min))
        val summaries = JamStats.summaries(jams, listOf(member("old", "m", "Sam", 0, null)), plays, now = 120 * min, liveId = "live")
        assertEquals(listOf("live", "old"), summaries.map { it.jam.id })
        assertEquals(20 * min, summaries[0].durationMs)
        // The play started at 10 min and lasted 3.
        assertEquals(13 * min, summaries[1].durationMs)
    }

    @Test
    fun companions_are_ranked_by_time_together_across_rooms() {
        val jams = listOf(JamRow("j1", "AAA", true, 0, 60 * min), JamRow("j2", "BBB", false, 100 * min, 130 * min))
        val members = listOf(
            member("j1", "me", "Me", 0, null, you = true),
            member("j1", "x", "sam", 0, 10 * min),
            member("j1", "y", "Ana", 0, null),
            // Sam again in a later room, with a new id and different case: the latest spelling is shown.
            member("j2", "z", "Sam ", 100 * min, null),
        )
        val plays = listOf(play("s1", "j1", 5 * min, by = "Sam"), play("s2", "j1", 30 * min), play("s3", "j2", 110 * min), play("solo", null, 200 * min))
        val companions = JamStats.companions(JamStats.summaries(jams, members, plays, now = 300 * min, liveId = null))
        assertEquals(listOf("Ana", "Sam"), companions.map { it.name })
        assertEquals(JamCompanion("Ana", 1, 60 * min, 2, 0), companions[0])
        assertEquals(JamCompanion("Sam", 2, 40 * min, 2, 1), companions[1])
    }

    @Test
    fun listen_time_reads_naturally() {
        assertEquals("under a minute", listenTime(59_000))
        assertEquals("12 min", listenTime(12 * min))
        assertEquals("1 h 05 min", listenTime(65 * min))
    }
}
