package org.ytm.app.collection

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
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
import org.ytm.app.core.chromePadding
import org.ytm.app.core.load
import uniffi.ytm_ffi.LibrarySnapshot
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.Target

private class LibraryViewModel(private val music: MusicRepository) : ViewModel() {
    private val mutable = MutableStateFlow<LoadState<LibrarySnapshot>>(LoadState.Loading)
    val state = mutable.asStateFlow()
    private var request: Job? = null

    init {
        viewModelScope.launch { music.libraryRevision.collect { refresh() } }
    }

    fun refresh() {
        request?.cancel()
        mutable.value = LoadState.Loading
        request = viewModelScope.launch { mutable.value = load { music.client().library() } }
    }
}

@Composable
fun LibraryScreen(
    music: MusicRepository,
    onTarget: (Target) -> Unit,
    openDownloads: () -> Unit,
    openTransfer: () -> Unit,
    headerAction: (@Composable () -> Unit)? = null,
) {
    val model = viewModel { LibraryViewModel(music) }
    val state by model.state.collectAsStateWithLifecycle()
    val account by music.accountRevision.collectAsStateWithLifecycle()
    var creating by remember(account) { mutableStateOf(false) }
    var selected by remember(account) { mutableStateOf<Card?>(null) }
    if (creating) PlaylistManagementDialog(music, null) { creating = false }
    selected?.let { card -> PlaylistManagementDialog(music, card) { selected = null } }
    LazyColumn(contentPadding = chromePadding()) {
        item { ScreenHeading("Library", action = headerAction) }
        item { TextButton(onClick = openDownloads) { Text("Downloads") } }
        item { TextButton(onClick = openTransfer) { Text("Spotify transfer") } }
        when (val result = state) {
            LoadState.Loading -> item { LoadingRow() }
            is LoadState.Failed -> item { MessageRow(result.message, model::refresh) }
            is LoadState.Ready -> {
                val library = result.value
                item { TextButton(onClick = { creating = true }) { Text("Create playlist") } }
                val groups = listOf("Playlists" to library.playlists, "Albums" to library.albums,
                    "Artists" to library.artists, "Shows" to library.podcasts)
                val failures = listOf("playlists" to library.playlistsFailed, "albums" to library.albumsFailed,
                    "artists" to library.artistsFailed).filter { it.second }.map { it.first }
                groups.filter { it.second.isNotEmpty() }.forEach { (title, cards) ->
                    item {
                        CardShelf(title, cards, onTarget, onManage = if (title == "Playlists") {
                            { selected = it }
                        } else null)
                    }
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
