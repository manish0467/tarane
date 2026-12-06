package org.ytm.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import uniffi.ytm_ffi.LyricsPart

/** A timed word of a line and where it sits in the line's text. */
internal class PlacedPart(val range: IntRange, val startMs: Long, val endMs: Long)

/**
 * Finds each part in [text], in order (a part's own spacing is trimmed); a part that isn't
 * there is left out, so a source whose words don't spell its line still fills what it can.
 */
internal fun placeParts(text: String, parts: List<LyricsPart>): List<PlacedPart> {
    var from = 0
    return parts.mapNotNull { part ->
        val word = part.text.trim()
        val at = text.indexOf(word, from)
        if (word.isEmpty() || at < 0) return@mapNotNull null
        from = at + word.length
        PlacedPart(at until from, part.startMs.toLong(), part.endMs.toLong())
    }
}

/**
 * How much of the line has been sung at [now], in characters of its text: whole for each word
 * sung, and part of the word being sung, as far into it as its time is. -1 before the first.
 */
internal fun sungChars(parts: List<PlacedPart>, now: Long): Float {
    var sung = -1f
    for (part in parts) {
        if (now < part.startMs) break
        val length = part.range.last + 1 - part.range.first
        val span = (part.endMs - part.startMs).coerceAtLeast(1)
        val fraction = ((now - part.startMs).toFloat() / span).coerceIn(0f, 1f)
        sung = part.range.first + fraction * length
    }
    return sung
}

/**
 * A line that fills in word by word as it's sung: the whole line in [dim], and over it the
 * same line in [bright], showing only as far as [sung] (read while drawing, so the fill moves
 * every frame without recomposing).
 */
@Composable
internal fun KaraokeText(
    text: String, style: TextStyle, dim: Color, bright: Color, sung: () -> Float,
    modifier: Modifier = Modifier, onLayout: (TextLayoutResult) -> Unit = {},
) {
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    Box(modifier) {
        Text(text, Modifier.fillMaxWidth(), style = style, color = dim, onTextLayout = { layout = it; onLayout(it) })
        Text(
            text,
            Modifier.fillMaxWidth().drawWithContent {
                val shown = layout ?: return@drawWithContent
                val upTo = sung()
                if (upTo <= 0f) return@drawWithContent
                val whole = upTo.toInt().coerceAtMost(text.length)
                val path = shown.getPathForRange(0, whole)
                if (whole < text.length) {
                    val box = shown.getBoundingBox(whole)
                    path.addRect(Rect(box.left, box.top, box.left + box.width * (upTo - whole), box.bottom))
                }
                clipPath(path) { this@drawWithContent.drawContent() }
            },
            style = style,
            color = bright,
        )
    }
}
