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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.ytm.app.core.DetailTopBar
import org.ytm.app.core.Dimens
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.PlayButton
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

/** Song lists from the account that aren't playlists: what it has played, on any device. */
enum class TrackList(val title: String, val empty: String) {
    HISTORY("YouTube Music history", "Songs your account plays will appear here."),
}

private class TrackListViewModel(private val music: MusicRepository, private val list: TrackList) : ViewModel() {
    val state = MutableStateFlow<LoadState<List<Track>>>(LoadState.Loading)

    init { viewModelScope.launch { music.playlistRevision.collect { refresh() } } }

    fun refresh() {
        state.value = LoadState.Loading
        viewModelScope.launch {
            state.value = load {
                when (list) {
                    TrackList.HISTORY -> music.client().history()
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
    val listState = rememberLazyListState()
    val collapsed by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 80 }
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = listState, contentPadding = chromePadding()) {
            item { Spacer(Modifier.height(52.dp)) }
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
                                PlayButton(songs, visible.first())
                                Spacer(Modifier.padding(5.dp))
                                GlassButton("Shuffle", Icons.Filled.Shuffle) { actions.playShuffled(visible.map { songs[it] }) }
                            }
                        }
                        items(visible) { index -> TrackRow(songs, index) }
                    }
                }
            }
        }
        DetailTopBar(list.title, collapsed = collapsed, onBack = back)
    }
}
