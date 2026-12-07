package org.ytm.app.core

import uniffi.ytm_ffi.Track

/**
 * A song or an artist taken out of rotation for a while: radio, autoplay and the rest of a
 * playlist or album leave it out until [until] (epoch ms). Picking it yourself still plays it.
 * An artist is known by their page's id, or by name ([nameKey]) when credited without one.
 */
data class Snooze(val kind: Kind, val id: String, val label: String, val until: Long) {
    enum class Kind { SONG, ARTIST }

    internal fun encode() = listOf(kind.name, id, until.toString(), label).joinToString("\t") { it.replace('\t', ' ') }

    companion object {
        /** How long a snooze lasts, as offered. */
        val CHOICES = listOf("1 day" to 1, "1 week" to 7, "1 month" to 30, "3 months" to 90)

        internal fun decode(entry: String): Snooze? {
            val parts = entry.split('\t', limit = 4)
            if (parts.size < 4) return null
            val kind = Kind.entries.firstOrNull { it.name == parts[0] } ?: return null
            return Snooze(kind, parts[1], parts[3], parts[2].toLongOrNull() ?: return null)
        }

        /** An artist credited without a page, by their name. */
        fun nameKey(name: String) = "name:" + name.trim().lowercase()

        /** How an artist of a song is snoozed: by id, else by name. */
        fun artistKey(id: String?, name: String) = id?.takeIf { it.isNotBlank() } ?: nameKey(name)
    }
}

/** The snoozes still running at [now]. */
fun List<Snooze>.active(now: Long = System.currentTimeMillis()) = filter { it.until > now }

/**
 * Whether a song (its video id, and its artists' ids and names, index-aligned) is snoozed at
 * [now], itself or through any of its artists.
 */
fun List<Snooze>.covers(videoId: String, artistIds: List<String?>, artistNames: List<String>, now: Long = System.currentTimeMillis()): Boolean {
    if (isEmpty()) return false
    val keys = artistNames.mapIndexed { i, name -> Snooze.artistKey(artistIds.getOrNull(i), name) }.toSet() +
        artistIds.filterNotNull() + artistNames.map(Snooze::nameKey)
    return any { it.until > now && if (it.kind == Snooze.Kind.SONG) it.id == videoId else it.id in keys }
}

fun List<Snooze>.covers(track: Track, now: Long = System.currentTimeMillis()) =
    covers(track.id, track.artists.map { it.id }, track.artists.map { it.name }, now)
