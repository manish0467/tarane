package org.ytm.app

import org.ytm.app.core.aiMessage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.ytm.app.core.Dimens
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.TrackRow
import org.ytm.app.core.chromePadding
import org.ytm.app.core.load
import uniffi.ytm_ffi.AiSong
import uniffi.ytm_ffi.AiSongSearch
import uniffi.ytm_ffi.aiSearchText

@Composable
internal fun AiSearchEntry(compact: Boolean = false, open: () -> Unit) {
    if (compact) {
        IconButton(onClick = open) { Icon(Icons.Filled.TravelExplore, aiSearchText("title")) }
    } else {
        TextButton(onClick = open, modifier = Modifier.padding(horizontal = Dimens.gutter)) {
            Icon(Icons.Filled.TravelExplore, null, Modifier.padding(end = 8.dp))
            Text(aiSearchText("title"))
        }
    }
}

@Composable
internal fun AiSearchScreen(music: MusicRepository, model: PlayerModel, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val glass = LocalGlass.current
    val online by music.isOnline.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var songs by androidx.compose.runtime.remember { mutableStateOf(emptyList<AiSong>()) }
    var message by androidx.compose.runtime.remember { mutableStateOf<String?>(null) }
    var busy by androidx.compose.runtime.remember { mutableStateOf(false) }

    fun find() {
        val request = query.trim()
        if (busy || request.isEmpty()) return
        keyboard?.hide()
        busy = true
        message = null
        songs = emptyList()
        scope.launch {
            try {
                when (val result = load { music.client().aiSearchWords(request, music.settings.current.hideExplicit) }) {
                    is LoadState.Ready -> when (val answer = result.value) {
                        is AiSongSearch.Songs -> {
                            songs = answer.songs
                            if (songs.isEmpty()) message = aiSearchText("empty")
                        }
                        is AiSongSearch.Failed -> message = answer.status.aiMessage()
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
            ScreenHeading(aiSearchText("title")) {
                IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            }
            Column(Modifier.padding(horizontal = Dimens.gutter), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { query = it.take(500) }, label = { Text(aiSearchText("prompt")) },
                    placeholder = { Text(aiSearchText("example")) }, enabled = !busy, modifier = Modifier.fillMaxWidth())
                Text(aiSearchText("disclosure"), style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                Button(onClick = ::find, enabled = online && !busy && query.isNotBlank()) { Text(aiSearchText("generate")) }
                if (!online) Text("Connect to the internet to search.")
                if (busy) LoadingRow()
            }
            message?.let { MessageRow(it) }
            if (songs.isNotEmpty()) TextButton(
                onClick = { model.play(songs.map { it.track }, 0, null) },
                modifier = Modifier.padding(horizontal = Dimens.gutter),
            ) { Text(aiSearchText("play")) }
        }
        val tracks = songs.map { it.track }
        items(songs.size, key = { songs[it].track.id }) { index ->
            Column {
                TrackRow(tracks, index)
                Text(songs[index].reason, Modifier.padding(start = Dimens.gutter + Dimens.rowArt + Dimens.gap, end = Dimens.gutter, bottom = 6.dp),
                    style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
            }
        }
    }
}
