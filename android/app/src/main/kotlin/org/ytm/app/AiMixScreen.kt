package org.ytm.app

import org.ytm.app.core.aiMessage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import org.ytm.app.core.Dimens
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.TrackRow
import org.ytm.app.core.chromePadding
import org.ytm.app.core.load
import uniffi.ytm_ffi.AiMixResult
import uniffi.ytm_ffi.AiProvider
import uniffi.ytm_ffi.Track
import uniffi.ytm_ffi.aiMixText

@Composable
internal fun AiMixEntry(compact: Boolean = false, open: () -> Unit) {
    if (compact) {
        IconButton(onClick = open) { Icon(Icons.Filled.AutoAwesome, aiMixText("title")) }
    } else {
        TextButton(onClick = open, modifier = Modifier.padding(horizontal = Dimens.gutter)) {
            Icon(Icons.Filled.AutoAwesome, null, Modifier.padding(end = 8.dp))
            Text(aiMixText("title"))
        }
    }
}

private class AiMixDraft : ViewModel() {
    var songs by mutableStateOf(emptyList<Track>())
    var playlistName by mutableStateOf("")
    var saved by mutableStateOf(false)
}

@Composable
internal fun AiMixScreen(music: MusicRepository, model: PlayerModel, close: () -> Unit, signIn: () -> Unit) {
    val draft = viewModel { AiMixDraft() }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val accountRevision by music.accountRevision.collectAsStateWithLifecycle()
    val online by music.isOnline.collectAsStateWithLifecycle()
    var signedIn by remember { mutableStateOf(false) }
    var providers by remember { mutableStateOf(emptySet<AiProvider>()) }
    var prompt by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var consent by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }

    LaunchedEffect(accountRevision) {
        val result = load { music.client().account() != null }
        signedIn = (result as? LoadState.Ready)?.value == true
    }
    LaunchedEffect(music) {
        providers = (load { music.aiProviders() } as? LoadState.Ready)?.value.orEmpty()
    }

    fun generate(useListening: Boolean) {
        if (busy || !music.settings.current.aiMix || prompt.isBlank() || providers.isEmpty()) return
        keyboard?.hide()
        val request = prompt.trim()
        busy = true
        message = null
        draft.songs = emptyList()
        draft.saved = false
        scope.launch {
            try {
                val result = load {
                    val artists = if (useListening) music.topArtistsForMix() else emptyList()
                    music.client().aiMakeMix(request, artists, music.settings.current.hideExplicit)
                }
                when (result) {
                    is LoadState.Ready -> when (val answer = result.value) {
                        is AiMixResult.Songs -> {
                            draft.songs = answer.tracks
                            draft.playlistName = request.take(80)
                            if (draft.songs.isEmpty()) message = aiMixText("empty")
                        }
                        is AiMixResult.Failed -> message = answer.status.aiMessage()
                    }
                    is LoadState.Failed -> message = result.message
                    LoadState.Loading -> Unit
                }
            } finally {
                busy = false
            }
        }
    }

    LazyColumn(contentPadding = chromePadding()) {
        item {
            ScreenHeading(aiMixText("title")) {
                IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            }
            Column(Modifier.padding(horizontal = Dimens.gutter), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(prompt, { prompt = it.take(500) }, label = { Text(aiMixText("prompt")) },
                    placeholder = { Text(aiMixText("example")) }, enabled = !busy, modifier = Modifier.fillMaxWidth())
                if (providers.isNotEmpty()) Text(providers.sortedBy { it.ordinal }.joinToString(" → ") { it.label })
                val canGenerate = online && !busy && prompt.isNotBlank() && providers.isNotEmpty()
                Button(onClick = { generate(false) }, enabled = canGenerate) { Text(aiMixText("generate")) }
                TextButton(onClick = { consent = true }, enabled = canGenerate) { Text(aiMixText("listening")) }
                if (!online) Text("Connect to the internet to make a mix.")
                if (busy) LoadingRow()
            }
            message?.let { MessageRow(it) }
            if (draft.songs.isNotEmpty()) {
                Row(Modifier.padding(horizontal = Dimens.gutter)) {
                    TextButton(onClick = { model.play(draft.songs, 0, null) }) { Text(aiMixText("play")) }
                    if (!draft.saved) TextButton(enabled = !busy, onClick = { if (signedIn) naming = true else signIn() }) {
                        Text(aiMixText(if (signedIn) "save" else "sign-in"))
                    }
                }
            }
        }
        items(draft.songs.size, key = { draft.songs[it].id }) { index -> TrackRow(draft.songs, index) }
    }

    if (consent) AlertDialog(
        onDismissRequest = { consent = false },
        title = { Text(aiMixText("listening")) },
        text = { Text(aiMixText("consent") + "\n\n" + providers.sortedBy { it.ordinal }.joinToString(" → ") { it.label }) },
        confirmButton = { TextButton(onClick = { consent = false; generate(true) }) { Text(aiMixText("accept")) } },
        dismissButton = { TextButton(onClick = { consent = false; generate(false) }) { Text(aiMixText("decline")) } },
    )
    if (naming) AlertDialog(
        onDismissRequest = { naming = false },
        title = { Text(aiMixText("save")) },
        text = { OutlinedTextField(draft.playlistName, { draft.playlistName = it.take(80) }, label = { Text(aiMixText("name")) }, singleLine = true) },
        confirmButton = {
            TextButton(enabled = draft.playlistName.isNotBlank(), onClick = {
                val ids = draft.songs.map { it.id }
                val name = draft.playlistName.trim()
                naming = false
                busy = true
                scope.launch {
                    try {
                        when (val result = load { music.client().createPlaylist(name, ids) }) {
                            is LoadState.Ready -> {
                                music.playlistsChanged()
                                draft.saved = true
                                message = aiMixText("saved")
                            }
                            is LoadState.Failed -> message = result.message
                            LoadState.Loading -> Unit
                        }
                    } finally {
                        busy = false
                    }
                }
            }) { Text(aiMixText("save")) }
        },
        dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } },
    )
}

private suspend fun MusicRepository.topArtistsForMix(): List<String> {
    val since = System.currentTimeMillis() - java.util.concurrent.TimeUnit.DAYS.toMillis(90)
    return plays.since(since).filter { it.artist.isNotBlank() && it.listenedMs > 0 }
        .groupingBy { it.artist.trim() }.fold(0L) { total, play -> total + play.listenedMs }
        .entries.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
        .take(15).map { it.key }
}
