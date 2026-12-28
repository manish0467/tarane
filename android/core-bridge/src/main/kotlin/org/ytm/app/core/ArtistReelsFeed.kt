package org.ytm.app.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

enum class ArtistClipSource { INSTAGRAM_REEL, YOUTUBE_SHORT }

data class ArtistClip(
    val id: String,
    val source: ArtistClipSource,
    val artistName: String,
    val artistId: String?,
    val handle: String?,
    val videoUrl: String?,
    val thumbnailUrl: String,
    val caption: String,
    val publishedAtMs: Long,
    val externalUrl: String,
)

/**
 * Resolves public Instagram Reel/Post shortcodes into validated direct CDN `.mp4` URLs
 * via Instagram's public `/embed/` page (no cookies or login required).
 */
object InstagramReelResolver {
    private val SHORTCODE_REGEX = Regex("""instagram\.com/(?:reel|reels|p)/([A-Za-z0-9_-]{5,24})""", RegexOption.IGNORE_CASE)
    private val ESCAPED_DELIMITER = Regex("""\\+([/"])""")
    private val VIDEO_URL_PATTERNS = listOf(
        Regex(""""video_url"\s*:\s*"([^"]+)""""),
        Regex(""""playback_url"\s*:\s*"([^"]+)""""),
        Regex("""<video[^>]+src="([^"]+\.mp4[^"]*)""""),
    )

    fun extractShortcode(urlOrCode: String): String? {
        val trimmed = urlOrCode.trim()
        if (trimmed.matches(Regex("""^[A-Za-z0-9_-]{5,24}$"""))) return trimmed
        return SHORTCODE_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
    }

    /** Only allow HTTPS MP4 URLs hosted on Meta's verified CDN domains. */
    fun isAllowedCdnUrl(rawUrl: String): Boolean {
        val uri = runCatching { java.net.URI(rawUrl) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.userInfo != null || uri.port != -1) return false
        val host = uri.host?.lowercase() ?: return false
        val allowedHost = host.endsWith(".cdninstagram.com") || host.endsWith(".fbcdn.net") ||
            host == "cdninstagram.com" || host == "fbcdn.net"
        return allowedHost && uri.path.orEmpty().lowercase().endsWith(".mp4")
    }

    fun parseEmbedMp4Url(html: String): String? {
        // Match ReelVault's proven normalizer for double-escaped JSON inside Instagram embed scripts.
        val normalized = ESCAPED_DELIMITER.replace(html) { it.groupValues[1] }
            .replace("""\u0026""", "&")
            .replace("&amp;", "&")
        for (pattern in VIDEO_URL_PATTERNS) {
            val match = pattern.findAll(normalized)
                .map { it.groupValues[1] }
                .firstOrNull { isAllowedCdnUrl(it) }
            if (match != null) return match
        }
        return null
    }

    suspend fun resolveMp4(urlOrShortcode: String): String? = withContext(Dispatchers.IO) {
        val code = extractShortcode(urlOrShortcode) ?: return@withContext null
        val encoded = URLEncoder.encode(code, "UTF-8")
        // Try both /embed/ and /embed/captioned/ (no cookies needed, redirect-blocked like ReelVault).
        for (embedUrl in listOf(
            "https://www.instagram.com/reel/$encoded/embed/",
            "https://www.instagram.com/p/$encoded/embed/captioned/",
        )) {
            val found = fetchEmbed(embedUrl)
            if (found != null) return@withContext found
        }
        null
    }

    private fun fetchEmbed(embedUrl: String): String? = runCatching {
        val conn = (URL(embedUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 12_000
            instanceFollowRedirects = false
        }
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return@runCatching null
            conn.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(8192)
                val html = StringBuilder()
                while (html.length < 4_000_000) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    html.append(buffer, 0, count)
                }
                parseEmbedMp4Url(html.toString())
            }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}

/**
 * Parses public YouTube channel RSS feeds (`feeds/videos.xml?channel_id=...`, zero API key)
 * and extracts recent clips / Shorts candidates.
 */
object YouTubeChannelRssParser {
    private val ENTRY_REGEX = Regex("""<entry>([\s\S]*?)</entry>""")
    private val VIDEO_ID_REGEX = Regex("""<yt:videoId>([^<]+)</yt:videoId>""")
    private val TITLE_REGEX = Regex("""<title>([^<]*)</title>""")
    private val PUBLISHED_REGEX = Regex("""<published>([^<]+)</published>""")
    private val LINK_REGEX = Regex("""<link[^>]+href="([^"]+)"""")

    fun parse(
        xml: String,
        artistName: String,
        artistId: String?,
        shortsOnly: Boolean = false,
        limit: Int = 6,
    ): List<ArtistClip> {
        val out = ArrayList<ArtistClip>()
        for (match in ENTRY_REGEX.findAll(xml)) {
            if (out.size >= limit) break
            val block = match.groupValues[1]
            val videoId = VIDEO_ID_REGEX.find(block)?.groupValues?.get(1)?.trim() ?: continue
            val title = TITLE_REGEX.find(block)?.groupValues?.get(1)
                ?.replace("&amp;", "&")
                ?.replace("&quot;", "\"")
                ?.replace("&#39;", "'")
                ?.trim()
                .orEmpty()
            val href = LINK_REGEX.find(block)?.groupValues?.get(1)?.trim()
                ?: "https://www.youtube.com/watch?v=$videoId"
            val looksLikeShort = href.contains("/shorts/", ignoreCase = true) ||
                title.contains("#short", ignoreCase = true) ||
                title.contains("clip", ignoreCase = true) ||
                title.contains("teaser", ignoreCase = true)
            if (shortsOnly && !looksLikeShort) continue
            val publishedRaw = PUBLISHED_REGEX.find(block)?.groupValues?.get(1)?.trim()
            val publishedMs = publishedRaw?.let {
                runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull()
            } ?: 0L
            out.add(
                ArtistClip(
                    id = "yt:$videoId",
                    source = ArtistClipSource.YOUTUBE_SHORT,
                    artistName = artistName,
                    artistId = artistId,
                    handle = null,
                    videoUrl = null, // resolved on demand via Tarane's Rust resolveStream
                    thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                    caption = title,
                    publishedAtMs = publishedMs,
                    externalUrl = href,
                ),
            )
        }
        return out
    }
}

/**
 * Aggregates Reels & Shorts strictly from the listener's top artists with rate-limit guardrails
 * (Semaphore(2), 45-min memory cache, 7-day watched deduplication).
 */
class ArtistReelsFeed(private val music: MusicRepository) {
    private val cache = ConcurrentHashMap<String, Pair<Long, List<ArtistClip>>>()
    private val watched = ConcurrentHashMap<String, Long>()
    private val semaphore = Semaphore(2)

    fun markWatched(clipId: String, nowMs: Long = System.currentTimeMillis()) {
        watched[clipId] = nowMs
    }

    fun isWatchedRecently(clipId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val ts = watched[clipId] ?: return false
        return (nowMs - ts) < WATCHED_TTL_MS
    }

    suspend fun load(
        artists: List<Pair<String, String?>>, // (artistName, optional UC... channelId)
        forceRefresh: Boolean = false,
    ): List<ArtistClip> = coroutineScope {
        val now = System.currentTimeMillis()
        val seeds = artists.distinctBy { it.first.lowercase() }.take(MAX_ARTISTS)
        val lists = seeds.map { (name, channelId) ->
            async(Dispatchers.IO) {
                val key = "${name.lowercase()}|${channelId.orEmpty()}"
                if (!forceRefresh) {
                    val cached = cache[key]
                    if (cached != null && now - cached.first < CACHE_TTL_MS) {
                        return@async cached.second
                    }
                }
                semaphore.withPermit {
                    val fetched = ArrayList<ArtistClip>()
                    // 1. Optional YouTube public channel RSS (zero API key, zero login)
                    if (!channelId.isNullOrBlank() && channelId.startsWith("UC")) {
                        val rss = fetchYouTubeRss(channelId)
                        if (rss != null) {
                            fetched.addAll(YouTubeChannelRssParser.parse(rss, name, channelId, shortsOnly = false, limit = 4))
                        }
                    }
                    // 2. Instagram Reels if user has signed in or configured a bridge
                    val ig = runCatching {
                        val session = music.getInstagramSession()
                        val bridgeUrl = music.settings.current.instagramBridgeUrl
                        when {
                            session != null -> music.artistInstagram.fetchDirectPosts(
                                artistName = name,
                                cookieHeader = session.first,
                                csrfToken = session.second,
                            )
                            bridgeUrl.isNotBlank() -> music.artistInstagram.fetch(
                                baseUrl = bridgeUrl,
                                artistName = name,
                                bearerToken = music.getInstagramBridgeToken(),
                            )
                            else -> null
                        }
                    }.getOrNull()
                    if (ig != null) {
                        ig.posts.filter { it.isVideo }.take(4).forEach { post ->
                            fetched.add(
                                ArtistClip(
                                    id = "ig:${post.shortcode.ifBlank { post.id }}",
                                    source = ArtistClipSource.INSTAGRAM_REEL,
                                    artistName = name,
                                    artistId = channelId,
                                    handle = ig.username,
                                    videoUrl = post.videoUrl, // direct CDN URL when present; falls back to /embed/ on play
                                    thumbnailUrl = post.thumbnailUrl,
                                    caption = post.caption,
                                    publishedAtMs = post.takenAtEpochSec * 1000L,
                                    externalUrl = post.url,
                                ),
                            )
                        }
                    }
                    cache[key] = now to fetched
                    fetched
                }
            }
        }.awaitAll()

        interleaveByArtist(lists.flatten())
            .filterNot { isWatchedRecently(it.id, now) }
    }

    private fun fetchYouTubeRss(channelId: String): String? = runCatching {
        val url = "https://www.youtube.com/feeds/videos.xml?channel_id=${URLEncoder.encode(channelId, "UTF-8")}"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 6_000
            readTimeout = 8_000
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    companion object {
        const val MAX_ARTISTS = 10
        const val CACHE_TTL_MS = 45L * 60_000L
        const val WATCHED_TTL_MS = 7L * 24L * 60L * 60_000L

        /** Interleaves clips round-robin across artists (newest first within each artist) for variety. */
        fun interleaveByArtist(clips: List<ArtistClip>): List<ArtistClip> {
            if (clips.size <= 1) return clips
            val buckets = clips
                .groupBy { it.artistName.trim().lowercase() }
                .values
                .map { group -> group.sortedByDescending { it.publishedAtMs }.toMutableList() }
                .sortedByDescending { it.firstOrNull()?.publishedAtMs ?: 0L }
            val result = ArrayList<ArtistClip>(clips.size)
            var idx = 0
            while (result.size < clips.size) {
                var added = false
                for (bucket in buckets) {
                    if (idx < bucket.size) {
                        result.add(bucket[idx])
                        added = true
                    }
                }
                if (!added) break
                idx++
            }
            return result
        }
    }
}
