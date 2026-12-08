package org.ytm.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaySyncTest {
    private fun play(id: String, at: Long, listened: Long = 60_000, rowId: Long = 0) = PlayRow(
        id = rowId, videoId = id, title = id, artist = "A", artistId = null, album = null, albumId = null,
        cover = null, durationMs = 180_000, playedAt = at, listenedMs = listened,
    )
    private fun jam(id: String, at: Long, ended: Long? = null) = JamRow(id, "CODE", host = true, startedAt = at, endedAt = ended)
    private fun member(jam: String, who: String, at: Long, left: Long? = null) =
        JamMemberRow(jamId = jam, memberId = who, name = who, you = false, joinedAt = at, leftAt = left)

    @Test
    fun two_phones_together_have_every_play_once() {
        val phone = PlaySnapshot(plays = listOf(play("a", 1, rowId = 7), play("b", 2, rowId = 8)))
        val drive = PlaySnapshot(plays = listOf(play("b", 2, rowId = 3), play("c", 3, rowId = 4)))
        val merged = mergeSnapshots(phone, drive)
        assertEquals(listOf("a" to 1L, "b" to 2L, "c" to 3L), merged.plays.map { it.key() })
        // Row IDs mean nothing on another phone.
        assertTrue(merged.plays.all { it.id == 0L })
    }

    @Test
    fun the_same_song_twice_is_two_plays() {
        val merged = mergeSnapshots(PlaySnapshot(plays = listOf(play("a", 1))), PlaySnapshot(plays = listOf(play("a", 5))))
        assertEquals(2, merged.plays.size)
    }

    @Test
    fun merging_again_changes_nothing() {
        val phone = PlaySnapshot(plays = listOf(play("a", 1)), jams = listOf(jam("j", 1)), members = listOf(member("j", "m", 1)))
        val drive = PlaySnapshot(plays = listOf(play("b", 2)), jams = listOf(jam("j", 1, ended = 9)))
        val once = mergeSnapshots(phone, drive)
        assertEquals(once, mergeSnapshots(once, drive))
        assertEquals(once, mergeSnapshots(once, phone))
        assertTrue(changesFor(once, mergeSnapshots(once, drive)).isEmpty)
    }

    @Test
    fun a_jam_one_phone_saw_end_ends_on_the_other() {
        val phone = PlaySnapshot(jams = listOf(jam("j", 1)), members = listOf(member("j", "m", 1)))
        val drive = PlaySnapshot(jams = listOf(jam("j", 1, ended = 9)), members = listOf(member("j", "m", 1, left = 8)))
        val merged = mergeSnapshots(phone, drive)
        assertEquals(9L, merged.jams.single().endedAt)
        val changes = changesFor(phone, merged)
        assertEquals(listOf("j" to 9L), changes.jamEnds)
        assertEquals(8L, changes.memberLeaves.single().leftAt)
        assertTrue(changes.jams.isEmpty() && changes.members.isEmpty())
    }

    @Test
    fun only_what_this_phone_lacks_is_added() {
        val phone = PlaySnapshot(plays = listOf(play("a", 1)))
        val merged = mergeSnapshots(phone, PlaySnapshot(plays = listOf(play("a", 1), play("b", 2))))
        val changes = changesFor(phone, merged)
        assertEquals(listOf("b" to 2L), changes.plays.map { it.key() })
        assertNull(changes.clearBefore)
    }

    @Test
    fun history_cleared_on_one_phone_goes_on_all() {
        val phone = PlaySnapshot(plays = listOf(play("old", 1), play("new", 20)), jams = listOf(jam("j", 2)),
            members = listOf(member("j", "m", 2)), votes = listOf(JamVoteRow("j", "old", 1, 0)))
        val drive = PlaySnapshot(clearedAt = 10)
        val merged = mergeSnapshots(phone, drive)
        assertEquals(10L, merged.clearedAt)
        assertEquals(listOf("new"), merged.plays.map { it.videoId })
        assertTrue(merged.jams.isEmpty() && merged.members.isEmpty() && merged.votes.isEmpty())
        assertEquals(10L, changesFor(phone, merged).clearBefore)
    }

    @Test
    fun the_vote_tally_that_saw_more_wins() {
        val merged = mergeSnapshots(
            PlaySnapshot(jams = listOf(jam("j", 1)), votes = listOf(JamVoteRow("j", "s", 1, 0))),
            PlaySnapshot(jams = listOf(jam("j", 1)), votes = listOf(JamVoteRow("j", "s", 2, 1))),
        )
        assertEquals(JamVoteRow("j", "s", 2, 1), merged.votes.single())
    }
}

class DriveFileTest {
    @Test
    fun the_drive_file_reads_back_as_written() {
        val snapshot = PlaySnapshot(
            clearedAt = 5,
            plays = listOf(
                PlayRow(videoId = "v1", title = "Sóng — \"quoted\"", artist = "A", artistId = "UC1", album = null, albumId = null,
                    cover = "https://x/y.jpg", durationMs = 200_000, playedAt = 10, listenedMs = 90_000, jamId = "j", addedBy = "Sam"),
                PlayRow(videoId = "v2", title = "T", artist = "B", artistId = null, album = "Al", albumId = "MPRE", cover = null,
                    durationMs = 1, playedAt = 11, listenedMs = 1),
            ),
            jams = listOf(JamRow("j", "ABCD", host = false, startedAt = 9, endedAt = null), JamRow("k", "EFGH", true, 12, 20)),
            members = listOf(JamMemberRow(jamId = "j", memberId = "m", name = "Sam", you = true, joinedAt = 9, leftAt = 15)),
            reactions = listOf(JamReactionRow(jamId = "j", videoId = null, emoji = "🔥", name = "Sam", you = false, at = 10)),
            votes = listOf(JamVoteRow("j", "v1", 2, 1)),
        )
        assertEquals(snapshot, decode(encode(snapshot)))
    }

    @Test
    fun a_file_from_a_newer_tarane_is_refused_not_misread() {
        val newer = java.io.ByteArrayOutputStream().also { out ->
            java.util.zip.GZIPOutputStream(out).use { it.write("""{"version":2,"plays":[]}""".toByteArray()) }
        }.toByteArray()
        try {
            decode(newer)
            org.junit.Assert.fail("read a newer file")
        } catch (_: DriveSync.NewerFile) {
        }
    }
}
