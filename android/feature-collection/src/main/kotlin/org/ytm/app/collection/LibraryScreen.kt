package org.ytm.app.collection

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.ytm.app.core.CardShelf
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.load
import uniffi.ytm_ffi.LibrarySnapshot
import uniffi.ytm_ffi.Target

private class LibraryViewModel(private val music: MusicRepository) : ViewModel() {
    private val mutable = MutableStateFlow<LoadState<LibrarySnapshot>>(LoadState.Loading)
    val state = mutable.asStateFlow()
    private var request: Job? = null

    init {
        viewModelScope.launch { music.accountRevision.collect { refresh() } }
    }

    fun refresh() {
        request?.cancel()
        mutable.value = LoadState.Loading
        request = viewModelScope.launch { mutable.value = load { music.client().library() } }
    }
}

@Composable
fun LibraryScreen(music: MusicRepository, onTarget: (Target) -> Unit) {
    val model = viewModel { LibraryViewModel(music) }
    val state by model.state.collectAsStateWithLifecycle()
    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
        item { ScreenHeading("Library") }
        when (val result = state) {
            LoadState.Loading -> item { LoadingRow() }
            is LoadState.Failed -> item { MessageRow(result.message, model::refresh) }
            is LoadState.Ready -> {
                val library = result.value
                val groups = listOf("Playlists" to library.playlists, "Albums" to library.albums,
                    "Artists" to library.artists, "Shows" to library.podcasts)
                val failures = listOf("playlists" to library.playlistsFailed, "albums" to library.albumsFailed,
                    "artists" to library.artistsFailed).filter { it.second }.map { it.first }
                groups.filter { it.second.isNotEmpty() }.forEach { (title, cards) ->
                    item { CardShelf(title, cards, onTarget) }
                }
                if (failures.isNotEmpty()) {
                    item { MessageRow("Could not load ${failures.joinToString()}.", model::refresh) }
                } else if (groups.all { it.second.isEmpty() }) {
                    item { MessageRow("Your saved music will appear here.") }
                }
            }
        }
    }
}
