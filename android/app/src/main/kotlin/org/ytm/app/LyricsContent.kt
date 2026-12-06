package org.ytm.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.sp
import org.ytm.app.core.Dimens
import org.ytm.app.core.share
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onClick
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.Motion
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.MessageRow
import uniffi.ytm_ffi.Lyrics

@Composable
internal fun LyricsContent(
    videoId: String,
    response: Pair<String, LoadState<Lyrics?>>?,
    position: Long,
    song: String = "",
    playing: Boolean = false,
    /** Plays or pauses: holding a word pauses the song while its meaning shows. */
    togglePlay: () -> Unit = {},
    seek: (Long) -> Unit,
) {
    val state = response?.takeIf { it.first == videoId }?.second ?: LoadState.Loading
    when (state) {
        LoadState.Loading -> LoadingRow()
        is LoadState.Failed -> MessageRow(state.message)
        is LoadState.Ready -> {
            val lyrics = state.value
            if (lyrics == null) MessageRow("No lyrics for this song.")
            else key(videoId) { LyricsLines(lyrics, position, song, playing, togglePlay, seek) }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun LyricsLines(lyrics: Lyrics, position: Long, song: String, playing: Boolean, togglePlay: () -> Unit, seek: (Long) -> Unit) {
    val glass = LocalGlass.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val list = rememberLazyListState()
    val lines = remember(lyrics) { lyrics.lines.sortedBy { it.startMs } }
    val placed = remember(lyrics) { lines.map { placeParts(it.text, it.parts) } }
    // Each line's laid-out text, to find the word under a finger.
    val layouts = remember(lyrics) { HashMap<Int, androidx.compose.ui.text.TextLayoutResult>() }
    // A held word's meaning box: the song pauses while it's open, and plays again when it closes.
    var held by remember(lyrics) { androidx.compose.runtime.mutableStateOf<HeldWord?>(null) }
    var resumeOnClose by remember { androidx.compose.runtime.mutableStateOf(false) }
    val nowPlaying by androidx.compose.runtime.rememberUpdatedState(playing)
    fun shareLine(text: String) = share(context, song.ifBlank { "Lyrics" }, "“$text”" + if (song.isNotBlank()) " — $song" else "")
    fun hold(word: LyricWord, line: String) {
        if (held == null) resumeOnClose = nowPlaying
        if (nowPlaying) togglePlay()
        held = HeldWord(word, line)
    }
    fun closeMeaning() {
        held = null
        if (resumeOnClose && !nowPlaying) togglePlay()
        resumeOnClose = false
    }
    held?.let { shown -> WordMeaningBox(shown, shareLine = { shareLine(shown.line) }, close = ::closeMeaning) }
    val linePad = with(androidx.compose.ui.platform.LocalDensity.current) { 12.dp.toPx() }
    // Between the player's position updates (a few a second), time runs on by the frame, so a
    // word fills smoothly; each update sets it right again.
    val clock = remember { androidx.compose.runtime.mutableLongStateOf(position) }
    LaunchedEffect(position, playing) {
        clock.longValue = position
        if (!playing) return@LaunchedEffect
        val start = androidx.compose.runtime.withFrameMillis { it }
        while (true) androidx.compose.runtime.withFrameMillis { clock.longValue = position + (it - start) }
    }
    val index = lines.indexOfLast { it.startMs.toLong() <= position }
    val active = index.takeIf {
        it >= 0 && lines[it].endMs?.let { end -> position < end.toLong() } != false
    }
    // The sung line is held a little above the middle, with what's next in view (BitChord's LyricFocus).
    LaunchedEffect(active) {
        if (active != null) {
            val above = (list.layoutInfo.viewportSize.height * 0.38f).toInt()
            // Lines come after the source label, and the plain text when there is some.
            val first = 1 + if (lyrics.plainText != null) 1 else 0
            list.animateScrollToItem(active + first, -above)
        }
    }
    val style = MaterialTheme.typography.headlineMedium.copy(fontSize = 30.sp, lineHeight = 36.sp)
    LazyColumn(state = list, modifier = Modifier.fillMaxSize(),
        // The player already pads its sides; only room at the ends here.
        contentPadding = PaddingValues(vertical = Dimens.gap)) {
        item {
            Text("Lyrics · ${lyrics.source}", style = MaterialTheme.typography.labelMedium,
                color = glass.inkDim, modifier = Modifier.padding(bottom = Dimens.gap))
        }
        lyrics.plainText?.let { words ->
            item { Text(words, style = MaterialTheme.typography.titleLarge.copy(lineHeight = 32.sp), color = glass.ink) }
        }
        itemsIndexed(lines) { i, entry ->
            val distance = if (active == null) 1 else kotlin.math.abs(i - active)
            val target = when {
                i == active -> glass.ink
                active != null && i < active -> glass.ink.copy(alpha = 0.32f)
                else -> glass.ink.copy(alpha = 0.48f)
            }
            val color by animateColorAsState(target, tween(Motion.STANDARD), label = "lyric")
            val scale by animateFloatAsState(if (i == active) 1f else 0.96f, tween(Motion.STANDARD, easing = Motion.easeOut), label = "lyricScale")
            // Lines away from the sung one go slightly soft, so the eye lands on it.
            val soft = glass.blur && glass.motion && distance > 0
            val words = placed[i]
            val lineModifier = Modifier.fillMaxWidth().semantics { selected = i == active }
                    .graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, 0.5f) }
                    .then(if (soft) Modifier.blur((distance.coerceAtMost(3) * 0.6f).dp) else Modifier)
                    // Tap to jump there; hold a word for its meaning (between words, to share the line).
                    .pointerInput(entry.text) {
                        detectTapGestures(
                            onTap = { seek(entry.startMs.toLong()) },
                            onLongPress = { at ->
                                val layout = layouts[i]
                                val word = layout?.let {
                                    val inText = androidx.compose.ui.geometry.Offset(at.x, at.y - linePad)
                                    // Only a press on the words, not in the empty space after a short line.
                                    val row = it.getLineForVerticalPosition(inText.y)
                                    if (inText.x > it.getLineRight(row) + linePad) null
                                    else lyricWordAt(entry.text, it.getOffsetForPosition(inText))
                                }
                                if (word != null) hold(word, entry.text) else shareLine(entry.text)
                            },
                        )
                    }
                    .semantics { onClick(label = "Play from this line") { seek(entry.startMs.toLong()); true } }
                    .padding(vertical = 12.dp)
            // Timed word by word: the sung line fills in as it's sung, karaoke style.
            if (i == active && words.isNotEmpty()) {
                KaraokeText(entry.text, style, dim = glass.ink.copy(alpha = 0.48f), bright = glass.ink,
                    sung = { sungChars(words, clock.longValue) }, modifier = lineModifier, onLayout = { layouts[i] = it })
            } else {
                Text(entry.text, style = style, color = color, modifier = lineModifier, onTextLayout = { layouts[i] = it })
            }
        }
        item { Spacer(Modifier.height(360.dp)) }
    }
}

/**
 * The line being sung and the one after, under the cover in Now Playing. Shows nothing
 * for songs without synced lyrics. Tapping it opens the full lyrics.
 */
@Composable
internal fun LyricPreview(
    videoId: String,
    response: Pair<String, LoadState<Lyrics?>>?,
    position: Long,
    modifier: Modifier = Modifier,
    open: () -> Unit,
) {
    val lyrics = (response?.takeIf { it.first == videoId }?.second as? LoadState.Ready)?.value ?: return
    val lines = remember(lyrics) { lyrics.lines.sortedBy { it.startMs } }
    if (lines.isEmpty()) return
    val glass = LocalGlass.current
    val index = lines.indexOfLast { it.startMs.toLong() <= position }
    val now = lines.getOrNull(index)?.text ?: "♪"
    val next = lines.getOrNull(index + 1)?.text.orEmpty()
    androidx.compose.foundation.layout.Column(
        modifier.fillMaxWidth().height(58.dp).clickable(onClick = open),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        androidx.compose.animation.AnimatedContent(now, label = "lyricLine") { line ->
            Text(line, style = MaterialTheme.typography.titleMedium, color = glass.ink, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
        Text(next, style = MaterialTheme.typography.bodyMedium, color = glass.inkDim.copy(alpha = 0.7f), maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
