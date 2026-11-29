package org.ytm.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    LaunchedEffect(active) {
        if (active != null) list.animateScrollToItem((active - 1).coerceAtLeast(0))
    }
    LazyColumn(state = list, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(20.dp)) {
        item { Text(lyrics.source, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(bottom = 12.dp)) }
        lyrics.plainText?.let { words -> item { Text(words) } }
        itemsIndexed(lines) { i, line ->
            Text(
                line.text,
                color = if (i == active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().semantics { selected = i == active }
                    .clickable { seek(line.startMs.toLong()) }.padding(vertical = 8.dp),
            )
        }
    }
}
