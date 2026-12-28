package org.ytm.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.activity.compose.BackHandler
import org.ytm.app.core.LocalDownloadedSongs
import org.ytm.app.core.LocalChromePadding
import org.ytm.app.core.TrackSelectionTopBar
import org.ytm.app.core.toggleSelection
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ytm.app.core.CoverMosaic
import org.ytm.app.core.DetailTopBar
import org.ytm.app.core.Dimens
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.PlayButton
import org.ytm.app.core.Shapes
import org.ytm.app.core.TrackRow
import org.ytm.app.core.chromePadding
import org.ytm.app.core.track
import org.ytm.app.playback.ListeningTrail
import uniffi.ytm_ffi.Track
import java.text.DateFormat
import java.util.Date

/**
 * The queue's "Save this session": the songs heard since the session began (the radio's first
 * song, or the first played of an album or playlist), in the order they played, as a playlist.
 */
@Composable
internal fun SaveSessionDialog(model: PlayerModel, playing: Track, dismiss: () -> Unit) {
    val glass = LocalGlass.current
    val songs = remember { ListeningTrail.session(playing) }
    val drive by model.drive.state.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf("${songs.first().title} session") }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Save this session") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (songs.size == 1) "“${songs.first().title}”, as a playlist of its own."
                    else "${songs.size} songs, from “${songs.first().title}” to “${songs.last().title}”, in the order they played.",
                    color = glass.inkDim,
                )
                OutlinedTextField(name, { name = it.take(80) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(
                    when {
                        drive.account != null -> "It goes to your Google Drive too, so your other phones have it."
                        drive.available -> "It stays on this phone. Connect Google Drive in Settings to have it on your other phones too."
                        else -> "It's kept on this phone."
                    },
                    style = MaterialTheme.typography.bodySmall, color = glass.inkFaint,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { model.saveSession(name, songs); dismiss() }, enabled = name.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}

/** A saved session, opened from Library: play it, shuffle it, rename or delete it. */
@Composable
internal fun SavedSessionScreen(music: MusicRepository, model: PlayerModel, id: String, close: () -> Unit) {
    val glass = LocalGlass.current
    val all by music.sessions.sessions.collectAsStateWithLifecycle(initialValue = null)
    val session = all?.firstOrNull { it.id == id }
    // Deleted: nothing left to show.
    LaunchedEffect(all, session) { if (all != null && session == null) close() }
    if (session == null) return
    val tracks = remember(session) { session.songs.map { it.track() } }
    val export = org.ytm.app.core.rememberPlaylistExporter(music, session.name) { tracks }
    val customCovers by music.playlistCovers.covers.collectAsStateWithLifecycle()
    val coverKey = "session:$id"
    val customCover = customCovers[coverKey]
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var editingCover by remember { mutableStateOf(false) }

    var selected by remember(id, session.songs, session.removedPositions) { mutableStateOf(emptySet<Int>()) }
    val selection = selected
    val back: () -> Unit = { if (selected.isEmpty()) close() else selected = emptySet() }
    BackHandler(enabled = selection.isNotEmpty(), onBack = back)
    val selectedTracks = selection.sorted().mapNotNull { tracks.getOrNull(it) }
    val selectedDownloads = selectedTracks.map { it.id }.toSet().intersect(LocalDownloadedSongs.current)
    val listState = rememberLazyListState()
    val headerCollapsed by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 420 }
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = chromePadding(16.dp)) {
            item { Spacer(Modifier.height(52.dp)) }
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = Dimens.gap),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    val coverMod = Modifier
                        .size(220.dp)
                        .shadow(28.dp, Shapes.card, ambientColor = glass.glow, spotColor = glass.glow)
                        .clickable { editingCover = true }
                    if (customCover != null) {
                        org.ytm.app.core.CustomPlaylistCoverArt(customCover, coverMod)
                    } else {
                        CoverMosaic(tracks, coverMod)
                    }
                    Text(session.name, style = MaterialTheme.typography.headlineMedium, color = glass.ink,
                        textAlign = TextAlign.Center, modifier = Modifier.padding(top = 20.dp))
                    val minutes = session.songs.sumOf { it.durationS ?: 0 } / 60
                    Text(
                        "${tracks.size} song${if (tracks.size == 1) "" else "s"}" + (if (minutes > 0) " · $minutes min" else "") +
                            " · saved " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(session.createdAt)),
                        style = MaterialTheme.typography.bodyMedium, color = glass.inkDim, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        PlayButton(tracks, 0, enabled = tracks.isNotEmpty(), playlistKey = "session:$id")
                        GlassIconButton(Icons.Filled.Shuffle, "Shuffle", size = 48.dp, enabled = tracks.isNotEmpty()) {
                            model.playShuffled(tracks)
                        }
                        Box {
                            GlassIconButton(Icons.Filled.MoreVert, "More", size = 48.dp) { menu = true }
                            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                                org.ytm.app.core.PlaylistExportItems(export) { menu = false }
                                DropdownMenuItem(text = { Text("Customize cover") }, onClick = { menu = false; editingCover = true },
                                    leadingIcon = { Icon(Icons.Filled.Edit, null) })
                                DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; renaming = true },
                                    leadingIcon = { Icon(Icons.Filled.Edit, null) })
                                DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; deleting = true },
                                    leadingIcon = { Icon(Icons.Filled.DeleteOutline, null) })
                            }
                        }
                    }
                    org.ytm.app.core.PlaylistResumeButton(music, "session:$id", tracks)
                }
            }
            // The same song can come twice in a session: rows go by place, not by song.
            items(tracks.size, key = { "s-$it" }) { index ->
                TrackRow(tracks, index, selected = if (selected.isEmpty()) null else index in selected,
                    playlistKey = "session:$id",
                    toggleSelection = { selected = selected.toggleSelection(index) },
                    swipeToLike = true, swipeToRemove = { model.removeSessionSong(session, index) })
            }
        }
        if (selectedTracks.isNotEmpty()) {
            TrackSelectionTopBar(
                tracks = selectedTracks,
                downloads = selectedDownloads,
                music = music,
                clear = { selected = emptySet() },
                remove = { music.sessions.removeSongs(session, selection) },
            )
        } else {
            DetailTopBar(
                title = session.name,
                collapsed = headerCollapsed,
                onBack = back,
            )
        }
    }
    if (renaming) {
        var name by remember { mutableStateOf(session.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename") },
            text = { OutlinedTextField(name, { name = it.take(80) }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(onClick = { renaming = false; model.renameSession(session.id, name) },
                    enabled = name.isNotBlank()) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete “${session.name}”?") },
        text = { Text("It goes from this phone, and from your Google Drive and your other phones when they sync.", color = glass.inkDim) },
        confirmButton = {
            TextButton(onClick = { deleting = false; model.deleteSession(session.id) }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
    )
    if (editingCover) {
        PlaylistCoverMakerDialog(
            defaultTitle = session.name,
            existing = customCover,
            onSave = { music.playlistCovers.set(coverKey, it) },
            onReset = { music.playlistCovers.clear(coverKey) },
            onDismiss = { editingCover = false },
        )
    }
}
