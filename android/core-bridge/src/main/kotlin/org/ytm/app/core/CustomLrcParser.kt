package org.ytm.app.core

/**
 * Pure-Kotlin `.lrc` parser supporting standard `[mm:ss.xx]` / `[mm:ss.xxx]` / `[mm:ss]`
 * timestamps and multiple timestamps per line.
 */
object CustomLrcParser {
    data class LrcLine(val timeMs: Long, val text: String)

    private val TIME_TAG = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")

    fun parse(content: String): List<LrcLine> {
        val out = ArrayList<LrcLine>()
        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val matches = TIME_TAG.findAll(line).toList()
            if (matches.isEmpty()) continue
            val text = line.replace(TIME_TAG, "").trim()
            for (match in matches) {
                val mins = match.groupValues[1].toLongOrNull() ?: continue
                val secs = match.groupValues[2].toLongOrNull() ?: continue
                val fracRaw = match.groupValues[3]
                val fracMs = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                val timeMs = mins * 60_000L + secs * 1_000L + fracMs
                out.add(LrcLine(timeMs, text))
            }
        }
        return out.sortedBy { it.timeMs }
    }

    /** Formats a list of lines back into clean LRC text for storage inside the lyrics cache. */
    fun format(lines: List<LrcLine>): String = buildString {
        for (line in lines.sortedBy { it.timeMs }) {
            val mins = line.timeMs / 60_000L
            val secs = (line.timeMs % 60_000L) / 1_000L
            val centis = (line.timeMs % 1_000L) / 10L
            append("[%02d:%02d.%02d]%s\n".format(mins, secs, centis, line.text))
        }
    }
}
