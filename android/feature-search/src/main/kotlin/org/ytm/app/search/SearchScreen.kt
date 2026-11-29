package org.ytm.app.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ytm.app.core.CardShelf
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.SectionTitle
import org.ytm.app.core.LocalHideExplicit
import org.ytm.app.core.visibleSongIndices
import org.ytm.app.core.TrackRow
import org.ytm.app.core.load
import uniffi.ytm_ffi.SearchResults
import uniffi.ytm_ffi.SearchScope
import uniffi.ytm_ffi.Suggestions
import uniffi.ytm_ffi.Target

private data class SearchState(
    val query: String = "",
    val suggestions: LoadState<Suggestions>? = null,
    val results: LoadState<SearchResults>? = null,
)

private class SearchViewModel(private val music: MusicRepository) : ViewModel() {
    private val mutable = MutableStateFlow(SearchState())
    val state = mutable.asStateFlow()
    private var request: Job? = null

    init {
        viewModelScope.launch {
            music.browseRevision.drop(1).collect {
                val state = mutable.value
                if (state.results != null) search(state.query) else edit(state.query)
            }
        }
    }

    fun edit(text: String) {
        request?.cancel()
        mutable.value = SearchState(query = text)
        if (text.isBlank()) return
        request = viewModelScope.launch {
            delay(300)
            mutable.update { it.copy(suggestions = LoadState.Loading) }
            val suggestions = load { music.client().suggest(text.trim()) }
            mutable.update { it.copy(suggestions = suggestions) }
        }
    }

    fun search(text: String = mutable.value.query) {
        val query = text.trim()
        if (query.isEmpty()) return
        request?.cancel()
        mutable.value = SearchState(query, results = LoadState.Loading)
        request = viewModelScope.launch {
            val results = load { music.client().search(query, SearchScope.EVERYWHERE) }
            mutable.update { it.copy(results = results) }
        }
    }
}

@Composable
fun SearchScreen(music: MusicRepository, onTarget: (Target) -> Unit, recognize: () -> Unit) {
    val model = viewModel { SearchViewModel(music) }
    val hideExplicit = LocalHideExplicit.current
    val state by model.state.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    fun submit(text: String) {
        keyboard?.hide()
        model.search(text)
    }
    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(end = 16.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Box(Modifier.weight(1f)) { ScreenHeading("Search") }
                TextButton(recognize) { Text("Recognize") }
            }
        }
        item {
            OutlinedTextField(
                value = state.query,
                onValueChange = model::edit,
                label = { Text("Songs, artists or albums") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit(state.query) }),
                trailingIcon = { TextButton(onClick = { submit(state.query) }) { Text("Search") } },
            )
        }
        when (val results = state.results) {
            LoadState.Loading -> item { LoadingRow() }
            is LoadState.Failed -> item { MessageRow(results.message) { model.search() } }
            is LoadState.Ready -> {
                val found = results.value
                val trackGroups = listOf("Songs" to found.tracks, "Videos" to found.videos, "Episodes" to found.episodes)
                val cardGroups = listOf(
                    "Albums" to found.albums, "Artists" to found.artists, "Playlists" to found.playlists,
                    "Community playlists" to found.community, "Shows" to found.podcasts,
                )
                if (trackGroups.all { it.second.visibleSongIndices(hideExplicit).isEmpty() } && cardGroups.all { it.second.isEmpty() }) {
                    item { MessageRow("No results for “${found.query}”.") }
                }
                trackGroups.filter { it.second.visibleSongIndices(hideExplicit).isNotEmpty() }.forEach { (title, tracks) ->
                    item { SectionTitle(title) }
                    items(tracks.visibleSongIndices(hideExplicit)) { index -> TrackRow(tracks, index) }
                }
                cardGroups.filter { it.second.isNotEmpty() }.forEach { (title, cards) ->
                    item { CardShelf(title, cards, onTarget) }
                }
            }
            null -> when (val suggestions = state.suggestions) {
                LoadState.Loading -> item { LoadingRow() }
                is LoadState.Failed -> item { MessageRow("Suggestions unavailable. You can still search.") }
                is LoadState.Ready -> {
                    items(suggestions.value.terms) { term ->
                        TextButton(onClick = { submit(term.text) }, modifier = Modifier.padding(horizontal = 12.dp)) {
                            Text(term.text)
                        }
                    }
                    if (suggestions.value.hits.isNotEmpty()) item {
                        CardShelf("Top suggestions", suggestions.value.hits, onTarget)
                    } else if (suggestions.value.terms.isEmpty()) item {
                        MessageRow("No suggestions. Search to see more results.")
                    }
                }
                null -> if (state.query.isBlank()) item { MessageRow("Search YouTube Music.") }
            }
        }
    }
}
