package org.ytm.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistReelsFeedTest {

    @Test
    fun instagramEmbedResolverValidatesShortcodesAndCdnHosts() {
        assertEquals("CxAbCdEf123", InstagramReelResolver.extractShortcode("https://www.instagram.com/reel/CxAbCdEf123/?utm_source=ig"))
        assertEquals("CxAbCdEf123", InstagramReelResolver.extractShortcode("CxAbCdEf123"))
        assertNull(InstagramReelResolver.extractShortcode("https://evil.example/video"))

        val validHtml = """{"video_url":"https:\/\/scontent.cdninstagram.com\/v\/t50.2886-16\/clip.mp4?oh=1\u0026oe=2"}"""
        assertEquals(
            "https://scontent.cdninstagram.com/v/t50.2886-16/clip.mp4?oh=1&oe=2",
            InstagramReelResolver.parseEmbedMp4Url(validHtml),
        )

        val doubleEscaped = """{\\\"video_url\\\":\\\"https:\\\/\\\/scontent.fbcdn.net\\\/v\\\/reel.mp4?a=1\u0026b=2\\\"}"""
        assertEquals(
            "https://scontent.fbcdn.net/v/reel.mp4?a=1&b=2",
            InstagramReelResolver.parseEmbedMp4Url(doubleEscaped),
        )

        val evilHtml = """{"video_url":"https:\/\/evil.example.com\/clip.mp4"}"""
        assertNull(InstagramReelResolver.parseEmbedMp4Url(evilHtml))
        assertFalse(InstagramReelResolver.isAllowedCdnUrl("http://scontent.cdninstagram.com/clip.mp4"))
    }

    @Test
    fun youtubeRssParserExtractsClipsAndRespectsShortsFilter() {
        val xml = """
            <feed>
              <entry>
                <yt:videoId>vid1</yt:videoId>
                <title>Official Teaser #shorts</title>
                <link rel="alternate" href="https://www.youtube.com/shorts/vid1"/>
                <published>2026-10-01T12:00:00Z</published>
              </entry>
              <entry>
                <yt:videoId>vid2</yt:videoId>
                <title>Full Documentary</title>
                <link rel="alternate" href="https://www.youtube.com/watch?v=vid2"/>
                <published>2026-09-20T12:00:00Z</published>
              </entry>
            </feed>
        """.trimIndent()
        val all = YouTubeChannelRssParser.parse(xml, "Test Artist", "UC123", shortsOnly = false)
        assertEquals(2, all.size)
        val shorts = YouTubeChannelRssParser.parse(xml, "Test Artist", "UC123", shortsOnly = true)
        assertEquals(1, shorts.size)
        assertEquals("yt:vid1", shorts.first().id)
    }

    @Test
    fun interleavingSpreadsArtistsRoundRobin() {
        fun clip(id: String, artist: String, ts: Long) = ArtistClip(
            id = id,
            source = ArtistClipSource.YOUTUBE_SHORT,
            artistName = artist,
            artistId = null,
            handle = null,
            videoUrl = null,
            thumbnailUrl = "",
            caption = "",
            publishedAtMs = ts,
            externalUrl = "",
        )
        val mixed = ArtistReelsFeed.interleaveByArtist(
            listOf(
                clip("a1", "Alpha", 100),
                clip("a2", "Alpha", 90),
                clip("b1", "Beta", 95),
                clip("b2", "Beta", 80),
            ),
        )
        assertEquals(listOf("a1", "b1", "a2", "b2"), mixed.map { it.id })
        assertTrue(mixed.zipWithNext().all { (x, y) -> x.artistName != y.artistName })
    }
}
