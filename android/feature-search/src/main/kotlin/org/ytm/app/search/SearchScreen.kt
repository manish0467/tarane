package org.ytm.app.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ytm.app.core.CardShelf
import org.ytm.app.core.chromePadding
import org.ytm.app.core.Dimens
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.LocalHideExplicit
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.SectionTitle
import org.ytm.app.core.TrackRow
import org.ytm.app.core.load
import org.ytm.app.core.visibleSongIndices
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.SearchResults
import uniffi.ytm_ffi.SearchScope
import uniffi.ytm_ffi.Suggestions
import uniffi.ytm_ffi.Target
import uniffi.ytm_ffi.Track

/** What the results are narrowed to. ALL shows a few of each kind. */
private enum class Filter(val title: String) {
    ALL("All"), SONGS("Songs"), VIDEOS("Videos"), ALBUMS("Albums"), ARTISTS("Artists"),
    PLAYLISTS("Playlists"), COMMUNITY("Community"), PODCASTS("Podcasts"), EPISODES("Episodes"),
}

/** Rows of a kind shown under ALL before "Show all". */
private const val PREVIEW = 4

private data class SearchState(
    val query: String = "",
    val suggestions: LoadState<Suggestions>? = null,
    val results: LoadState<SearchResults>? = null,
    val filter: Filter = Filter.ALL,
)

private class SearchViewModel(private val music: MusicRepository, private val history: SearchHistory) : ViewModel() {
    private val mutable = MutableStateFlow(SearchState())
    val state = mutable.asStateFlow()
    val recent = history.entries.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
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
            delay(250)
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
        viewModelScope.launch { history.add(query) }
        request = viewModelScope.launch {
            val results = load { music.client().search(query, SearchScope.EVERYWHERE) }
            mutable.update { it.copy(results = results) }
        }
    }

    fun filter(filter: Filter) = mutable.update { it.copy(filter = filter) }

    /** From results back to typing, keeping the query. */
    fun backToQuery() = edit(mutable.value.query)

    fun forget(query: String) { viewModelScope.launch { history.remove(query) } }
    fun forgetAll() { viewModelScope.launch { history.clear() } }
}

@Composable
fun SearchScreen(music: MusicRepository, onTarget: (Target) -> Unit, recognize: () -> Unit) {
    val context = LocalContext.current
    val model = viewModel { SearchViewModel(music, SearchHistory(context)) }
    val state by model.state.collectAsStateWithLifecycle()
    val recent by model.recent.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    fun submit(text: String) {
        keyboard?.hide()
        model.search(text)
    }
    // Back from results returns to the search box rather than leaving the tab.
    BackHandler(enabled = state.results != null) { model.backToQuery() }
    // An empty search page is for typing: put the cursor in the box.
    LaunchedEffect(Unit) { if (state.query.isEmpty()) focus.requestFocus() }

    LazyColumn(contentPadding = chromePadding()) {
        item { ScreenHeading("Search") }
        item {
            TextField(
                value = state.query,
                onValueChange = model::edit,
                placeholder = { Text("Songs, artists, albums, podcasts") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    Row {
                        if (state.query.isNotEmpty()) IconButton(onClick = { model.edit(""); focus.requestFocus() }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear search")
                        }
                        IconButton(onClick = recognize) { Icon(Icons.Filled.Mic, contentDescription = "Recognize a song") }
                    }
                },
                singleLine = true,
                shape = CircleShape,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit(state.query) }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter).focusRequester(focus),
            )
        }
        when (val results = state.results) {
            LoadState.Loading -> item { LoadingRow() }
            is LoadState.Failed -> item { MessageRow(results.message) { model.search() } }
            is LoadState.Ready -> results(results.value, state.filter, model, onTarget)
            null -> when (val suggestions = state.suggestions) {
                LoadState.Loading -> item { LoadingRow() }
                is LoadState.Failed -> item { MessageRow("Suggestions unavailable. You can still search.") }
                is LoadState.Ready -> {
                    items(suggestions.value.terms) { term ->
                        QueryRow(term.text, Icons.Filled.Search, { submit(term.text) }) {
                            IconButton(onClick = { model.edit(term.text) }) {
                                Icon(Icons.AutoMirrored.Filled.CallMade, contentDescription = "Use “${term.text}”",
                                    Modifier.rotate(-90f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (suggestions.value.hits.isNotEmpty()) item {
                        CardShelf("Top suggestions", suggestions.value.hits, onTarget)
                    }
                }
                null -> if (state.query.isBlank()) {
                    if (recent.isEmpty()) item {
                        MessageRow("Search YouTube Music, or tap the microphone to recognize a song playing nearby.")
                    } else {
                        item {
                            Row(Modifier.fillMaxWidth().padding(end = Dimens.gap), verticalAlignment = Alignment.CenterVertically) {
                                SectionTitle("Recent searches")
                                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                                TextButton(onClick = model::forgetAll) { Text("Clear") }
                            }
                        }
                        items(recent) { query ->
                            QueryRow(query, Icons.Filled.History, { submit(query) }) {
                                IconButton(onClick = { model.forget(query) }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Remove “$query” from recent searches",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QueryRow(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, open: () -> Unit, end: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = open).padding(start = Dimens.gutter, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
    ) {
        Icon(icon, contentDescription = null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
        end()
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.results(
    found: SearchResults,
    filter: Filter,
    model: SearchViewModel,
    onTarget: (Target) -> Unit,
) {
    val tracks: Map<Filter, List<Track>> = mapOf(
        Filter.SONGS to found.tracks, Filter.VIDEOS to found.videos, Filter.EPISODES to found.episodes,
    )
    val cards: Map<Filter, List<Card>> = mapOf(
        Filter.ALBUMS to found.albums, Filter.ARTISTS to found.artists, Filter.PLAYLISTS to found.playlists,
        Filter.COMMUNITY to found.community, Filter.PODCASTS to found.podcasts,
    )
    item {
        // Only kinds that have results get a chip.
        val hideExplicit = LocalHideExplicit.current
        val available = Filter.entries.filter { kind ->
            kind == Filter.ALL || tracks[kind]?.visibleSongIndices(hideExplicit)?.isNotEmpty() == true || cards[kind]?.isNotEmpty() == true
        }
        if (available.size > 2) LazyRow(
            contentPadding = PaddingValues(horizontal = Dimens.gutter, vertical = Dimens.gapSmall),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(available) { kind ->
                FilterChip(selected = filter == kind, onClick = { model.filter(kind) }, label = { Text(kind.title) })
            }
        }
    }
    // Shown in this order under ALL: songs first, then what people usually look for next.
    val order = listOf(Filter.SONGS, Filter.ARTISTS, Filter.ALBUMS, Filter.VIDEOS, Filter.PLAYLISTS,
        Filter.COMMUNITY, Filter.PODCASTS, Filter.EPISODES)
    var any = false
    for (kind in order) {
        if (filter != Filter.ALL && filter != kind) continue
        tracks[kind]?.let { list ->
            if (list.isEmpty()) return@let
            any = true
            item { SectionTitle(kind.title) }
            item(key = "tracks-${kind.name}") {
                val hideExplicit = LocalHideExplicit.current
                val visible = list.visibleSongIndices(hideExplicit)
                val shown = if (filter == Filter.ALL) visible.take(PREVIEW) else visible
                androidx.compose.foundation.layout.Column {
                    shown.forEach { index -> TrackRow(list, index) }
                    if (filter == Filter.ALL && visible.size > PREVIEW) {
                        TextButton(onClick = { model.filter(kind) }, modifier = Modifier.padding(start = Dimens.gap)) {
                            Text("Show all ${kind.title.lowercase()}")
                        }
                    }
                }
            }
        }
        cards[kind]?.let { list ->
            if (list.isEmpty()) return@let
            any = true
            item { CardShelf(kind.title, list, onTarget) }
        }
    }
    if (!any) item { MessageRow("No results for “${found.query}”.") }
}
