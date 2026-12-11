package org.ytm.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedSessionsTest {
    private fun song(id: String) = SessionSong(id, "Song $id", listOf("Artist" to "UC1"), durationS = 200)
    private fun session(id: String, updated: Long, name: String = id, deleted: Boolean = false, created: Long = 1) =
        SavedSession(id, name, created, updated, if (deleted) emptyList() else listOf(song("a"), song("b")), deleted)

    @Test
    fun sessions_from_two_phones_come_together() {
        val merged = mergeSessions(listOf(session("x", 1, created = 1)), listOf(session("y", 2, created = 2)))
        assertEquals(listOf("y", "x"), merged.map { it.id })
    }

    @Test
    fun the_later_change_wins() {
        val merged = mergeSessions(listOf(session("x", 5, name = "Renamed")), listOf(session("x", 1, name = "Old")))
        assertEquals("Renamed", merged.single().name)
        assertEquals(merged, mergeSessions(listOf(session("x", 1, name = "Old")), listOf(session("x", 5, name = "Renamed"))))
    }

    @Test
    fun a_deletion_reaches_the_other_phone_and_stays() {
        val merged = mergeSessions(listOf(session("x", 1)), listOf(session("x", 3, deleted = true)))
        assertTrue(merged.single().deleted)
        // The other phone, still holding the session, doesn't bring it back.
        assertTrue(mergeSessions(merged, listOf(session("x", 1))).single().deleted)
    }

    @Test
    fun concurrent_removals_keep_the_other_occurrence_of_a_repeated_song() {
        val original = session("x", 1).copy(songs = listOf(song("a"), song("b"), song("a"), song("c")))
        val first = original.withoutSongs(setOf(0)).withoutSongs(setOf(2)).copy(updatedAt = 2)
        val second = original.withoutSongs(setOf(1)).copy(updatedAt = 3, name = "Renamed")
        val merged = mergeSessions(listOf(first), listOf(second)).single()

        assertEquals("Renamed", merged.name)
        assertEquals(listOf(song("a")), merged.songs)
        assertEquals(setOf(0, 1, 3), merged.removedPositions)
        assertEquals(merged, decodeSessions(encodeSessions(listOf(merged))).single())
        assertEquals(listOf(merged), mergeSessions(listOf(merged), listOf(original)))
        assertTrue(mergeSessions(listOf(merged), listOf(session("x", 2, deleted = true))).single().deleted)
    }

    @Test
    fun merging_again_changes_nothing() {
        val once = mergeSessions(listOf(session("x", 1), session("y", 2, deleted = true)), listOf(session("z", 3)))
        assertEquals(once, mergeSessions(once, once))
        assertEquals(once, mergeSessions(once, emptyList()))
    }

    @Test
    fun the_file_reads_back_as_written() {
        val sessions = listOf(
            SavedSession("x", "Late night “drive”", 10, 12, listOf(
                SessionSong("dQw4w9WgXcQ", "Never", listOf("Rick" to "UC1", "Guest" to null), "Album", "MPRE1", 213,
                    "https://lh3.googleusercontent.com/a=w544", explicit = true, video = false, standsFor = "abcdefghijk"),
                SessionSong("v2", "Plain"),
            )),
            SavedSession("y", "", 5, 9, deleted = true),
        )
        assertEquals(sessions, decodeSessions(encodeSessions(sessions)))
    }

    @Test
    fun a_file_from_a_newer_tarane_is_refused() {
        val newer = java.io.ByteArrayOutputStream().also { out ->
            java.util.zip.GZIPOutputStream(out).use { it.write("""{"version":3,"sessions":[]}""".toByteArray()) }
        }.toByteArray()
        try { decodeSessions(newer); org.junit.Assert.fail("read a newer file") } catch (_: DriveSync.NewerFile) {}
    }
}
