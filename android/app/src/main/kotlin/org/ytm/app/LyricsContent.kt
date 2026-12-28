package org.ytm.app

import androidx.compose.foundation.basicMarquee

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LongState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.sp
import org.ytm.app.core.Dimens
import org.ytm.app.core.fadeEdges
import org.ytm.app.core.share
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.Motion
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.MessageRow
import uniffi.ytm_ffi.Lyrics
import uniffi.ytm_ffi.LyricsExtras
import uniffi.ytm_ffi.AiExplanation
import uniffi.ytm_ffi.aiLyricsText
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontStyle
import kotlinx.coroutines.flow.first

/**
 * Translation and romanization under each lyric line: the two switches, and what was
 * fetched for the playing song while either is on ([PlayerModel.lyricsExtras]).
 */
internal class LyricsAddOns(
    val translate: Boolean,
    val romanize: Boolean,
    val extras: Pair<String, LoadState<LyricsExtras?>>?,
    val setTranslate: (Boolean) -> Unit,
    val setRomanize: (Boolean) -> Unit,
    val explain: (suspend (String, String, List<String>, Int?) -> AiExplanation)?,
    val offsetMs: Long = 0L,
    val nudgeOffset: (Long) -> Unit = {},
    val resetOffset: () -> Unit = {},
)

@Composable
internal fun rememberLyricsAddOns(model: PlayerModel, videoId: String = ""): LyricsAddOns {
    val preferences by model.settings.values.collectAsStateWithLifecycle()
    val extras by model.lyricsExtras.collectAsStateWithLifecycle()
    val offsets by model.trackExtras.lyricsOffsets.collectAsStateWithLifecycle()
    val currentOffset = offsets[videoId] ?: 0L
    return LyricsAddOns(
        preferences?.lyricsTranslate == true,
        preferences?.lyricsRomanize == true,
        extras,
        { model.lyricsTranslate(it) },
        { model.lyricsRomanize(it) },
        (model::explainLyrics).takeIf { preferences?.aiLyrics == true },
        offsetMs = currentOffset,
        nudgeOffset = { delta -> if (videoId.isNotBlank()) model.trackExtras.nudgeLyricsOffset(videoId, delta) },
        resetOffset = { if (videoId.isNotBlank()) model.trackExtras.setLyricsOffsetMs(videoId, 0L) },
    )
}

/** The lines the lyrics show, one string each and in order: the timed lines, else the plain text's. */
internal fun Lyrics.textLines(): List<String> =
    if (lines.isNotEmpty()) lines.sortedBy { it.startMs }.map { it.text } else plainText.orEmpty().lines()

/** The language lyrics are translated into: the phone's, named as the translators name it. */
internal fun translationLanguage(): String {
    val locale = java.util.Locale.getDefault()
    val language = locale.toLanguageTag().substringBefore('-').lowercase()
    if (language != "zh") return language
    return if (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) "zh-TW" else "zh-CN"
}

private fun sameLanguage(a: String?, b: String?) =
    a != null && b != null && a.substringBefore('-').substringBefore('_').equals(b.substringBefore('-').substringBefore('_'), ignoreCase = true)

private val latinScripts = setOf(Character.UnicodeScript.LATIN, Character.UnicodeScript.COMMON, Character.UnicodeScript.INHERITED)

/** Whether [text] has letters outside the Latin alphabet (Devanagari, Gurmukhi, Hangul, kana…). */
internal fun nonLatin(text: String): Boolean = text.any { it.isLetter() && Character.UnicodeScript.of(it.code) !in latinScripts }

/** What shows under each line: its romanization and translation, either null. */
private class LineExtras(val romanized: String?, val translated: String?)

private fun lineExtras(lyrics: Lyrics, texts: List<String>, addOns: LyricsAddOns?, videoId: String): List<LineExtras>? {
    if (addOns == null || (!addOns.translate && !addOns.romanize)) return null
    val fetched = (addOns.extras?.takeIf { it.first == videoId }?.second as? LoadState.Ready)?.value
    val target = translationLanguage()
    val timed = lyrics.lines.sortedBy { it.startMs }
    return texts.mapIndexed { i, text ->
        val shipped = timed.getOrNull(i)?.takeIf { lyrics.lines.isNotEmpty() }
        val romanized = if (addOns.romanize && nonLatin(text)) shipped?.romanized ?: fetched?.romanized?.getOrNull(i) else null
        val translated = if (addOns.translate) {
            shipped?.translations?.firstOrNull { sameLanguage(it.language, target) }?.text ?: fetched?.translated?.getOrNull(i)
        } else null
        LineExtras(romanized?.takeIf { it.isNotBlank() && it != text }, translated?.takeIf { it.isNotBlank() && !it.equals(text, ignoreCase = true) })
    }
}

@Composable
private fun LyricsActions(lyrics: Lyrics, texts: List<String>, addOns: LyricsAddOns, videoId: String,
    extras: List<LineExtras>?, meaning: (() -> Unit)?) {
    val glass = LocalGlass.current
    val canRomanize = remember(texts) { texts.any(::nonLatin) }
    val canTranslate = !sameLanguage(lyrics.language, translationLanguage()) || canRomanize
    val timed = lyrics.lines.isNotEmpty()
    if (!canTranslate && !canRomanize && meaning == null && !timed) return
    FlowRow(Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (canTranslate) LyricAction("Translate", Icons.Filled.Translate, addOns.translate, addOns.setTranslate)
        if (canRomanize) LyricAction("Romanize", Icons.Filled.TextFields, addOns.romanize, addOns.setRomanize)
        if (meaning != null) LyricAction("Song meaning", Icons.Filled.AutoAwesome, onClick = meaning)
        if (timed) {
            LyricsTimingNudge(
                offsetMs = addOns.offsetMs,
                onEarlier = { addOns.nudgeOffset(-100L) },
                onLater = { addOns.nudgeOffset(100L) },
                onReset = addOns.resetOffset,
            )
        }
    }
    val translating = canTranslate && addOns.translate
    val romanizing = canRomanize && addOns.romanize
    if (translating || romanizing) {
        val status = when (addOns.extras?.takeIf { it.first == videoId }?.second) {
            null, LoadState.Loading -> if (translating) "Translating lyrics…" else "Romanizing lyrics…"
            is LoadState.Failed -> if (translating) "Couldn't translate lyrics" else "Couldn't romanize lyrics"
            is LoadState.Ready -> when {
                translating && extras.orEmpty().none { it.translated != null } ->
                    "No translation available in your language"
                romanizing && extras.orEmpty().none { it.romanized != null } -> "No romanization available"
                else -> null
            }
        }
        status?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = glass.inkDim,
            modifier = Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }) }
    }
}

@Composable
private fun LyricAction(label: String, icon: ImageVector, checked: Boolean? = null,
    onToggle: (Boolean) -> Unit = {}, onClick: () -> Unit = {}) {
    val glass = LocalGlass.current
    val enabled = checked == true
    val ink = if (enabled) glass.page else glass.ink
    val action = if (checked == null) Modifier.clickable(role = Role.Button, onClick = onClick)
        else Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onToggle)
    Row(
        Modifier.heightIn(min = 48.dp).clip(CircleShape).then(action).padding(vertical = 4.dp)
            .clip(CircleShape).background(if (enabled) glass.ink else glass.fillStrong)
            .border(1.dp, if (enabled) Color.Transparent else glass.hairlineStrong, CircleShape)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(if (enabled) Icons.Filled.Check else icon, null, Modifier.size(18.dp), tint = ink)
        Text(label, style = MaterialTheme.typography.labelLarge, color = ink)
    }
}

@Composable
private fun LyricsTimingNudge(
    offsetMs: Long,
    onEarlier: () -> Unit,
    onLater: () -> Unit,
    onReset: () -> Unit,
) {
    val glass = LocalGlass.current
    val label = if (offsetMs == 0L) "Sync" else String.format(java.util.Locale.US, "%+.1fs", offsetMs / 1000f)
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp)
            .clip(CircleShape)
            .background(if (offsetMs != 0L) glass.glow.copy(alpha = 0.22f) else glass.fillStrong)
            .border(1.dp, if (offsetMs != 0L) glass.glow.copy(alpha = 0.6f) else glass.hairlineStrong, CircleShape)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            "−0.1s",
            style = MaterialTheme.typography.labelMedium,
            color = glass.ink,
            modifier = Modifier
                .clip(CircleShape)
                .clickable(onClick = onEarlier)
                .padding(horizontal = 8.dp, vertical = 8.dp),
        )
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = if (offsetMs != 0L) glass.glow else glass.inkDim,
            modifier = Modifier
                .clip(CircleShape)
                .clickable(enabled = offsetMs != 0L, onClick = onReset)
                .padding(horizontal = 6.dp, vertical = 8.dp),
        )
        Text(
            "+0.1s",
            style = MaterialTheme.typography.labelMedium,
            color = glass.ink,
            modifier = Modifier
                .clip(CircleShape)
                .clickable(onClick = onLater)
                .padding(horizontal = 8.dp, vertical = 8.dp),
        )
    }
}

/** A line's romanization and translation, under it. */
@Composable
private fun ExtraLines(extras: LineExtras?, alpha: Float) {
    if (extras == null) return
    val glass = LocalGlass.current
    extras.romanized?.let {
        Text(it, style = MaterialTheme.typography.titleLarge.copy(lineHeight = 28.sp), color = glass.ink.copy(alpha = 0.78f * alpha),
            modifier = Modifier.padding(top = 4.dp))
    }
    extras.translated?.let {
        Text(it, style = MaterialTheme.typography.titleMedium.copy(fontStyle = FontStyle.Italic), color = glass.inkDim.copy(alpha = alpha),
            modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
internal fun LyricsContent(
    videoId: String,
    response: Pair<String, LoadState<Lyrics?>>?,
    position: LongState,
    song: String = "",
    playing: Boolean = false,
    /** Plays or pauses: holding a word pauses the song while its meaning shows. */
    togglePlay: () -> Unit = {},
    /** Translation and romanization under the lines; null leaves them out. */
    addOns: LyricsAddOns? = null,
    /** Makes a story card from a line (its index in [storyLines]); null shares the line's words instead. */
    card: ((Int) -> Unit)? = null,
    seek: (Long) -> Unit,
) {
    val state = response?.takeIf { it.first == videoId }?.second ?: LoadState.Loading
    when (state) {
        LoadState.Loading -> LoadingRow()
        is LoadState.Failed -> MessageRow(state.message)
        is LoadState.Ready -> {
            val lyrics = state.value
            if (lyrics == null) MessageRow("No lyrics for this song.")
            else key(videoId) { LyricsLines(videoId, lyrics, position, song, playing, togglePlay, addOns, card, seek) }
        }
    }
}

@Composable
private fun LyricsLines(videoId: String, lyrics: Lyrics, position: LongState, song: String, playing: Boolean, togglePlay: () -> Unit,
    addOns: LyricsAddOns?, card: ((Int) -> Unit)?, seek: (Long) -> Unit) {
    val glass = LocalGlass.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val list = rememberLazyListState()
    val lines = remember(lyrics) { lyrics.lines.sortedBy { it.startMs } }
    val placed = remember(lyrics) { lines.map { placeParts(it.text, it.parts) } }
    val texts = remember(lyrics) { lyrics.textLines() }
    val extras = remember(lyrics, addOns?.translate, addOns?.romanize, addOns?.extras) {
        lineExtras(lyrics, texts, addOns, videoId)
    }
    // Each line's laid-out text, to find the word under a finger.
    val layouts = remember(lyrics) { HashMap<Int, androidx.compose.ui.text.TextLayoutResult>() }
    // A held word's meaning box: the song pauses while it's open, and plays again when it closes.
    var held by remember(lyrics) { androidx.compose.runtime.mutableStateOf<HeldWord?>(null) }
    var question by remember(lyrics) { androidx.compose.runtime.mutableStateOf<LyricQuestion?>(null) }
    val explain = addOns?.explain
    val showOverview = explain != null && texts.any(String::isNotBlank)
    var meaningOpen by remember(lyrics) { androidx.compose.runtime.mutableStateOf(false) }
    if (meaningOpen && explain != null) {
        SongMeaningPanel(song, request = { explain(videoId, song, texts, null) }, close = { meaningOpen = false })
        return
    }
    var resumeOnClose by remember { androidx.compose.runtime.mutableStateOf(false) }
    val nowPlaying by androidx.compose.runtime.rememberUpdatedState(playing)
    fun shareLine(text: String) = share(context, song.ifBlank { "Lyrics" }, "“$text”" + if (song.isNotBlank()) " — $song" else "")
    fun hold(word: LyricWord, line: String, index: Int) {
        if (held == null) resumeOnClose = nowPlaying
        if (nowPlaying) togglePlay()
        held = HeldWord(word, line, index)
    }
    fun closeMeaning() {
        held = null
        if (resumeOnClose && !nowPlaying) togglePlay()
        resumeOnClose = false
    }
    held?.let { shown ->
        WordMeaningBox(shown, shareLine = { shareLine(shown.line) }, explainLine = explain?.let {
            { closeMeaning(); question = LyricQuestion(shown.index) }
        }, close = ::closeMeaning)
    }
    if (explain != null) question?.let { selected ->
        key(selected) {
            AiLyricDialog(selected, request = { explain(videoId, song, texts, selected.line) }) { question = null }
        }
    }
    LaunchedEffect(explain != null) { if (explain == null) { question = null; meaningOpen = false } }
    val linePad = with(androidx.compose.ui.platform.LocalDensity.current) { 12.dp.toPx() }
    val offsetMs = addOns?.offsetMs ?: 0L
    val active = remember(lines, position, offsetMs) {
        derivedStateOf(structuralEqualityPolicy()) {
            val time = (position.longValue + offsetMs).coerceAtLeast(0L)
            val index = lines.indexOfLast { it.startMs.toLong() <= time }
            index.takeIf { it >= 0 && lines[it].endMs?.let { end -> time < end.toLong() } != false }
        }
    }.value
    val plainText = lyrics.plainText?.takeIf { lines.isEmpty() }
    var positioned by remember(list) { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(active) {
        val index = active ?: return@LaunchedEffect
        val height = snapshotFlow { list.layoutInfo.viewportSize.height }.first { it > 0 }
        val offset = -(height * 0.38f).toInt()
        if (positioned) list.animateScrollToItem(index, offset)
        else {
            list.scrollToItem(index, offset)
            positioned = true
        }
    }
    val style = MaterialTheme.typography.headlineMedium.copy(fontSize = 30.sp, lineHeight = 36.sp)
    Column(Modifier.fillMaxSize()) {
        Text("Lyrics · ${lyrics.source}", style = MaterialTheme.typography.labelMedium,
            color = glass.inkDim, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
        if (addOns != null) LyricsActions(lyrics, texts, addOns, videoId, extras,
            if (showOverview) ({ meaningOpen = true }) else null)
        LazyColumn(state = list, modifier = Modifier.weight(1f).fillMaxWidth().fadeEdges(16.dp),
            contentPadding = PaddingValues(top = 16.dp, bottom = 16.dp)) {
            plainText?.let { words ->
                // Untimed lyrics are one block, or a line at a time with their translations under them.
                if (extras == null && explain == null) item { Text(words, style = MaterialTheme.typography.titleLarge.copy(lineHeight = 32.sp), color = glass.ink) }
                else item {
                    Column {
                        texts.forEachIndexed { i, text ->
                            Text(text, style = MaterialTheme.typography.titleLarge.copy(lineHeight = 32.sp), color = glass.ink,
                                modifier = Modifier.fillMaxWidth()
                                    .then(if (explain != null && text.isNotBlank()) Modifier
                                        .pointerInput(text, i) { detectTapGestures(onLongPress = { question = LyricQuestion(i) }) }
                                        .semantics { onLongClick(label = aiLyricsText("line")) { question = LyricQuestion(i); true } }
                                    else Modifier)
                                    .padding(top = if (i == 0 || text.isBlank()) 0.dp else 10.dp))
                            ExtraLines(extras?.getOrNull(i), 1f)
                        }
                    }
                }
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
                        .pointerInput(entry.text, i, explain != null) {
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
                                    // Off the words: a story card of the line, where the player offers one.
                                    when {
                                        word != null -> hold(word, entry.text, i)
                                        explain != null && layout != null && at.x <= layout.getLineRight(
                                            layout.getLineForVerticalPosition(at.y - linePad)) + linePad -> question = LyricQuestion(i)
                                        card != null -> card(i)
                                        else -> shareLine(entry.text)
                                    }
                                },
                            )
                        }
                        .semantics {
                            onClick(label = "Play from this line") { seek(entry.startMs.toLong()); true }
                            if (explain != null) onLongClick(label = aiLyricsText("line")) { question = LyricQuestion(i); true }
                        }
                        .padding(vertical = 12.dp)
                // The line on top, so a held word is found where it was before; its translation under it.
                Column(lineModifier) {
                    // Timed word by word: the sung line fills in as it's sung, karaoke style.
                    if (i == active && words.isNotEmpty()) {
                        KaraokeText(entry.text, style, dim = glass.ink.copy(alpha = 0.48f), bright = glass.ink,
                            sung = { sungChars(words, (position.longValue + offsetMs).coerceAtLeast(0L)) }, onLayout = { layouts[i] = it })
                    } else {
                        Text(entry.text, style = style, color = if (i == active) glass.ink else color,
                            onTextLayout = { layouts[i] = it })
                    }
                    ExtraLines(extras?.getOrNull(i), if (i == active) 1f else color.alpha / glass.ink.alpha.coerceAtLeast(0.01f))
                }
            }
            if (lines.isNotEmpty()) item { Spacer(Modifier.height(360.dp)) }
        }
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
    position: LongState,
    offsetMs: Long = 0L,
    modifier: Modifier = Modifier,
    open: () -> Unit,
) {
    val lyrics = (response?.takeIf { it.first == videoId }?.second as? LoadState.Ready)?.value ?: return
    val lines = remember(lyrics) { lyrics.lines.sortedBy { it.startMs } }
    if (lines.isEmpty()) return
    val glass = LocalGlass.current
    val index by remember(lines, position, offsetMs) {
        derivedStateOf(structuralEqualityPolicy()) {
            val time = (position.longValue + offsetMs).coerceAtLeast(0L)
            lines.indexOfLast { it.startMs.toLong() <= time }
        }
    }
    val now = lines.getOrNull(index)?.text ?: "♪"
    val next = lines.getOrNull(index + 1)?.text.orEmpty()
    androidx.compose.foundation.layout.Column(
        modifier.fillMaxWidth().height(58.dp).clickable(onClick = open),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        androidx.compose.animation.AnimatedContent(now, label = "lyricLine") { line ->
            Text(
                line,
                style = MaterialTheme.typography.titleMedium,
                color = glass.ink,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = if (glass.motion) {
                    Modifier.fillMaxWidth().basicMarquee(
                        iterations = Int.MAX_VALUE,
                        initialDelayMillis = 450,
                        repeatDelayMillis = 1200,
                        velocity = 36.dp,
                    )
                } else {
                    Modifier.fillMaxWidth()
                },
            )
        }
        Text(next, style = MaterialTheme.typography.bodyMedium, color = glass.inkDim.copy(alpha = 0.7f), maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
