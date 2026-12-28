package org.ytm.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BackupAndCrashLogTest {

    @Test
    fun backupZipAndPlainJsonRoundTripCleanly() {
        val sampleJson = """{"version":2,"app":"Tarane","preferences":{"normalize":true,"loudness_target_lufs":-16}}"""
        val zipped = zipBackupJson(sampleJson)
        // ZIP magic header PK\x03\x04
        assertEquals(0x50.toByte(), zipped[0])
        assertEquals(0x4B.toByte(), zipped[1])

        assertEquals(sampleJson, unzipOrReadBackupJson(zipped))
        assertEquals(sampleJson, unzipOrReadBackupJson(sampleJson.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun playSnapshotAndTrackExtrasAndSessionsJsonRoundTrip() {
        val snapshot = PlaySnapshot(
            clearedAt = 1_700_000_000_000L,
            plays = listOf(
                PlayRow(
                    id = 42,
                    videoId = "abc123",
                    title = "Yellow",
                    artist = "Coldplay",
                    artistId = "UC1",
                    album = "Parachutes",
                    albumId = "MPRE1",
                    cover = "https://example.com/art.jpg",
                    durationMs = 269_000L,
                    playedAt = 1_700_100_000_000L,
                    listenedMs = 240_000L,
                    jamId = "jam-1",
                    addedBy = "Alex",
                ),
            ),
            jams = listOf(JamRow("jam-1", "ABCD", host = true, startedAt = 1_700_099_000_000L, endedAt = 1_700_120_000_000L)),
            members = listOf(JamMemberRow(1, "jam-1", "m1", "Alex", true, 1_700_099_000_000L, 1_700_120_000_000L)),
            reactions = listOf(JamReactionRow(1, "jam-1", "abc123", "🔥", "Alex", true, 1_700_105_000_000L)),
            votes = listOf(JamVoteRow("jam-1", "abc123", 3, 1)),
        )
        val decodedSnapshot = decodePlaySnapshotJson(encodePlaySnapshotJson(snapshot))
        assertEquals(snapshot.clearedAt, decodedSnapshot.clearedAt)
        assertEquals(1, decodedSnapshot.plays.size)
        assertEquals("Yellow", decodedSnapshot.plays[0].title)
        assertEquals("jam-1", decodedSnapshot.plays[0].jamId)
        assertEquals(1, decodedSnapshot.jams.size)
        assertEquals(1, decodedSnapshot.members.size)
        assertEquals(1, decodedSnapshot.reactions.size)
        assertEquals(3, decodedSnapshot.votes[0].up)

        val bookmarks = mapOf(
            "abc123" to listOf(TrackBookmark("b1", "abc123", 45_000L, "Chorus drop", 1_700_000_000L)),
        )
        val offsets = mapOf("abc123" to -300L, "sp:t:xyz" to 400L)
        val (decBookmarks, decOffsets) = parseTrackExtrasJson(encodeTrackExtrasJson(bookmarks, offsets))
        assertEquals(bookmarks, decBookmarks)
        assertEquals(offsets, decOffsets)

        val sessions = listOf(
            SavedSession(
                id = "sess-1",
                name = "Late night drive",
                createdAt = 1_700_000_000L,
                updatedAt = 1_700_000_500L,
                songs = listOf(SessionSong("abc123", "Yellow", listOf("Coldplay" to "UC1"), "Parachutes", "MPRE1", 269)),
                removedPositions = setOf(2),
            ),
        )
        val decSessions = decodeSavedSessionsJson(encodeSavedSessionsJson(sessions))
        assertEquals(sessions, decSessions)

        val summary = BackupSummary(true, playsCount = 12, bookmarksCount = 2, lyricsOffsetsCount = 1, customCoversCount = 3, sessionsCount = 1)
        val text = summary.describe("Restored")
        assertTrue(text.contains("settings & EQ/DSP"))
        assertTrue(text.contains("12 plays"))
        assertTrue(text.contains("2 bookmarks"))
        assertTrue(text.contains("1 lyrics nudge"))
        assertTrue(text.contains("3 custom covers"))
        assertTrue(text.contains("1 saved session"))
    }

    @Test
    fun crashLogSanitizesSecretsAndCapsRetention() {
        val raw = """
            java.lang.IllegalStateException: Auth failed for user.name@example.com
            Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.supersecret.token
            Cookie: sp_dc=AQA_secret_cookie_value; SAPISID=123456/abcdef; sessionid=private_value
            https://example.org/media?sig=private_signature
            api_key=AIzaSyDummyKeyValue1234567890123456
            openai=sk-proj-secret1234567890abcdef
            at /data/user/0/app.tarane/files/ytm/state.db
        """.trimIndent()
        val scrubbed = sanitizeCrashText(raw)
        assertFalse(scrubbed.contains("private_value"))
        assertFalse(scrubbed.contains("private_signature"))
        assertFalse("Email leaked: $scrubbed", scrubbed.contains("user.name@example.com"))
        assertFalse("Bearer token leaked: $scrubbed", scrubbed.contains("supersecret.token"))
        assertFalse("sp_dc leaked: $scrubbed", scrubbed.contains("AQA_secret_cookie_value"))
        assertFalse("SAPISID leaked: $scrubbed", scrubbed.contains("123456/abcdef"))
        assertFalse("AIza key leaked: $scrubbed", scrubbed.contains("AIzaSyDummyKeyValue"))
        assertFalse("OpenAI key leaked: $scrubbed", scrubbed.contains("sk-proj-secret"))
        assertFalse("User id path leaked: $scrubbed", scrubbed.contains("/data/user/0/"))
        assertTrue(scrubbed.contains("[redacted-email]"))
        assertTrue(scrubbed.contains("/data/user/[id]/"))

        val tempDir: File = Files.createTempDirectory("tarane_crash_test").toFile()
        try {
            for (i in 1..13) {
                LocalCrashLog.writeEntry(
                    tempDir,
                    CrashLogEntry(
                        id = "id$i",
                        timestampMs = 1_700_000_000_000L + i * 1_000L,
                        threadName = "main",
                        exceptionType = "java.lang.RuntimeException",
                        message = "Crash #$i",
                        appVersion = "1.4.0",
                        deviceInfo = "Android 15 · Test",
                        stackTrace = "java.lang.RuntimeException: Crash #$i\n\tat org.ytm.app.Test.run(Test.kt:1)",
                    ),
                )
            }
            val loaded = LocalCrashLog.readEntries(tempDir)
            assertEquals(10, loaded.size)
            assertEquals("id13", loaded.first().id)
            assertTrue(loaded.first().formatSanitizedReport().contains("Tarane Crash Report"))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
