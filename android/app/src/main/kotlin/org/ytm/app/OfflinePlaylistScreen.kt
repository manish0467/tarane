package org.ytm.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.activity.compose.BackHandler
import org.ytm.app.core.DetailTopBar
import org.ytm.app.core.LocalChromePadding
import org.ytm.app.core.TrackSelectionBar
import org.ytm.app.core.toggleSelection
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.ytm.app.core.CoverMosaic
import org.ytm.app.core.Dimens
import org.ytm.app.core.DownloadRow
import org.ytm.app.core.DownloadStatus
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.PlayButton
import org.ytm.app.core.LoadState
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.OFFLINE_PLAYLIST
import org.ytm.app.core.Shapes
import org.ytm.app.core.TrackRow
import org.ytm.app.core.chromePadding
import org.ytm.app.core.load

/** How the Offline playlist's songs are ordered. */
internal enum class DownloadSort(val title: String) { RECENT("Recently added"), TITLE("Title"), ARTIST("Artist") }

/** The downloaded songs in [sort] order, the newest first by default. */
internal fun List<DownloadRow>.offlineOrder(sort: DownloadSort = DownloadSort.RECENT): List<DownloadRow> =
    filter { it.status == DownloadStatus.DONE }.let { list ->
        when (sort) {
            DownloadSort.RECENT -> list.sortedByDescending { it.queuedAt }
            DownloadSort.TITLE -> list.sortedBy { it.title.lowercase() }
            DownloadSort.ARTIST -> list.sortedBy { it.track().artists.firstOrNull()?.name?.lowercase().orEmpty() }
        }
    }

/**
 * Every downloaded song as one playlist, opened like any other: its cover made of the songs',
 * Play and Shuffle, find and sort, and the songs. It's kept on the phone, so it plays offline.
 */
@Composable
internal fun OfflinePlaylistScreen(music: MusicRepository, rows: List<DownloadRow>, model: PlayerModel, close: () -> Unit) {
    val glass = LocalGlass.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var find by rememberSaveable { mutableStateOf("") }
    var finding by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf(DownloadSort.RECENT) }
    var menu by remember { mutableStateOf(false) }
    var confirmAll by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    val done = remember(rows, sort) { rows.offlineOrder(sort) }
    val all = remember(done) { done.map { it.track() } }
    val needle = find.trim()
    val tracks = remember(all, needle) {
        if (needle.isEmpty()) all else all.filter { t ->
            t.title.contains(needle, true) || t.album?.name?.contains(needle, true) == true ||
                t.artists.any { it.name.contains(needle, true) }
        }
    }
    val bytes = done.sumOf { it.total ?: it.completed }

    var selected by remember { mutableStateOf(emptySet<String>()) }
    val selection = selected
    val back: () -> Unit = { if (selected.isEmpty()) close() else selected = emptySet() }
    BackHandler(enabled = selection.isNotEmpty(), onBack = back)
    val selectedDownloads = done.mapNotNull { it.videoId.takeIf(selection::contains) }.toSet()
    val listState = rememberLazyListState()
    val headerCollapsed by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 420 }
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = chromePadding(if (selected.isEmpty()) 16.dp else 120.dp)) {
            item { Spacer(Modifier.height(52.dp)) }
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = Dimens.gap),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    CoverMosaic(all, Modifier.size(220.dp).shadow(28.dp, Shapes.card, ambientColor = glass.glow, spotColor = glass.glow))
                    Text(OFFLINE_PLAYLIST, style = MaterialTheme.typography.headlineMedium, color = glass.ink,
                        textAlign = TextAlign.Center, modifier = Modifier.padding(top = 20.dp))
                    Text(
                        if (done.isEmpty()) "Nothing downloaded yet"
                        else "${done.size} song${if (done.size == 1) "" else "s"} · ${Formatter.formatShortFileSize(context, bytes)} · plays with no connection",
                        style = MaterialTheme.typography.bodyMedium, color = glass.inkDim, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    if (done.isNotEmpty()) Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        PlayButton(tracks, 0, enabled = tracks.isNotEmpty())
                        GlassIconButton(Icons.Filled.Shuffle, "Shuffle", size = 48.dp, enabled = tracks.isNotEmpty()) { model.playShuffled(tracks) }
                        GlassIconButton(Icons.Filled.Search, "Find in $OFFLINE_PLAYLIST", size = 48.dp,
                            tint = if (finding) glass.glow else null) { finding = !finding; if (!finding) find = "" }
                        Box {
                            GlassIconButton(Icons.AutoMirrored.Filled.Sort, "Sort: ${sort.title}", size = 48.dp) { menu = true }
                            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                                DownloadSort.entries.forEach { option ->
                                    DropdownMenuItem(text = { Text(option.title + if (option == sort) "  ✓" else "") },
                                        onClick = { sort = option; menu = false })
                                }
                                HorizontalDivider(color = glass.hairline)
                                DropdownMenuItem(text = { Text("Delete all downloads") }, onClick = { menu = false; confirmAll = true },
                                    leadingIcon = { Icon(Icons.Filled.DeleteOutline, null) })
                            }
                        }
                    }
                }
            }
            message?.let { item { MessageRow(it) } }
            if (finding) item {
                TextField(
                    value = find, onValueChange = { find = it },
                    placeholder = { Text("Title, artist or album") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    trailingIcon = {
                        androidx.compose.material3.IconButton(onClick = { find = ""; finding = false }) { Icon(Icons.Filled.Close, "Close search") }
                    },
                    singleLine = true, shape = CircleShape,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = glass.fillStrong, unfocusedContainerColor = glass.fill,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 6.dp),
                )
            }
            when {
                done.isEmpty() -> item {
                    MessageRow("Download songs from their ⋯ menu, or a whole album or playlist from its page, and they'll be here.")
                }
                tracks.isEmpty() -> item { MessageRow("No songs match “$needle”.") }
                else -> items(tracks.size, key = { "o-" + tracks[it].id }) { index ->
                    val songId = tracks[index].id
                    TrackRow(tracks, index, selected = if (selected.isEmpty()) null else songId in selected,
                        toggleSelection = { selected = selected.toggleSelection(songId) })
                }
            }
        }
        DetailTopBar(
            title = if (selected.isNotEmpty()) "${selected.size} selected" else OFFLINE_PLAYLIST,
            collapsed = selected.isNotEmpty() || headerCollapsed,
            onBack = back,
            backIcon = if (selected.isNotEmpty()) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack,
            backDescription = if (selected.isNotEmpty()) "Clear selection" else "Back",
        )
        TrackSelectionBar(selection.size, selectedDownloads, music, { selected = emptySet() },
            Modifier.align(Alignment.BottomCenter).padding(bottom = LocalChromePadding.current.calculateBottomPadding()),
        )
    }
    if (confirmAll) AlertDialog(
        onDismissRequest = { confirmAll = false },
        title = { Text("Delete all downloads?") },
        text = { Text("${done.size} songs (${Formatter.formatShortFileSize(context, bytes)}) will be removed from this phone. Smart Offline will download its mix again on Wi-Fi if it's on.") },
        confirmButton = {
            TextButton(onClick = {
                confirmAll = false
                scope.launch {
                    message = (load { rows.forEach { music.downloads.remove(it.videoId) } } as? LoadState.Failed)?.message
                }
            }) { Text("Delete all") }
        },
        dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancel") } },
    )
}
