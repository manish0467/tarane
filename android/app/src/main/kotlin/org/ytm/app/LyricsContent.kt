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
import androidx.compose.ui.unit.sp
import org.ytm.app.core.Dimens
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
    seek: (Long) -> Unit,
) {
    val state = response?.takeIf { it.first == videoId }?.second ?: LoadState.Loading
    when (state) {
        LoadState.Loading -> LoadingRow()
        is LoadState.Failed -> MessageRow(state.message)
        is LoadState.Ready -> {
            val lyrics = state.value
            if (lyrics == null) MessageRow("No lyrics for this song.")
            else key(videoId) { LyricsLines(lyrics, position, seek) }
        }
    }
}

@Composable
private fun LyricsLines(lyrics: Lyrics, position: Long, seek: (Long) -> Unit) {
    val list = rememberLazyListState()
    val lines = remember(lyrics) { lyrics.lines.sortedBy { it.startMs } }
    val index = lines.indexOfLast { it.startMs.toLong() <= position }
    val active = index.takeIf {
        it >= 0 && lines[it].endMs?.let { end -> position < end.toLong() } != false
    }
    // Keep the line being sung about a third of the way down, with what's next in view.
    LaunchedEffect(active) {
        if (active != null) {
            val third = list.layoutInfo.viewportSize.height / 3
            // Lines come after the source label, and the plain text when there is some.
            val first = 1 + if (lyrics.plainText != null) 1 else 0
            list.animateScrollToItem(active + first, -third)
        }
    }
    val line = MaterialTheme.typography.headlineSmall.copy(lineHeight = 32.sp)
    LazyColumn(state = list, modifier = Modifier.fillMaxWidth().fillMaxHeight(0.85f),
        contentPadding = PaddingValues(horizontal = Dimens.gutter, vertical = Dimens.gap)) {
        item {
            Text("Lyrics · ${lyrics.source}", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = Dimens.gap))
        }
        lyrics.plainText?.let { words ->
            item { Text(words, style = MaterialTheme.typography.titleLarge.copy(lineHeight = 30.sp)) }
        }
        itemsIndexed(lines) { i, entry ->
            val target = when {
                i == active -> MaterialTheme.colorScheme.onSurface
                active != null && i < active -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.30f)
                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
            }
            val color by animateColorAsState(target, tween(250), label = "lyric")
            Text(
                entry.text,
                style = line,
                color = color,
                modifier = Modifier.fillMaxWidth().semantics { selected = i == active }
                    .clickable { seek(entry.startMs.toLong()) }.padding(vertical = 10.dp),
            )
        }
        item { Spacer(Modifier.height(240.dp)) }
    }
}
