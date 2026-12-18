package org.ytm.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.ytm.app.core.*
import uniffi.ytm_ffi.AddResult
import uniffi.ytm_ffi.DuplicatePolicy
import uniffi.ytm_ffi.PlaylistRemoval
import uniffi.ytm_ffi.Target
import uniffi.ytm_ffi.Track

internal sealed interface SongPlaylistEdit {
    val track: Track
    data class Add(override val track: Track) : SongPlaylistEdit
    data class AddMany(val tracks: List<Track>) : SongPlaylistEdit {
        override val track get() = tracks.first()
    }
    data class Remove(override val track: Track, val id: String, val setId: String) : SongPlaylistEdit
}

@Composable
internal fun SongPlaylistDialog(music: MusicRepository, edit: SongPlaylistEdit, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember(edit) { mutableStateOf(false) }
    var error by remember(edit) { mutableStateOf<String?>(null) }
    var duplicate by remember(edit) { mutableStateOf<String?>(null) }
    var playlists by remember(edit) { mutableStateOf<LoadState<List<Pair<String, String>>>>(LoadState.Loading) }
    LaunchedEffect(edit) {
        if (edit !is SongPlaylistEdit.Remove) playlists = load {
            val library = music.client().library()
            check(!library.playlistsFailed)
            library.playlists.mapNotNull { card ->
                val id = (card.target as? Target.Playlist)?.id?.takeIf { it.startsWith("PL") }
                id?.let { it to card.title }
            }
        }
    }

    fun submit(action: suspend () -> AddResult) {
        busy = true
        error = null
        scope.launch {
            try {
                when (val result = load(action)) {
                    is LoadState.Ready -> if (result.value is AddResult.Added) {
                        music.playlistsChanged()
                        close()
                    }
                    is LoadState.Failed -> error = result.message
                    LoadState.Loading -> Unit
                }
            } finally { busy = false }
        }
    }

    val feedback = LocalFeedback.current
    fun savedForLater() = feedback.show("Saved on this phone. It syncs when you're back online.")

    // Offline, the change is kept on the phone and sent once there's a connection.
    fun add(id: String, policy: DuplicatePolicy) = submit {
        if (edit is SongPlaylistEdit.AddMany) {
            val tracks = edit.tracks.distinctBy { it.id }
            val sent = music.edits.sendOrKeep(tracks.map { PendingEdit(kind = EditKind.ADD, videoId = it.id, playlistId = id) }) {
                music.client().addToPlaylist(id, tracks, DuplicatePolicy.SKIP)
            }
            if (!sent) savedForLater()
            return@submit AddResult.Added
        }
        var result: AddResult = AddResult.Added
        val sent = music.edits.sendOrKeep(org.ytm.app.core.PendingEdit(kind = org.ytm.app.core.EditKind.ADD,
            videoId = edit.track.id, playlistId = id)) {
            result = music.client().addToPlaylist(id, listOf(edit.track), policy)
            if (result is AddResult.Duplicates) duplicate = id
        }
        if (!sent) savedForLater()
        result
    }

    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(if (edit is SongPlaylistEdit.Remove) "Remove from playlist" else "Add to playlist") },
        text = {
            Column {
                when {
                    edit is SongPlaylistEdit.Remove -> Text("Remove “${edit.track.title}” from this playlist?")
                    duplicate != null -> Text("This playlist already contains the song. Add it again?")
                    else -> when (val result = playlists) {
                        LoadState.Loading -> LoadingRow()
                        is LoadState.Failed -> Text(result.message)
                        is LoadState.Ready -> if (result.value.isEmpty()) Text("No playlists. Create one from Library.")
                        else LazyColumn(Modifier.heightIn(max = 300.dp)) {
                            items(result.value) { (id, title) ->
                                TextButton(enabled = !busy, onClick = { add(id, DuplicatePolicy.ASK) }) { Text(title) }
                            }
                        }
                    }
                }
                error?.let { Text(it) }
            }
        },
        confirmButton = {
            when {
                edit is SongPlaylistEdit.Remove -> TextButton(enabled = !busy, onClick = {
                    submit {
                        val sent = music.edits.sendOrKeep(org.ytm.app.core.PendingEdit(kind = org.ytm.app.core.EditKind.REMOVE,
                            videoId = edit.track.id, playlistId = edit.id, setId = edit.setId)) {
                            music.client().removeFromPlaylist(edit.id, listOf(PlaylistRemoval(edit.track.id, edit.setId)))
                        }
                        if (!sent) savedForLater()
                        AddResult.Added
                    }
                }) { Text("Remove") }
                duplicate != null -> TextButton(enabled = !busy, onClick = {
                    duplicate?.let { add(it, DuplicatePolicy.ADD) }
                }) { Text("Add again") }
            }
        },
        dismissButton = { TextButton(onClick = close, enabled = !busy) { Text("Cancel") } },
    )
}
