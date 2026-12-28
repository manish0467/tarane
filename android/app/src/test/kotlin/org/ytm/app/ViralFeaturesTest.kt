package org.ytm.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ytm.app.core.PlayRow

class ViralFeaturesTest {

    @Test
    fun parseMusicLinkHandlesYoutubeAndSpotifyLinksInSharedText() {
        assertEquals(
            MusicDeepLink.Track("dQw4w9WgXcQ", isSpotify = false),
            parseMusicLink("https://music.youtube.com/watch?v=dQw4w9WgXcQ&si=xyz"),
        )
        assertEquals(
            MusicDeepLink.Track("dQw4w9WgXcQ", isSpotify = false),
            parseMusicLink("Listen to this! https://youtu.be/dQw4w9WgXcQ?t=12"),
        )
        assertEquals(
            MusicDeepLink.Playlist("PL1234567890", isSpotify = false, rawUrl = "https://music.youtube.com/playlist?list=PL1234567890"),
            parseMusicLink("https://music.youtube.com/playlist?list=PL1234567890"),
        )
        assertEquals(
            MusicDeepLink.Track("sp:t:4cOdK2wGLETKBW3PvgPWqT", isSpotify = true),
            parseMusicLink("Check this out: https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT?si=abc123"),
        )
        assertEquals(
            MusicDeepLink.Playlist("sp:pl:37i9dQZF1DXcBWIGoYBM5M", isSpotify = true, rawUrl = "https://open.spotify.com/intl-en/playlist/37i9dQZF1DXcBWIGoYBM5M"),
            parseMusicLink("https://open.spotify.com/intl-en/playlist/37i9dQZF1DXcBWIGoYBM5M"),
        )
        assertEquals(
            MusicDeepLink.Album("sp:al:4aawyAB9vmqN3uQ7FjRGTy", isSpotify = true),
            parseMusicLink("https://open.spotify.com/album/4aawyAB9vmqN3uQ7FjRGTy"),
        )
        assertEquals(
            MusicDeepLink.Artist("sp:ar:4gzpq5DPGxSnKTe4SA8HAU", isSpotify = true),
            parseMusicLink("https://open.spotify.com/artist/4gzpq5DPGxSnKTe4SA8HAU"),
        )
        assertNull(parseMusicLink("just some random text"))
        assertNull(parseMusicLink("https://example.com/not-music"))
    }

    @Test
    fun wrappedStatsComputesStreakTotalsAndTopLists() {
        val day = 86_400_000L
        val baseDay = 20_000L * day + 14 * 3_600_000L // 14:00 UTC
        val rows = listOf(
            PlayRow(1, "v1", "Yellow", "Coldplay", "a1", null, null, null, 240_000, baseDay, 240_000),
            PlayRow(2, "v1", "Yellow", "Coldplay", "a1", null, null, null, 240_000, baseDay + day, 240_000),
            PlayRow(3, "v2", "Clocks", "Coldplay", "a1", null, null, null, 300_000, baseDay + 2 * day, 300_000),
            PlayRow(4, "v3", "Starboy", "The Weeknd", "a2", null, null, null, 210_000, baseDay + 3 * day, 210_000),
        )
        val stats = WrappedStats.compute("Week", rows)
        assertEquals("Week", stats.periodLabel)
        assertEquals(16L, stats.minutes)
        assertEquals(4, stats.plays)
        assertEquals(3, stats.uniqueSongs)
        assertEquals(2, stats.uniqueArtists)
        assertEquals(4, stats.streakDays)
        assertEquals("Yellow", stats.topSongs.first().first)
        assertEquals("Coldplay", stats.topArtists.first().first)
        assertTrue(stats.personaTitle.isNotBlank())
    }

    @Test
    fun widgetStudioCatalogContainsAllFiveWidgets() {
        assertEquals(5, TARANE_WIDGET_CATALOG.size)
        assertEquals(5, TARANE_WIDGET_CATALOG.map { it.title }.toSet().size)
    }

    @Test
    fun parseOEmbedAndSpotifyHtmlExtractRealTrackMetadata() {
        val ytJson = """{"title":"Never Gonna Give You Up","author_name":"Rick Astley - Topic","thumbnail_url":"https:\/\/i.ytimg.com\/vi\/dQw4w9WgXcQ\/hqdefault.jpg"}"""
        val yt = parseOEmbedTrackMetadata(ytJson)
        assertEquals("Never Gonna Give You Up", yt?.title)
        assertEquals("Rick Astley", yt?.artist)
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", yt?.thumbnailUrl)

        val spHtml = """
            <html><head>
            <title>Yellow - song and lyrics by Coldplay | Spotify</title>
            <meta property="og:title" content="Yellow" />
            <meta property="og:description" content="Coldplay · Parachutes · Song · 2000" />
            <meta property="og:image" content="https://i.scdn.co/image/ab67616d0000b2739164bafe9aaa168d93f4816a" />
            </head></html>
        """.trimIndent()
        val sp = parseSpotifyHtmlMetadata(spHtml)
        assertEquals("Yellow", sp?.title)
        assertEquals("Coldplay", sp?.artist)
        assertEquals("https://i.scdn.co/image/ab67616d0000b2739164bafe9aaa168d93f4816a", sp?.thumbnailUrl)
    }

    @Test
    fun qrCodeEncoderMatchesIsoFormatBitsAndBuildsFinderPatterns() {
        // ISO/IEC 18004 standard format string for EC level L, Mask 0 = 111011111000100 (0x77C4)
        assertEquals(0x77C4, QrCodeEncoder.formatBitsL(0))
        val url = "http://192.168.1.42:8765/#token=" + "A".repeat(26)
        val matrix = QrCodeEncoder.encode(url)
        assertTrue(matrix != null && matrix.size == 33) // Version 4 (33x33)
        // Top-left finder corners are dark, separator at (7, 0) is light
        assertTrue(matrix!![0][0] && matrix[0][6] && matrix[6][0] && matrix[3][3])
        assertTrue(!matrix[7][0] && !matrix[0][7])
    }

    @Test
    fun formatQueueRemainingHandlesMinutesHoursAndUnknown() {
        assertNull(formatQueueRemaining(emptyList()))
        assertNull(formatQueueRemaining(listOf(null, 0L)))
        assertEquals("<1 min left", formatQueueRemaining(listOf(42_000L)))
        assertEquals("7 min left", formatQueueRemaining(listOf(240_000L, 210_000L)))
        assertEquals("1h 15m left", formatQueueRemaining(listOf(4_500_000L)))
    }
}
