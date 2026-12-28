package org.ytm.app.core

import java.util.Base64

/**
 * Compact 1-line shareable code for a 10-band equalizer curve (e.g. `TRN-EQ1:32=300,64=200,...`).
 * Pure Kotlin so it runs identically on Android and JVM unit tests.
 */
object EqShareCode {
    private const val PREFIX = "TRN-EQ1:"
    val DEFAULT_FREQUENCIES = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)

    fun encode(bandLevels: Map<Int, Int>, name: String? = null): String {
        val pairs = bandLevels.entries
            .sortedBy { it.key }
            .joinToString(",") { (hz, level) -> "$hz=${level.coerceIn(-1500, 1500)}" }
        val payload = if (name.isNullOrBlank()) pairs else "${name.trim().replace("|", "")}|$pairs"
        val encoded = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(payload.toByteArray(Charsets.UTF_8))
        return "$PREFIX$encoded"
    }

    /** Parses a share code back into `(optionalName, bandLevels)` or returns null if invalid. */
    fun decode(code: String): Pair<String?, Map<Int, Int>>? {
        val trimmed = code.trim()
        if (!trimmed.startsWith(PREFIX)) return null
        val raw = runCatching {
            String(Base64.getUrlDecoder().decode(trimmed.removePrefix(PREFIX)), Charsets.UTF_8)
        }.getOrNull() ?: return null
        val (name, pairsStr) = if ('|' in raw) {
            val parts = raw.split('|', limit = 2)
            parts[0].trim().takeIf { it.isNotEmpty() } to parts[1]
        } else {
            null to raw
        }
        if (pairsStr.isBlank()) return name to emptyMap()
        val bands = LinkedHashMap<Int, Int>()
        for (entry in pairsStr.split(',')) {
            val (hzStr, lvlStr) = entry.split('=', limit = 2).takeIf { it.size == 2 } ?: return null
            val hz = hzStr.trim().toIntOrNull()?.takeIf { it in 10..24000 } ?: return null
            val lvl = lvlStr.trim().toIntOrNull()?.coerceIn(-1500, 1500) ?: return null
            bands[hz] = lvl
        }
        return name to bands
    }
}

/**
 * Tracks songs skipped within [EARLY_SKIP_MS] seconds. After [THRESHOLD] early skips of the
 * same track, [recordSkip] returns `true` once so the UI can offer to snooze/auto-skip it.
 */
class SkipFatigueTracker(
    private val threshold: Int = THRESHOLD,
    private val earlySkipMs: Long = EARLY_SKIP_MS,
) {
    private val counts = HashMap<String, Int>()
    private val prompted = HashSet<String>()

    fun recordSkip(trackId: String, positionMs: Long, durationMs: Long): Boolean {
        if (trackId.isBlank() || positionMs < 0L || positionMs > earlySkipMs) return false
        if (durationMs in 1..earlySkipMs) return false
        val next = (counts[trackId] ?: 0) + 1
        counts[trackId] = next
        if (next >= threshold && prompted.add(trackId)) {
            return true
        }
        return false
    }

    fun reset(trackId: String) {
        counts.remove(trackId)
        prompted.remove(trackId)
    }

    fun count(trackId: String): Int = counts[trackId] ?: 0

    companion object {
        const val THRESHOLD = 3
        const val EARLY_SKIP_MS = 15_000L
    }
}
