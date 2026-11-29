package org.ytm.app.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import org.ytm.app.core.Artwork
import org.ytm.app.core.GlassChip
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.PillSegmentedControl
import org.ytm.app.core.LocalSongActions
import org.ytm.app.core.SectionHeader
import org.ytm.app.core.Shapes
import org.ytm.app.core.pressable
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
import androidx.compose.material.icons.filled.GraphicEq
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
    val scope: SearchScope = SearchScope.EVERYWHERE,
)

private class SearchViewModel(private val music: MusicRepository, private val history: SearchHistory) : ViewModel() {
    private val mutable = MutableStateFlow(SearchState())
    val state = mutable.asStateFlow()
    val recent = history.entries.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    /** Explore's Moods & genres, for Browse; loaded once. */
    val moods = MutableStateFlow<LoadState<List<uniffi.ytm_ffi.MoodGroup>>?>(null)

    fun loadMoods() {
        if (moods.value is LoadState.Ready || moods.value == LoadState.Loading) return
        moods.value = LoadState.Loading
        viewModelScope.launch { moods.value = load { music.client().moods() } }
    }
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
        mutable.value = SearchState(query = text, scope = mutable.value.scope)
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
        val scope = mutable.value.scope
        mutable.value = SearchState(query, results = LoadState.Loading, scope = scope)
        viewModelScope.launch { history.add(query) }
        request = viewModelScope.launch {
            val results = load { music.client().search(query, scope) }
            mutable.update { it.copy(results = results) }
        }
    }

    fun filter(filter: Filter) = mutable.update { it.copy(filter = filter) }

    /** Where to search: all of YouTube Music, or only your library or uploads. Searches again if there are results. */
    fun scope(scope: SearchScope) {
        if (scope == mutable.value.scope) return
        val searched = mutable.value.results != null
        mutable.update { it.copy(scope = scope, filter = Filter.ALL) }
        if (searched) search()
    }

    /** From results back to typing, keeping the query. */
    fun backToQuery() = edit(mutable.value.query)

    fun forget(query: String) { viewModelScope.launch { history.remove(query) } }
    fun forgetAll() { viewModelScope.launch { history.clear() } }
}

@Composable
fun SearchScreen(
    music: MusicRepository,
    onTarget: (Target) -> Unit,
    recognize: () -> Unit,
    openBrowse: (BrowseDestination) -> Unit = {},
) {
    val context = LocalContext.current
    val model = viewModel { SearchViewModel(music, SearchHistory(context)) }
    val state by model.state.collectAsStateWithLifecycle()
    val recent by model.recent.collectAsStateWithLifecycle()
    val moods by model.moods.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.loadMoods() }
    val keyboard = LocalSoftwareKeyboardController.current
    val glass = LocalGlass.current
    val focus = remember { FocusRequester() }
    fun submit(text: String) {
        keyboard?.hide()
        model.search(text)
    }
    val voice = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            ?.takeIf { it.isNotBlank() }?.let { spoken -> model.edit(spoken); submit(spoken) }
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
                placeholder = { Text("Songs, artists, albums", maxLines = 1) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    Row {
                        if (state.query.isNotEmpty()) IconButton(onClick = { model.edit(""); focus.requestFocus() }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear search")
                        }
                        // Speak the search; Android's own speech recognizer fills in the box and searches.
                        IconButton(onClick = {
                            val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Search YouTube Music")
                            runCatching { voice.launch(intent) }
                        }) { Icon(Icons.Filled.Mic, contentDescription = "Search by voice") }
                        IconButton(onClick = recognize) { Icon(Icons.Filled.GraphicEq, contentDescription = "Recognize a song playing nearby") }
                    }
                },
                singleLine = true,
                shape = CircleShape,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = glass.fillStrong,
                    unfocusedContainerColor = glass.fill,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = glass.glow,
                    focusedLeadingIconColor = glass.ink,
                    unfocusedLeadingIconColor = glass.inkDim,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit(state.query) }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter)
                    .border(1.dp, glass.hairlineStrong, CircleShape).focusRequester(focus),
            )
        }
        item {
            val scopes = listOf(SearchScope.EVERYWHERE to "All", SearchScope.LIBRARY to "Library", SearchScope.UPLOADS to "Uploads")
            PillSegmentedControl(scopes.map { it.second }, scopes.indexOfFirst { it.first == state.scope },
                Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = Dimens.gutter, top = 12.dp)) { model.scope(scopes[it].first) }
        }
        when (val results = state.results) {
            LoadState.Loading -> item { LoadingRow() }
            is LoadState.Failed -> item { MessageRow(results.message) { model.search() } }
            is LoadState.Ready -> if (results.value.scope == SearchScope.EVERYWHERE) results(results.value, state.filter, model, onTarget)
                else scopedResults(results.value, onTarget)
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
                    if (recent.isNotEmpty()) {
                        item {
                            Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = Dimens.gap, top = 18.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("Recent searches", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = glass.ink)
                                TextButton(onClick = model::forgetAll) { Text("Clear") }
                            }
                        }
                        items(recent.take(6)) { query ->
                            QueryRow(query, Icons.Filled.History, { submit(query) }) {
                                IconButton(onClick = { model.forget(query) }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Remove “$query” from recent searches",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    browse(moods, openBrowse) { model.loadMoods() }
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
                GlassChip(kind.title, filter == kind) { model.filter(kind) }
            }
        }
    }
    // Shown in this order under ALL: songs first, then what people usually look for next.
    val order = listOf(Filter.SONGS, Filter.ARTISTS, Filter.ALBUMS, Filter.VIDEOS, Filter.PLAYLISTS,
        Filter.COMMUNITY, Filter.PODCASTS, Filter.EPISODES)
    var any = false
    if (filter == Filter.ALL) topResult(found, onTarget)?.let { any = true }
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
            if (filter == kind) {
                // Narrowed to one kind: a grid, which shows more at once than a sideways shelf.
                items(list.chunked(2)) { pair ->
                    Row(Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        pair.forEach { card -> GridCard(card, Modifier.weight(1f)) { onTarget(card.target) } }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            } else item { CardShelf(kind.title, list, onTarget) }
        }
    }
    if (!any) item { MessageRow("No results for “${found.query}”.") }
}

/** A card in the filtered grid: the cover filling the column, the title under it. */
@Composable
private fun GridCard(card: Card, modifier: Modifier, open: () -> Unit) {
    val glass = LocalGlass.current
    Column(modifier.pressable(onClick = open), horizontalAlignment = if (card.round) Alignment.CenterHorizontally else Alignment.Start) {
        Artwork(card.thumbs, Modifier.fillMaxWidth().aspectRatio(1f), round = card.round, shape = if (card.round) CircleShape else Shapes.card)
        Text(card.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
            color = glass.ink, modifier = Modifier.padding(top = 8.dp))
        if (card.subtitle.isNotBlank()) Text(card.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
    }
}

/**
 * The best match, shown large above everything else: the first song if there is one,
 * else the first artist or album. Returns null when nothing was found.
 */
private fun androidx.compose.foundation.lazy.LazyListScope.topResult(found: SearchResults, onTarget: (Target) -> Unit): Unit? {
    val song = found.tracks.firstOrNull()
    val card = found.artists.firstOrNull() ?: found.albums.firstOrNull()
    if (song == null && card == null) return null
    item {
        val glass = LocalGlass.current
        val actions = LocalSongActions.current
        val shown = song?.takeUnless { LocalHideExplicit.current && it.explicit }
        val round = shown == null && card?.round == true
        val thumbs = shown?.thumbs ?: card?.thumbs ?: return@item
        val title = shown?.title ?: card?.title.orEmpty()
        val subtitle = if (shown != null) "Song · " + shown.artists.joinToString { it.name } else card?.subtitle.orEmpty()
        val open = { if (shown != null) actions.play(listOf(shown), 0) else card?.let { onTarget(it.target) } }
        Column(Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp)) {
            SectionHeaderInline("Top result")
            Row(
                Modifier.fillMaxWidth().clip(Shapes.card).background(glass.fill)
                    .border(1.dp, glass.hairline, Shapes.card)
                    .pressable { open() }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Artwork(thumbs, Modifier.size(84.dp), round = round, shape = if (round) CircleShape else Shapes.art)
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, color = glass.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = glass.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (shown != null) GlowButton("Play", Icons.Filled.PlayArrow, Modifier.padding(top = 10.dp)) { open() }
                }
            }
        }
    }
    return Unit
}

@Composable
private fun SectionHeaderInline(title: String) {
    Text(title, style = MaterialTheme.typography.titleLarge, color = LocalGlass.current.ink, modifier = Modifier.padding(top = 14.dp, bottom = 12.dp))
}

/** What a search of your library or uploads found: the songs, then the pages it can open. */
private fun androidx.compose.foundation.lazy.LazyListScope.scopedResults(found: SearchResults, onTarget: (Target) -> Unit) {
    val where = if (found.scope == SearchScope.LIBRARY) "your library" else "your uploads"
    if (found.tracks.isEmpty() && found.episodes.isEmpty() && found.scopedCards.isEmpty()) {
        item { MessageRow("Nothing in $where matches “${found.query}”.") }
        return
    }
    if (found.tracks.isNotEmpty()) {
        item { SectionHeader("Songs") }
        items(found.tracks.indices.toList()) { index -> TrackRow(found.tracks, index) }
    }
    if (found.episodes.isNotEmpty()) {
        item { SectionHeader("Episodes") }
        items(found.episodes.indices.toList()) { index -> TrackRow(found.episodes, index) }
    }
    if (found.scopedCards.isNotEmpty()) {
        item { SectionHeader("Albums, artists and playlists") }
        items(found.scopedCards.chunked(2)) { pair ->
            Row(Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                pair.forEach { card -> GridCard(card, Modifier.weight(1f)) { onTarget(card.target) } }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}
