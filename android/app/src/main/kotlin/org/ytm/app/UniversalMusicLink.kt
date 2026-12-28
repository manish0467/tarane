package org.ytm.app

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassTextField
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.TaraneSheet
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

/** Parsed destination from a shared YouTube Music, YouTube, or Spotify link. */
internal sealed interface MusicDeepLink {
    val label: String

    data class Track(val id: String, val isSpotify: Boolean) : MusicDeepLink {
        override val label: String get() = if (isSpotify) "Spotify track" else "YouTube Music track"
    }

    data class Playlist(val id: String, val isSpotify: Boolean, val rawUrl: String) : MusicDeepLink {
        override val label: String get() = if (isSpotify) "Spotify playlist" else "YouTube Music playlist"
    }

    data class Album(val id: String, val isSpotify: Boolean) : MusicDeepLink {
        override val label: String get() = if (isSpotify) "Spotify album" else "YouTube Music album"
    }

    data class Artist(val id: String, val isSpotify: Boolean) : MusicDeepLink {
        override val label: String get() = if (isSpotify) "Spotify artist" else "YouTube Music artist"
    }
}

private val URL_FINDER = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
private val SAFE_ID = Regex("""^[A-Za-z0-9_-]{6,80}$""")

/**
 * Extracts and parses a YouTube Music, YouTube, or Spotify URL (including text shared from
 * WhatsApp/Instagram containing a link). Pure JVM function.
 */
internal fun parseMusicLink(rawInput: String): MusicDeepLink? {
    val url = URL_FINDER.find(rawInput)?.value?.trimEnd('.', ',', ')', ']', '!', '?') ?: return null
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
    val segments = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
    val query = parseQueryParams(uri.rawQuery)

    return when (host) {
        "youtu.be" -> {
            val id = segments.firstOrNull()?.takeIf { SAFE_ID.matches(it) } ?: return null
            MusicDeepLink.Track(id, isSpotify = false)
        }
        "music.youtube.com", "youtube.com" -> {
            val v = query["v"]?.takeIf { SAFE_ID.matches(it) }
            val list = query["list"]?.takeIf { SAFE_ID.matches(it) }
            when {
                segments.firstOrNull() == "playlist" && list != null ->
                    MusicDeepLink.Playlist(list, isSpotify = false, rawUrl = url)
                v != null ->
                    MusicDeepLink.Track(v, isSpotify = false)
                segments.firstOrNull() == "channel" && segments.size >= 2 ->
                    segments[1].takeIf { SAFE_ID.matches(it) }?.let { MusicDeepLink.Artist(it, isSpotify = false) }
                segments.firstOrNull() == "browse" && segments.size >= 2 -> {
                    val bid = segments[1].takeIf { SAFE_ID.matches(it) } ?: return null
                    when {
                        bid.startsWith("MPRE") || bid.startsWith("OLAK") -> MusicDeepLink.Album(bid, isSpotify = false)
                        bid.startsWith("UC") -> MusicDeepLink.Artist(bid, isSpotify = false)
                        else -> MusicDeepLink.Playlist(bid.removePrefix("VL"), isSpotify = false, rawUrl = url)
                    }
                }
                list != null ->
                    MusicDeepLink.Playlist(list, isSpotify = false, rawUrl = url)
                else -> null
            }
        }
        "open.spotify.com" -> {
            // Handle optional locale segment like /intl-en/track/<id>
            val clean = if (segments.firstOrNull()?.startsWith("intl-") == true) segments.drop(1) else segments
            if (clean.size < 2) return null
            val kind = clean[0].lowercase()
            val id = clean[1].takeIf { SAFE_ID.matches(it) } ?: return null
            when (kind) {
                "track" -> MusicDeepLink.Track("sp:t:$id", isSpotify = true)
                "playlist" -> MusicDeepLink.Playlist("sp:pl:$id", isSpotify = true, rawUrl = url)
                "album" -> MusicDeepLink.Album("sp:al:$id", isSpotify = true)
                "artist" -> MusicDeepLink.Artist("sp:ar:$id", isSpotify = true)
                else -> null
            }
        }
        else -> null
    }
}

private fun parseQueryParams(rawQuery: String?): Map<String, String> {
    if (rawQuery.isNullOrBlank()) return emptyMap()
    return buildMap {
        rawQuery.split('&').forEach { pair ->
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = pair.substring(0, eq)
                val v = pair.substring(eq + 1)
                if (v.isNotBlank()) put(k, v)
            }
        }
    }
}

/** Resolved display metadata for a bare Spotify or YouTube track deep link. */
internal data class ResolvedTrackHint(
    val title: String,
    val artist: String? = null,
    val thumbnailUrl: String? = null,
)

private val JSON_STRING_ESCAPES = Regex("""\\(["\\/bfnrt]|u[0-9a-fA-F]{4})""")

private fun extractJsonStringField(json: String, field: String): String? {
    val pattern = Regex(""""${Regex.escape(field)}"\s*:\s*"((?:[^"\\]|\\.)*)"""")
    val raw = pattern.find(json)?.groupValues?.getOrNull(1) ?: return null
    val decoded = JSON_STRING_ESCAPES.replace(raw) { m ->
        val seq = m.groupValues[1]
        when {
            seq.startsWith("u") && seq.length == 5 -> seq.substring(1).toInt(16).toChar().toString()
            seq == "\"" -> "\""
            seq == "\\" -> "\\"
            seq == "/" -> "/"
            seq == "n" -> "\n"
            seq == "r" -> "\r"
            seq == "t" -> "\t"
            else -> seq
        }
    }.trim()
    return decoded.takeIf { it.isNotEmpty() }
}

private fun decodeHtmlEntities(raw: String): String = raw
    .replace("&amp;", "&")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&#x27;", "'")
    .replace("&apos;", "'")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .trim()

/** Pure JVM parser for Spotify or YouTube oEmbed JSON responses. */
internal fun parseOEmbedTrackMetadata(json: String): ResolvedTrackHint? {
    val title = extractJsonStringField(json, "title") ?: return null
    val artist = extractJsonStringField(json, "author_name")
        ?.removeSuffix(" - Topic")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    val thumb = extractJsonStringField(json, "thumbnail_url")
    return ResolvedTrackHint(title = title, artist = artist, thumbnailUrl = thumb)
}

private fun extractMetaContent(html: String, property: String): String? {
    val p1 = Regex(
        """<meta[^>]+(?:property|name)=["']${Regex.escape(property)}["'][^>]+content=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )
    val p2 = Regex(
        """<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']${Regex.escape(property)}["']""",
        RegexOption.IGNORE_CASE,
    )
    val raw = p1.find(html)?.groupValues?.getOrNull(1)
        ?: p2.find(html)?.groupValues?.getOrNull(1)
        ?: return null
    return decodeHtmlEntities(raw).takeIf { it.isNotEmpty() }
}

/** Pure JVM parser for Spotify track page `<head>` OpenGraph / `<title>` metadata. */
internal fun parseSpotifyHtmlMetadata(html: String): ResolvedTrackHint? {
    val ogTitle = extractMetaContent(html, "og:title")
    val ogDesc = extractMetaContent(html, "og:description")
    val ogImage = extractMetaContent(html, "og:image")
    val titleTag = Regex("""<title>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        .find(html)?.groupValues?.getOrNull(1)?.let(::decodeHtmlEntities)

    var title = ogTitle
    var artist: String? = null

    // e.g. "Coldplay · Parachutes · Song · 2000" or "Listen to Yellow on Spotify. Coldplay · Song · 2000."
    if (!ogDesc.isNullOrBlank()) {
        val afterPeriod = ogDesc.substringAfter("on Spotify.", ogDesc).trim()
        val firstChunk = afterPeriod.split("·", "•").firstOrNull()?.trim()
        if (!firstChunk.isNullOrBlank() && !firstChunk.equals("Song", ignoreCase = true) && !firstChunk.startsWith("Listen to ", ignoreCase = true)) {
            artist = firstChunk
        }
    }

    // e.g. "Yellow - song and lyrics by Coldplay | Spotify"
    if (!titleTag.isNullOrBlank()) {
        val cleanTag = titleTag.substringBefore(" | Spotify").trim()
        val byMatch = Regex("""^(.*?)\s*-\s*(?:song(?: and lyrics)?|single)\s+by\s+(.+)$""", RegexOption.IGNORE_CASE)
            .find(cleanTag)
        if (byMatch != null) {
            if (title.isNullOrBlank()) title = byMatch.groupValues[1].trim()
            if (artist.isNullOrBlank()) artist = byMatch.groupValues[2].trim()
        }
    }

    val resolvedTitle = title?.takeIf { it.isNotBlank() && !it.equals("Spotify", ignoreCase = true) } ?: return null
    return ResolvedTrackHint(title = resolvedTitle, artist = artist, thumbnailUrl = ogImage)
}

private fun fetchTextSnippet(url: String, maxBytes: Int = 24_576): String? = runCatching {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 3_500
        readTimeout = 3_500
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) Tarane/1.4")
        setRequestProperty("Accept-Language", "en-US,en;q=0.9")
    }
    try {
        if (conn.responseCode !in 200..299) return@runCatching null
        conn.inputStream.use { stream ->
            val buf = ByteArray(maxBytes)
            var total = 0
            while (total < maxBytes) {
                val read = stream.read(buf, total, maxBytes - total)
                if (read <= 0) break
                total += read
            }
            String(buf, 0, total, Charsets.UTF_8)
        }
    } finally {
        conn.disconnect()
    }
}.getOrNull()

/**
 * Fetches real title, artist, and cover metadata for a bare Spotify or YouTube track link on IO.
 * Returns null cleanly when offline or timed out.
 */
internal fun resolveTrackHint(link: MusicDeepLink.Track): ResolvedTrackHint? {
    return if (link.isSpotify) {
        val rawId = link.id.removePrefix("sp:t:")
        val trackUrl = "https://open.spotify.com/track/$rawId"
        val htmlHint = fetchTextSnippet(trackUrl, maxBytes = 28_672)?.let(::parseSpotifyHtmlMetadata)
        if (htmlHint != null && !htmlHint.artist.isNullOrBlank() && !htmlHint.thumbnailUrl.isNullOrBlank()) {
            return htmlHint
        }
        val encoded = URLEncoder.encode(trackUrl, "UTF-8")
        val oembedHint = fetchTextSnippet("https://open.spotify.com/oembed?url=$encoded", maxBytes = 8_192)
            ?.let(::parseOEmbedTrackMetadata)
        when {
            htmlHint != null && oembedHint != null -> ResolvedTrackHint(
                title = htmlHint.title.ifBlank { oembedHint.title },
                artist = htmlHint.artist ?: oembedHint.artist,
                thumbnailUrl = htmlHint.thumbnailUrl ?: oembedHint.thumbnailUrl,
            )
            else -> htmlHint ?: oembedHint
        }
    } else {
        val watchUrl = "https://www.youtube.com/watch?v=${link.id}"
        val encoded = URLEncoder.encode(watchUrl, "UTF-8")
        fetchTextSnippet("https://www.youtube.com/oembed?url=$encoded&format=json", maxBytes = 8_192)
            ?.let(::parseOEmbedTrackMetadata)
    }
}

/**
 * One-tap sheet to paste any YouTube Music or Spotify track, album, artist, or playlist link
 * and jump straight into playback or import without needing to sign in.
 */
@Composable
internal fun PasteMusicLinkSheet(
    onOpenLink: (MusicDeepLink) -> Unit,
    onOpenSpotifyTransfer: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val glass = LocalGlass.current
    var input by remember { mutableStateOf("") }
    val parsed = remember(input) { parseMusicLink(input) }

    TaraneSheet(
        title = "Open or import any link",
        subtitle = "Paste a Spotify or YouTube Music song, album, artist, or playlist URL",
        icon = Icons.Filled.Link,
        onDismiss = onDismiss,
    ) {
        GlassTextField(
            value = input,
            onValueChange = { input = it },
            label = "Spotify or YouTube Music URL",
            placeholder = "https://open.spotify.com/track/… or music.youtube.com/…",
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = when {
                parsed != null -> "Detected: ${parsed.label}"
                input.isBlank() -> "Tip: you can also share links from Spotify, YouTube, or WhatsApp directly to Tarane."
                else -> "Paste a valid Spotify or YouTube Music link."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (parsed != null) glass.glow else glass.inkDim,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassButton(
                text = "Paste",
                icon = Icons.Filled.ContentPaste,
                modifier = Modifier.weight(1f),
            ) {
                val cm = context.getSystemService(ClipboardManager::class.java)
                val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                if (clip.isNotBlank()) input = clip.trim()
            }
            GlowButton(
                text = if (parsed is MusicDeepLink.Track) "Play now" else "Open",
                icon = Icons.Filled.PlayArrow,
                enabled = parsed != null,
                modifier = Modifier.weight(1.3f),
            ) {
                parsed?.let {
                    onDismiss()
                    onOpenLink(it)
                }
            }
        }
        GlassButton(
            text = "Import entire Spotify library",
            icon = Icons.Filled.SwapHoriz,
            modifier = Modifier.fillMaxWidth(),
        ) {
            onDismiss()
            onOpenSpotifyTransfer()
        }
    }
}
