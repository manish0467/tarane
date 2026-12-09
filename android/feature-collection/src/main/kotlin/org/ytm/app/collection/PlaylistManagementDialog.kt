package org.ytm.app.collection

import org.ytm.app.core.aiMessage
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.load
import uniffi.ytm_ffi.AiPlaylistIdea
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.Target
import uniffi.ytm_ffi.aiPlaylistText

@Composable
internal fun PlaylistManagementDialog(music: MusicRepository, card: Card?, close: () -> Unit) {
    val id = (card?.target as? Target.Playlist)?.id
    val scope = rememberCoroutineScope()
    var title by remember(card) { mutableStateOf(card?.title.orEmpty()) }
    var description by remember(card) { mutableStateOf("") }
    var tracks by remember(card) { mutableStateOf(emptyList<String>()) }
    var busy by remember(card) { mutableStateOf(false) }
    var suggesting by remember(card) { mutableStateOf(false) }
    var suggested by remember(card) { mutableStateOf(false) }
    var deleting by remember(card) { mutableStateOf(false) }
    var error by remember(card) { mutableStateOf<String?>(null) }
    var owned by remember(card) { mutableStateOf<LoadState<Boolean>>(LoadState.Loading) }
    LaunchedEffect(id) {
        if (id != null) owned = load {
            val page = music.client().playlist(id)
            try {
                title = page.collection.title
                description = page.collection.description.orEmpty()
                tracks = page.collection.entries.take(30).map { entry ->
                    entry.track.title + " - " + entry.track.artists.joinToString { it.name }
                }
                page.collection.owned
            } finally {
                page.continuation?.destroy()
                page.collection.destroy()
            }
        }
    }
    val editable = id == null || owned == LoadState.Ready(true)
    val aiEnabled = music.settings.current.aiPlaylist

    fun submit(action: suspend () -> Unit) {
        busy = true
        error = null
        scope.launch {
            try {
                when (val result = load(action)) {
                    is LoadState.Ready -> {
                        music.playlistsChanged()
                        close()
                    }
                    is LoadState.Failed -> error = result.message
                    LoadState.Loading -> Unit
                }
            } finally { busy = false }
        }
    }

    fun suggest() {
        if (busy || suggesting) return
        suggesting = true
        error = null
        scope.launch {
            try {
                when (val result = load { music.client().aiPlaylistIdea(title, description, tracks) }) {
                    is LoadState.Ready -> when (val idea = result.value) {
                        is AiPlaylistIdea.Idea -> {
                            title = idea.name
                            description = idea.description
                            suggested = true
                        }
                        is AiPlaylistIdea.Failed -> error = idea.status.aiMessage()
                    }
                    is LoadState.Failed -> error = result.message
                    LoadState.Loading -> Unit
                }
            } finally { suggesting = false }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(if (deleting) "Delete playlist" else if (id == null) "Create playlist" else "Manage playlist") },
        text = {
            Column {
                when {
                    deleting -> Text("Delete “${card?.title}”?")
                    editable -> {
                        OutlinedTextField(title, { title = it }, label = { Text(aiPlaylistText("name")) },
                            singleLine = true, enabled = !busy)
                        OutlinedTextField(description, { description = it }, label = { Text(aiPlaylistText("description")) },
                            enabled = !busy)
                        if (aiEnabled) {
                            TextButton(enabled = !busy && !suggesting, onClick = ::suggest) {
                                Text(aiPlaylistText("suggest"))
                            }
                            if (suggesting) LoadingRow()
                            if (suggested) Text(aiPlaylistText("preview"),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    owned is LoadState.Loading -> LoadingRow()
                    owned is LoadState.Failed -> Text((owned as LoadState.Failed).message)
                    else -> Text("Only the owner can rename or delete this playlist.")
                }
                error?.let { Text(it) }
            }
        },
        confirmButton = {
            if (editable) {
                TextButton(enabled = !busy && (deleting || title.isNotBlank()), onClick = {
                    submit {
                        val client = music.client()
                        when {
                            id == null -> {
                                val created = client.createPlaylist(title.trim(), emptyList())
                                if (description.isNotBlank()) client.editPlaylist(created, title.trim(), description.trim())
                            }
                            deleting -> client.deletePlaylist(id)
                            description.isBlank() -> client.renamePlaylist(id, title.trim())
                            else -> client.editPlaylist(id, title.trim(), description.trim())
                        }
                    }
                }) { Text(if (deleting) "Delete" else if (id == null) "Create" else "Save") }
            }
        },
        dismissButton = {
            if (id != null && editable && !deleting) {
                TextButton(enabled = !busy, onClick = { deleting = true; error = null }) { Text("Delete…") }
            }
            TextButton(enabled = !busy, onClick = close) { Text("Cancel") }
        },
    )
}
