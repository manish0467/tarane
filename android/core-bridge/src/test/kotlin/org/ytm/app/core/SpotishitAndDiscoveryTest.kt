package org.ytm.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class SpotishitAndDiscoveryTest {

    @Test
    fun eqShareCodeRoundTripsAndRejectsGarbage() {
        val levels = mapOf(31 to 400, 62 to 250, 1000 to -150, 16000 to 500)
        val code = EqShareCode.encode(levels, "Studio Warm")
        assertTrue(code.startsWith("TRN-EQ1:"))
        val decoded = EqShareCode.decode(code)
        assertNotNull(decoded)
        assertEquals("Studio Warm", decoded!!.first)
        assertEquals(levels, decoded.second)
        assertNull(EqShareCode.decode("not-a-code"))
        assertNull(EqShareCode.decode("TRN-EQ1:!!!invalid!!!"))
    }

    @Test
    fun skipFatiguePromptsOnceAfterThreeEarlySkips() {
        val tracker = SkipFatigueTracker(threshold = 3, earlySkipMs = 15_000L)
        assertFalse(tracker.recordSkip("t1", 4_000L, 180_000L))
        assertFalse(tracker.recordSkip("t1", 10_000L, 180_000L))
        // Late skip doesn't count
        assertFalse(tracker.recordSkip("t1", 45_000L, 180_000L))
        assertTrue(tracker.recordSkip("t1", 2_000L, 180_000L))
        // Doesn't nag again for the same song
        assertFalse(tracker.recordSkip("t1", 2_000L, 180_000L))
        tracker.reset("t1")
        assertEquals(0, tracker.count("t1"))
    }

    @Test
    fun autoEqLibrarySearchesAndInterpolatesBands() {
        val hits = AutoEqLibrary.search("sony xm5")
        assertTrue(hits.any { it.name == "WH-1000XM5" })
        val chu = AutoEqLibrary.search("chu ii").first()
        // Exact band
        assertEquals(50, chu.gainHundredths(31))
        // Interpolated band between 1000 (50) and 2000 (50)
        assertEquals(50, chu.gainHundredths(1500))
    }

    @Test
    fun daylistGroupsByTimeOfDayAndWeekday() {
        val utc = TimeZone.getTimeZone("UTC")
        fun ts(dayOfWeek: Int, hour: Int): Long {
            return Calendar.getInstance(utc).apply {
                set(2026, Calendar.MAY, 4, hour, 30, 0) // May 4 2026 is Monday
                set(Calendar.MILLISECOND, 0)
                set(Calendar.DAY_OF_WEEK, dayOfWeek)
            }.timeInMillis
        }
        val lateNight = PlayRow(
            videoId = "night1",
            title = "Midnight City",
            artist = "M83",
            artistId = null,
            album = "Hurry Up",
            albumId = null,
            cover = null,
            durationMs = 240_000L,
            playedAt = ts(Calendar.MONDAY, 23),
            listenedMs = 240_000L,
        )
        val morning = PlayRow(
            videoId = "morn1",
            title = "Wake Up",
            artist = "Arcade Fire",
            artistId = null,
            album = "Funeral",
            albumId = null,
            cover = null,
            durationMs = 200_000L,
            playedAt = ts(Calendar.MONDAY, 8),
            listenedMs = 200_000L,
        )
        val mix = DaylistBuilder.build(listOf(lateNight, morning), nowMs = ts(Calendar.MONDAY, 23), timeZone = utc)
        assertNotNull(mix)
        assertEquals(DayBucket.LATE_NIGHT, mix!!.bucket)
        assertEquals("night1", mix.tracks.first().id)
        assertTrue(mix.title.contains("Late Night"))
    }

    @Test
    fun customLrcParserHandlesMultipleTimestampsAndFormatsCleanly() {
        val raw = """
            [00:12.50]First line
            [00:25.100][01:02.0]Chorus line
            plain metadata ignored
        """.trimIndent()
        val parsed = CustomLrcParser.parse(raw)
        assertEquals(3, parsed.size)
        assertEquals(12_500L, parsed[0].timeMs)
        assertEquals("First line", parsed[0].text)
        assertEquals(25_100L, parsed[1].timeMs)
        assertEquals(62_000L, parsed[2].timeMs)
        val formatted = CustomLrcParser.format(parsed)
        assertTrue(formatted.contains("[00:12.50]First line"))
    }
}
