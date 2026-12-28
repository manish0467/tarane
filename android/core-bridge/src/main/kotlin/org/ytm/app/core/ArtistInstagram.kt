package org.ytm.app.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** Official artist social links resolved anonymously from public Wikidata (zero login required). */
data class ArtistSocials(
    val instagramHandle: String? = null,
    val twitterHandle: String? = null,
    val websiteUrl: String? = null,
) {
    val isEmpty: Boolean get() = instagramHandle.isNullOrBlank() && twitterHandle.isNullOrBlank() && websiteUrl.isNullOrBlank()
    val instagramUrl: String? get() = instagramHandle?.takeIf { it.isNotBlank() }?.let { "https://www.instagram.com/$it/" }
    val twitterUrl: String? get() = twitterHandle?.takeIf { it.isNotBlank() }?.let { "https://x.com/$it" }
}

data class ArtistInstagramPost(
    val id: String,
    val shortcode: String,
    val url: String,
    val thumbnailUrl: String,
    val caption: String,
    val likeCount: Int,
    val takenAtEpochSec: Long,
    val isVideo: Boolean,
    val videoUrl: String? = null,
)

data class ArtistInstagramFeed(
    val username: String,
    val fullName: String,
    val profilePicUrl: String?,
    val isVerified: Boolean,
    val profileUrl: String,
    val posts: List<ArtistInstagramPost>,
)

private val MUSIC_DESC_HINTS = listOf(
    "band", "singer", "musician", "rapper", "songwriter", "composer", "dj",
    "duo", "group", "artist", "producer", "record", "vocalist", "music", "pop", "rock", "hip hop",
)

private val SAFE_HANDLE = Regex("""^[A-Za-z0-9._]{1,40}$""")

/** Parses Wikidata `wbsearchentities` JSON and selects the best music-artist entity ID (e.g. `Q45188`). */
fun parseWikidataSearchEntityId(raw: String, artistName: String): String? = runCatching {
    val arr = JSONObject(raw).optJSONArray("search") ?: return@runCatching null
    val normArtist = artistName.trim().lowercase()
    var bestId: String? = null
    var bestScore = Int.MIN_VALUE
    for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        val id = item.optString("id").trim()
        if (!id.startsWith("Q")) continue
        val label = item.optString("label").trim().lowercase()
        val desc = item.optString("description").trim().lowercase()
        var score = 0
        if (label == normArtist) score += 30
        else if (label.contains(normArtist) || normArtist.contains(label)) score += 12
        if (MUSIC_DESC_HINTS.any { it in desc }) score += 25
        // Prefer earlier Wikidata rank slightly when tied
        score -= i
        if (score > bestScore) {
            bestScore = score
            bestId = id
        }
    }
    bestId
}.getOrNull()

/** Extracts official Instagram (`P2003`), X/Twitter (`P2002`), and website (`P856`) from Wikidata `wbgetentities` JSON. */
fun parseWikidataSocialsJson(raw: String, entityId: String): ArtistSocials? = runCatching {
    val entity = JSONObject(raw).optJSONObject("entities")?.optJSONObject(entityId) ?: return@runCatching null
    val claims = entity.optJSONObject("claims") ?: return@runCatching null

    fun firstStringClaim(prop: String): String? {
        val list = claims.optJSONArray(prop) ?: return null
        for (i in 0 until list.length()) {
            val v = list.optJSONObject(i)
                ?.optJSONObject("mainsnak")
                ?.optJSONObject("datavalue")
                ?.optString("value")
                ?.trim()
            if (!v.isNullOrBlank()) return v
        }
        return null
    }

    val ig = firstStringClaim("P2003")?.removePrefix("@")?.trim()?.takeIf { SAFE_HANDLE.matches(it) }
    val tw = firstStringClaim("P2002")?.removePrefix("@")?.trim()?.takeIf { SAFE_HANDLE.matches(it) }
    val web = firstStringClaim("P856")?.takeIf {
        it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
    }
    ArtistSocials(instagramHandle = ig, twitterHandle = tw, websiteUrl = web).takeUnless { it.isEmpty }
}.getOrNull()

/** Parses Instagram's `web/search/topsearch` JSON and returns the best matching username (preferring verified). */
fun parseInstagramTopSearchHandle(raw: String, artistName: String): String? = runCatching {
    val users = JSONObject(raw).optJSONArray("users") ?: return@runCatching null
    val norm = artistName.trim().lowercase().replace(Regex("[^a-z0-9]"), "")
    var bestHandle: String? = null
    var bestScore = Int.MIN_VALUE
    for (i in 0 until users.length()) {
        val row = users.optJSONObject(i) ?: continue
        val u = row.optJSONObject("user") ?: row
        val username = u.optString("username").trim()
        if (!SAFE_HANDLE.matches(username)) continue
        val fullName = u.optString("full_name").trim().lowercase().replace(Regex("[^a-z0-9]"), "")
        val userNorm = username.lowercase().replace(Regex("[^a-z0-9]"), "")
        val verified = u.optBoolean("is_verified", false)
        var score = if (verified) 40 else 0
        if (userNorm == norm || fullName == norm) score += 30
        else if (userNorm.contains(norm) || fullName.contains(norm)) score += 12
        score -= i
        if (score > bestScore) {
            bestScore = score
            bestHandle = username
        }
    }
    bestHandle
}.getOrNull()

/** Parses Instagram's native `api/v1/users/web_profile_info` JSON into [ArtistInstagramFeed]. */
fun parseInstagramWebProfileJson(raw: String, fallbackUsername: String, limit: Int = 6): ArtistInstagramFeed? = runCatching {
    val user = JSONObject(raw).optJSONObject("data")?.optJSONObject("user") ?: return@runCatching null
    val username = user.optString("username").trim().ifBlank { fallbackUsername }
    if (username.isBlank()) return@runCatching null
    val fullName = user.optString("full_name").trim().ifBlank { username }
    val profilePic = user.optString("profile_pic_url_hd").trim().ifBlank { user.optString("profile_pic_url").trim() }
        .takeIf { it.isNotBlank() && it != "null" }
    val verified = user.optBoolean("is_verified", false)
    val profileUrl = "https://www.instagram.com/$username/"
    val edges = user.optJSONObject("edge_owner_to_timeline_media")?.optJSONArray("edges")
    val maxPosts = limit.coerceIn(1, 12)
    val posts = buildList {
        if (edges != null) {
            for (i in 0 until edges.length()) {
                if (size >= maxPosts) break
                val node = edges.optJSONObject(i)?.optJSONObject("node") ?: continue
                val thumb = node.optString("thumbnail_src").trim().ifBlank { node.optString("display_url").trim() }
                if (thumb.isBlank()) continue
                val code = node.optString("shortcode").trim()
                val isVideo = node.optBoolean("is_video", false)
                val postUrl = when {
                    code.isNotBlank() && isVideo -> "https://www.instagram.com/reel/$code/"
                    code.isNotBlank() -> "https://www.instagram.com/p/$code/"
                    else -> profileUrl
                }
                val caption = node.optJSONObject("edge_media_to_caption")
                    ?.optJSONArray("edges")
                    ?.optJSONObject(0)
                    ?.optJSONObject("node")
                    ?.optString("text")
                    ?.trim()
                    .orEmpty()
                val likes = node.optJSONObject("edge_liked_by")?.optInt("count", -1)
                    ?.takeIf { it >= 0 }
                    ?: node.optJSONObject("edge_media_preview_like")?.optInt("count", 0)
                    ?: 0
                val directVideo = node.optString("video_url").trim()
                    .takeIf { it.isNotBlank() && InstagramReelResolver.isAllowedCdnUrl(it) }
                add(
                    ArtistInstagramPost(
                        id = node.optString("id").ifBlank { code.ifBlank { "$i" } },
                        shortcode = code,
                        url = postUrl,
                        thumbnailUrl = thumb,
                        caption = caption,
                        likeCount = likes.coerceAtLeast(0),
                        takenAtEpochSec = node.optLong("taken_at_timestamp", 0L).coerceAtLeast(0L),
                        isVideo = isVideo,
                        videoUrl = directVideo,
                    ),
                )
            }
        }
    }
    ArtistInstagramFeed(
        username = username,
        fullName = fullName,
        profilePicUrl = profilePic,
        isVerified = verified,
        profileUrl = profileUrl,
        posts = posts,
    )
}.getOrNull()

/** Parses Instagram's `api/v1/feed/user/{username}/username/` JSON into a list of [ArtistInstagramPost]. */
fun parseInstagramUserFeedItems(raw: String, username: String, limit: Int = 6): List<ArtistInstagramPost> = runCatching {
    val items = JSONObject(raw).optJSONArray("items") ?: return@runCatching emptyList()
    val maxPosts = limit.coerceIn(1, 12)
    val profileUrl = "https://www.instagram.com/$username/"
    buildList {
        for (i in 0 until items.length()) {
            if (size >= maxPosts) break
            val item = items.optJSONObject(i) ?: continue
            val candidates = item.optJSONObject("image_versions2")?.optJSONArray("candidates")
                ?: item.optJSONArray("carousel_media")?.optJSONObject(0)?.optJSONObject("image_versions2")?.optJSONArray("candidates")
            val thumb = candidates?.optJSONObject(0)?.optString("url")?.trim().orEmpty()
            if (thumb.isBlank()) continue
            val code = item.optString("code").trim()
            val mediaType = item.optInt("media_type", 1)
            val isVideo = mediaType == 2
            val postUrl = when {
                code.isNotBlank() && isVideo -> "https://www.instagram.com/reel/$code/"
                code.isNotBlank() -> "https://www.instagram.com/p/$code/"
                else -> profileUrl
            }
            val caption = item.optJSONObject("caption")?.optString("text")?.trim().orEmpty()
            val directVideo = item.optJSONArray("video_versions")
                ?.optJSONObject(0)
                ?.optString("url")
                ?.trim()
                ?.takeIf { it.isNotBlank() && InstagramReelResolver.isAllowedCdnUrl(it) }
            add(
                ArtistInstagramPost(
                    id = item.optString("pk").ifBlank { code.ifBlank { "$i" } },
                    shortcode = code,
                    url = postUrl,
                    thumbnailUrl = thumb,
                    caption = caption,
                    likeCount = item.optInt("like_count", 0).coerceAtLeast(0),
                    takenAtEpochSec = item.optLong("taken_at", 0L).coerceAtLeast(0L),
                    isVideo = isVideo,
                    videoUrl = directVideo,
                ),
            )
        }
    }
}.getOrDefault(emptyList())

/**
 * Validates [baseUrl] and builds the `instagrapi` bridge endpoint URL for [artistName].
 * Returns null if [baseUrl] is blank or not an http(s) URL.
 */
fun buildArtistInstagramUrl(baseUrl: String, artistName: String, limit: Int = 6): String? {
    val cleanBase = baseUrl.trim().trimEnd('/')
    if (cleanBase.isBlank()) return null
    if (!cleanBase.startsWith("http://", ignoreCase = true) && !cleanBase.startsWith("https://", ignoreCase = true)) {
        return null
    }
    val cleanArtist = artistName.trim()
    if (cleanArtist.isBlank()) return null
    val encoded = URLEncoder.encode(cleanArtist, Charsets.UTF_8.name()).replace("+", "%20")
    val safeLimit = limit.coerceIn(1, 12)
    return "$cleanBase/artist/$encoded?limit=$safeLimit"
}

/** Validates [baseUrl] and builds the `/health` check URL for the `instagrapi` bridge. */
fun buildInstagramBridgeHealthUrl(baseUrl: String): String? {
    val cleanBase = baseUrl.trim().trimEnd('/')
    if (cleanBase.isBlank()) return null
    if (!cleanBase.startsWith("http://", ignoreCase = true) && !cleanBase.startsWith("https://", ignoreCase = true)) {
        return null
    }
    return "$cleanBase/health"
}

/** Parses JSON returned by `tools/insta-artist-bridge` (`GET /artist/{name}`). */
fun parseArtistInstagramJson(raw: String): ArtistInstagramFeed? = runCatching {
    val root = JSONObject(raw)
    val username = root.optString("username").trim()
    if (username.isBlank()) return null
    val fullName = root.optString("full_name").trim().ifBlank { username }
    val profilePic = root.optString("profile_pic_url").trim().takeIf { it.isNotBlank() && it != "null" }
    val verified = root.optBoolean("is_verified", false)
    val profileUrl = root.optString("profile_url").trim().ifBlank { "https://www.instagram.com/$username/" }
    val postsArr = root.optJSONArray("posts")
    val posts = buildList {
        if (postsArr != null) {
            for (i in 0 until postsArr.length()) {
                val o = postsArr.optJSONObject(i) ?: continue
                val thumb = o.optString("thumbnail_url").trim()
                if (thumb.isBlank()) continue
                val code = o.optString("shortcode").trim()
                val postUrl = o.optString("url").trim().ifBlank {
                    if (code.isNotBlank()) "https://www.instagram.com/p/$code/" else profileUrl
                }
                add(
                    ArtistInstagramPost(
                        id = o.optString("id").ifBlank { code.ifBlank { "$i" } },
                        shortcode = code,
                        url = postUrl,
                        thumbnailUrl = thumb,
                        caption = o.optString("caption").trim(),
                        likeCount = o.optInt("like_count", 0).coerceAtLeast(0),
                        takenAtEpochSec = o.optLong("taken_at", 0L).coerceAtLeast(0L),
                        isVideo = o.optBoolean("is_video", false),
                    ),
                )
            }
        }
    }
    ArtistInstagramFeed(
        username = username,
        fullName = fullName,
        profilePicUrl = profilePic,
        isVerified = verified,
        profileUrl = profileUrl,
        posts = posts,
    )
}.getOrNull()

/**
 * Resolves official artist social links via public Wikidata (no login needed) and fetches live
 * Instagram posts either directly on-device via the user's encrypted Instagram session cookies
 * or via an optional self-hosted `instagrapi` bridge.
 */
class ArtistInstagramClient {
    private data class CachedFeed(val expiresAtMs: Long, val feed: ArtistInstagramFeed?)
    private data class CachedSocials(val expiresAtMs: Long, val socials: ArtistSocials?)

    private val feedCache = ConcurrentHashMap<String, CachedFeed>()
    private val socialsCache = ConcurrentHashMap<String, CachedSocials>()

    fun clearCache() {
        feedCache.clear()
        socialsCache.clear()
    }

    /** Zero-login lookup of official Instagram, X, and website links for [artistName] via Wikidata. */
    suspend fun fetchSocials(artistName: String): ArtistSocials? {
        val clean = artistName.trim()
        if (clean.isBlank()) return null
        val key = clean.lowercase()
        val now = System.currentTimeMillis()
        socialsCache[key]?.takeIf { it.expiresAtMs > now }?.let { return it.socials }

        val socials = withContext(Dispatchers.IO) {
            runCatching {
                val encoded = URLEncoder.encode(clean, Charsets.UTF_8.name())
                val searchUrl = "https://www.wikidata.org/w/api.php?action=wbsearchentities&search=$encoded&language=en&format=json&limit=5"
                val searchJson = httpGet(searchUrl) ?: return@runCatching null
                val entityId = parseWikidataSearchEntityId(searchJson, clean) ?: return@runCatching null
                val entityUrl = "https://www.wikidata.org/w/api.php?action=wbgetentities&ids=$entityId&props=claims&format=json"
                val entityJson = httpGet(entityUrl) ?: return@runCatching null
                parseWikidataSocialsJson(entityJson, entityId)
            }.getOrNull()
        }
        val ttl = if (socials != null) SOCIALS_TTL_MS else NEGATIVE_TTL_MS
        socialsCache[key] = CachedSocials(now + ttl, socials)
        return socials
    }

    /**
     * Fetches live artist posts directly from Instagram's web profile API using the user's
     * on-device encrypted session cookies (no external server required).
     */
    suspend fun fetchDirectPosts(
        artistName: String,
        cookieHeader: String,
        csrfToken: String,
        knownHandle: String? = null,
        limit: Int = 6,
    ): ArtistInstagramFeed? {
        val cleanArtist = artistName.trim()
        if (cleanArtist.isBlank() || cookieHeader.isBlank()) return null
        val key = "direct|${cleanArtist.lowercase()}|${knownHandle.orEmpty().lowercase()}|$limit"
        val now = System.currentTimeMillis()
        feedCache[key]?.takeIf { it.expiresAtMs > now }?.let { return it.feed }

        val feed = withContext(Dispatchers.IO) {
            runCatching {
                val igHeaders = mapOf(
                    "Cookie" to cookieHeader,
                    "X-IG-App-ID" to IG_WEB_APP_ID,
                    "X-CSRFToken" to csrfToken,
                    "X-Requested-With" to "XMLHttpRequest",
                    "Referer" to "https://www.instagram.com/",
                    "User-Agent" to MOBILE_BROWSER_UA,
                )
                val handle = knownHandle?.takeIf { SAFE_HANDLE.matches(it) } ?: run {
                    val encoded = URLEncoder.encode(cleanArtist, Charsets.UTF_8.name())
                    val searchJson = httpGet(
                        "https://www.instagram.com/web/search/topsearch/?context=blended&query=$encoded",
                        extraHeaders = igHeaders,
                    ) ?: httpGet(
                        "https://www.instagram.com/api/v1/web/search/topsearch/?context=blended&query=$encoded",
                        extraHeaders = igHeaders,
                    ) ?: httpGet(
                        "https://www.instagram.com/api/v1/users/search/?q=$encoded&count=5",
                        extraHeaders = igHeaders,
                    ) ?: return@runCatching null
                    parseInstagramTopSearchHandle(searchJson, cleanArtist)
                } ?: return@runCatching null

                val encodedHandle = URLEncoder.encode(handle, Charsets.UTF_8.name())
                val profileJson = httpGet(
                    "https://www.instagram.com/api/v1/users/web_profile_info/?username=$encodedHandle",
                    extraHeaders = igHeaders + ("Referer" to "https://www.instagram.com/$handle/"),
                ) ?: return@runCatching null
                val parsed = parseInstagramWebProfileJson(profileJson, handle, limit)
                if (parsed != null && parsed.posts.isNotEmpty()) return@runCatching parsed
                // Some accounts/sessions return empty timeline edges on web_profile_info; try the user feed endpoint.
                val feedJson = httpGet(
                    "https://www.instagram.com/api/v1/feed/user/$encodedHandle/username/?count=${limit.coerceIn(1, 12)}",
                    extraHeaders = igHeaders + ("Referer" to "https://www.instagram.com/$handle/"),
                )
                val fallbackPosts = feedJson?.let { parseInstagramUserFeedItems(it, handle, limit) }.orEmpty()
                if (parsed != null) {
                    if (fallbackPosts.isNotEmpty()) parsed.copy(posts = fallbackPosts) else parsed
                } else if (fallbackPosts.isNotEmpty()) {
                    ArtistInstagramFeed(
                        username = handle,
                        fullName = cleanArtist,
                        profilePicUrl = null,
                        isVerified = false,
                        profileUrl = "https://www.instagram.com/$handle/",
                        posts = fallbackPosts,
                    )
                } else null
            }.getOrNull()
        }
        val ttl = if (feed != null && feed.posts.isNotEmpty()) POSITIVE_TTL_MS else NEGATIVE_TTL_MS
        feedCache[key] = CachedFeed(now + ttl, feed)
        return feed
    }

    /** Optional self-hosted `instagrapi` bridge fetch (`tools/insta-artist-bridge/`). */
    suspend fun fetch(
        baseUrl: String,
        artistName: String,
        bearerToken: String? = null,
        limit: Int = 6,
    ): ArtistInstagramFeed? {
        val url = buildArtistInstagramUrl(baseUrl, artistName, limit) ?: return null
        val key = "bridge|${baseUrl.trim().lowercase()}|${artistName.trim().lowercase()}|$limit"
        val now = System.currentTimeMillis()
        feedCache[key]?.takeIf { it.expiresAtMs > now }?.let { return it.feed }

        val feed = withContext(Dispatchers.IO) {
            runCatching {
                val headers = buildMap {
                    put("User-Agent", "Tarane/Android")
                    if (!bearerToken.isNullOrBlank()) put("Authorization", "Bearer ${bearerToken.trim()}")
                }
                val body = httpGet(url, extraHeaders = headers, readTimeoutMs = 8_000) ?: return@runCatching null
                parseArtistInstagramJson(body)
            }.getOrNull()
        }
        val ttl = if (feed != null) POSITIVE_TTL_MS else NEGATIVE_TTL_MS
        feedCache[key] = CachedFeed(now + ttl, feed)
        return feed
    }

    suspend fun checkHealth(baseUrl: String, bearerToken: String? = null): Boolean {
        val url = buildInstagramBridgeHealthUrl(baseUrl) ?: return false
        return withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4_000
                    readTimeout = 4_000
                    setRequestProperty("Accept", "application/json")
                    if (!bearerToken.isNullOrBlank()) {
                        setRequestProperty("Authorization", "Bearer ${bearerToken.trim()}")
                    }
                }
                try {
                    conn.responseCode in 200..299
                } finally {
                    conn.disconnect()
                }
            }.getOrDefault(false)
        }
    }

    private fun httpGet(
        url: String,
        extraHeaders: Map<String, String> = emptyMap(),
        readTimeoutMs: Int = 6_000,
    ): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5_000
            readTimeout = readTimeoutMs
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Tarane/1.4 (Android Music Player)")
            extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private companion object {
        const val POSITIVE_TTL_MS = 30L * 60L * 1000L
        const val SOCIALS_TTL_MS = 60L * 60L * 1000L
        const val NEGATIVE_TTL_MS = 5L * 60L * 1000L
        const val IG_WEB_APP_ID = "936619743392459"
        const val MOBILE_BROWSER_UA =
            "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
