package org.ytm.app.collection

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.ytm.app.core.Dimens
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LoadState
import org.ytm.app.core.LocalHideExplicit
import org.ytm.app.core.LocalSongActions
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.SkeletonRows
import org.ytm.app.core.TrackRow
import org.ytm.app.core.chromePadding
import org.ytm.app.core.load
import org.ytm.app.core.visibleSongIndices
import uniffi.ytm_ffi.Track

/** Song lists from the account that aren't playlists: what you played, and what you uploaded. */
enum class TrackList(val title: String, val empty: String) {
    HISTORY("History", "Songs you play will appear here."),
    UPLOADS("Uploads", "Songs you upload to YouTube Music will appear here."),
}

private class TrackListViewModel(private val music: MusicRepository, private val list: TrackList) : ViewModel() {
    val state = MutableStateFlow<LoadState<List<Track>>>(LoadState.Loading)

    init { viewModelScope.launch { music.libraryRevision.collect { refresh() } } }

    fun refresh() {
        state.value = LoadState.Loading
        viewModelScope.launch {
            state.value = load {
                when (list) {
                    TrackList.HISTORY -> music.client().history()
                    TrackList.UPLOADS -> music.client().uploads()
                }
            }
        }
    }
}

@Composable
fun TrackListScreen(music: MusicRepository, list: TrackList, back: () -> Unit) {
    val model = viewModel(key = list.name) { TrackListViewModel(music, list) }
    val state by model.state.collectAsStateWithLifecycle()
    val hideExplicit = LocalHideExplicit.current
    val actions = LocalSongActions.current
    Box(Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = chromePadding()) {
            item { Spacer(Modifier.height(48.dp)) }
            item { ScreenHeading(list.title) }
            when (val result = state) {
                LoadState.Loading -> item { Column { SkeletonRows(8) } }
                is LoadState.Failed -> item { MessageRow(result.message, model::refresh) }
                is LoadState.Ready -> {
                    val songs = result.value
                    val visible = songs.visibleSongIndices(hideExplicit)
                    if (visible.isEmpty()) item { MessageRow(list.empty) }
                    else {
                        item {
                            Row(Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp)) {
                                GlowButton("Play", Icons.Filled.PlayArrow) { actions.play(songs, visible.first()) }
                                Spacer(Modifier.padding(5.dp))
                                GlassButton("Shuffle", Icons.Filled.Shuffle) { actions.playShuffled(visible.map { songs[it] }) }
                            }
                        }
                        items(visible) { index -> TrackRow(songs, index) }
                    }
                }
            }
        }
        GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back",
            Modifier.statusBarsPadding().padding(start = Dimens.gap, top = 4.dp), onClick = back)
    }
}
