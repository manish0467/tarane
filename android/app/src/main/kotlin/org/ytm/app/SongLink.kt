package org.ytm.app

import java.net.URLDecoder
import java.text.Normalizer

/** One song another app asked for: the words to search, and its own title and artist to check the hits against. */
internal data class WantedSong(val query: String, val title: String?, val artist: String?)

/** What a `tarane://play` or `tarane://queue` link asks for: songs in order, and a name for the queue. */
internal data class SongRequest(val label: String?, val songs: List<WantedSong>)

/**
 * Links other apps open Tarane with to play songs (MovieBox's episode songs, for one):
 *
 * - `tarane://play?q=…&t=…&a=…`: one song;
 * - `tarane://queue?title=…&q=…&t=…&a=…&q=…`: several, in order, each starting with its `q`.
 *
 * `q` is what to search for; `t` and `a`, the song's own title and artist, let Tarane play that recording and skip a
 * song it cannot find instead of playing a stranger. A song with only `q` plays the first song hit.
 */
internal object SongLink {
    private const val MAX_SONGS = 50

    /** The request in [link], or null when it is not a play or queue link (or names no song). */
    fun parse(link: String): SongRequest? {
        val schemeEnd = link.indexOf("://")
        if (schemeEnd < 0 || !link.substring(0, schemeEnd).equals("tarane", ignoreCase = true)) return null
        val rest = link.substring(schemeEnd + 3)
        val host = rest.substringBefore('?').substringBefore('/').lowercase()
        if (host != "play" && host != "queue") return null
        val params = rest.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.map { pair ->
            decode(pair.substringBefore('=')) to decode(pair.substringAfter('=', ""))
        }
        var label: String? = null
        val songs = mutableListOf<WantedSong>()
        var query: String? = null
        var title: String? = null
        var artist: String? = null
        fun flush() {
            val q = query?.trim().orEmpty().ifEmpty { listOfNotNull(title, artist).joinToString(" ").trim() }
            if (q.isNotEmpty()) songs += WantedSong(q, title?.trim()?.ifEmpty { null }, artist?.trim()?.ifEmpty { null })
            query = null
            title = null
            artist = null
        }
        for ((key, value) in params) {
            when (key) {
                "title" -> label = value.trim().ifEmpty { null }
                "q" -> {
                    if (query != null || title != null) flush()
                    query = value
                }
                "t" -> {
                    if (title != null) flush()
                    title = value
                }
                "a" -> artist = value
            }
        }
        flush()
        val wanted = if (host == "play") songs.take(1) else songs.take(MAX_SONGS)
        return wanted.takeIf { it.isNotEmpty() }?.let { SongRequest(label, it) }
    }

    /**
     * The hit that is [song]: the first whose title matches its title (one contains the other, ignoring case,
     * accents, punctuation and a "(Remastered)"-style note) and, when an artist is given, that credits a matching
     * artist. Without a title, the first hit. Null when nothing matches.
     */
    fun <T> best(hits: List<T>, song: WantedSong, titleOf: (T) -> String, artistsOf: (T) -> List<String>): T? {
        val title = song.title?.let(::norm)?.takeIf { it.isNotEmpty() } ?: return hits.firstOrNull()
        val artist = song.artist?.let(::norm)?.takeIf { it.isNotEmpty() }
        return hits.firstOrNull { hit ->
            val hitTitle = norm(titleOf(hit))
            val titleOk = hitTitle.isNotEmpty() && (hitTitle == title || hitTitle.contains(title) || title.contains(hitTitle))
            titleOk && (artist == null || artistsOf(hit).map(::norm).any { it.isNotEmpty() && (artist.contains(it) || it.contains(artist)) })
        }
    }

    private val notes = Regex("""\s*[(\[][^)\]]*[)\]]""")
    private val nonWord = Regex("""[^\p{L}\p{N}]+""")
    private val marks = Regex("""\p{M}+""")

    /** Lower case, accents off, a bracketed note off, punctuation as single spaces. */
    internal fun norm(text: String): String {
        val plain = Normalizer.normalize(text.replace(notes, " "), Normalizer.Form.NFD).replace(marks, "")
        return plain.lowercase().replace(nonWord, " ").trim()
    }

    private fun decode(text: String): String = runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)
}
