package org.ytm.app.search

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import org.ytm.app.core.Motion
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import org.ytm.app.core.Artwork
import org.ytm.app.core.GlassChip
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.GlassButton
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.ytm.app.core.PillSegmentedControl
import org.ytm.app.core.LocalSongActions
import org.ytm.app.core.SectionHeader
import org.ytm.app.core.Shapes
import org.ytm.app.core.glassFill
import org.ytm.app.core.pressable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ytm.app.core.CardShelf
import org.ytm.app.core.chromePadding
import org.ytm.app.core.Dimens
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.LocalChromePadding
import org.ytm.app.core.LocalHideExplicit
import org.ytm.app.core.LocalTabReselect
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
    ALL("All"),
    /** A show's or film's soundtracks: asked for separately, when chosen. Next to All, so the pill is in view. */
    SOUNDTRACKS("Soundtracks"),
    /** Songs whose lyrics hold what was typed: asked for separately, when chosen. */
    LYRICS("By lyrics"),
    SONGS("Songs"), VIDEOS("Videos"), ALBUMS("Albums"), ARTISTS("Artists"),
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
    /** Search › Soundtracks for this query, once asked for. */
    val soundtracks: LoadState<uniffi.ytm_ffi.Soundtracks>? = null,
    /** Search › By lyrics for this query, once asked for. */
    val lyrics: LoadState<List<uniffi.ytm_ffi.LyricsHit>>? = null,
)

private class SearchViewModel(private val music: MusicRepository, private val history: SearchHistory) : ViewModel() {
    private val mutable = MutableStateFlow(SearchState())
    val state = mutable.asStateFlow()
    val recent = history.entries.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    /** Explore's Moods & genres, for Browse; loaded once. */
    val moods = MutableStateFlow<LoadState<List<uniffi.ytm_ffi.MoodGroup>>?>(null)
    val countries = MutableStateFlow<List<uniffi.ytm_ffi.Country>>(emptyList())
    val activeCountry = MutableStateFlow(java.util.Locale.getDefault().country.ifBlank { "US" })

    fun loadMoods() {
        if (moods.value is LoadState.Ready || moods.value == LoadState.Loading) return
        moods.value = LoadState.Loading
        viewModelScope.launch {
            val client = runCatching { music.client() }.getOrNull()
            if (client != null) {
                activeCountry.value = client.country()
                if (countries.value.isEmpty()) countries.value = client.countries()
            }
            moods.value = load { music.client().moods() }
        }
    }

    fun selectCountry(code: String?) {
        viewModelScope.launch {
            music.settings.country(code)
            val client = music.client()
            activeCountry.value = client.country()
            moods.value = LoadState.Loading
            moods.value = load { client.moods() }
        }
    }
    private var request: Job? = null

    init {
        viewModelScope.launch {
            music.browseRevision.drop(1).collect {
                runCatching { music.client() }.getOrNull()?.let { c ->
                    activeCountry.value = c.country()
                    if (countries.value.isEmpty()) countries.value = c.countries()
                }
                moods.value = null
                loadMoods()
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

    fun filter(filter: Filter) {
        mutable.update { it.copy(filter = filter) }
        if (filter == Filter.SOUNDTRACKS && mutable.value.soundtracks.let { it == null || it is LoadState.Failed }) loadSoundtracks()
        if (filter == Filter.LYRICS && mutable.value.lyrics.let { it == null || it is LoadState.Failed }) loadLyrics()
    }

    /** Songs with what was searched in their lyrics, the line each was found by when its lyrics were checked. */
    fun loadLyrics() {
        val query = mutable.value.query.trim()
        if (query.isEmpty()) return
        mutable.update { it.copy(lyrics = LoadState.Loading) }
        viewModelScope.launch {
            val found = load { music.client().searchLyrics(query) }
            mutable.update { if (it.query.trim() == query) it.copy(lyrics = found) else it }
        }
    }

    /** The soundtracks of what was searched: official albums (MusicBrainz, found on YouTube Music) and playlists. */
    fun loadSoundtracks() {
        val query = mutable.value.query.trim()
        if (query.isEmpty()) return
        mutable.update { it.copy(soundtracks = LoadState.Loading) }
        viewModelScope.launch {
            val found = load { music.client().soundtracks(query) }
            mutable.update { if (it.query.trim() == query) it.copy(soundtracks = found) else it }
        }
    }

    /** Where to search: all of YouTube Music, or only your library. Searches again if there are results. */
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
    aiSearchAction: (@Composable () -> Unit)? = null,
    singAction: (@Composable () -> Unit)? = null,
    headerAction: (@Composable () -> Unit)? = null,
    openBrowse: (BrowseDestination) -> Unit = {},
) {
    val context = LocalContext.current
    val model = viewModel { SearchViewModel(music, SearchHistory(context)) }
    val state by model.state.collectAsStateWithLifecycle()
    val recent by model.recent.collectAsStateWithLifecycle()
    val moods by model.moods.collectAsStateWithLifecycle()
    val countries by model.countries.collectAsStateWithLifecycle()
    val activeCountry by model.activeCountry.collectAsStateWithLifecycle()
    val profilesState by music.profiles.state.collectAsStateWithLifecycle()
    val isSpotify = profilesState.profiles.firstOrNull { it.id == profilesState.activeId }?.provider == org.ytm.app.core.ProfileProvider.SPOTIFY
    val prefs by music.settings.values.collectAsStateWithLifecycle(initialValue = null)
    val usingAutoCountry = prefs?.country == null
    val activeCountryName = remember(countries, activeCountry) {
        countries.firstOrNull { it.code.equals(activeCountry, ignoreCase = true) }?.name
    }
    var showRegionPicker by remember { mutableStateOf(false) }
    var onDeviceScope by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { model.loadMoods() }
    val keyboard = LocalSoftwareKeyboardController.current
    val glass = LocalGlass.current
    val focus = remember { FocusRequester() }
    // Offline, search looks through the songs on the phone instead of YouTube Music.
    val online by music.isOnline.collectAsStateWithLifecycle()
    val onPhone by music.songsOnPhone.collectAsStateWithLifecycle(initialValue = emptyList())
    val localMatches = remember(onPhone, state.query) { songsMatching(onPhone, state.query) }
    fun submit(text: String) {
        keyboard?.hide()
        if (online && !onDeviceScope) model.search(text)
    }
    val voice = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            ?.takeIf { it.isNotBlank() }?.let { spoken -> model.edit(spoken); submit(spoken) }
    }
    // The page opens on Browse; tapping the search box swaps Browse for recent searches and brings the keyboard up.
    var focused by remember { mutableStateOf(false) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val list = rememberLazyListState()
    val tabReselect = LocalTabReselect.current
    val currentResults by rememberUpdatedState(state.results)
    var headingHeightPx by remember { mutableFloatStateOf(0f) }
    var collapsePx by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(tabReselect, list) {
        tabReselect.collectLatest { route ->
            if (route == "search") {
                val scrolled = list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0 || collapsePx > 0f
                if (scrolled) {
                    collapsePx = 0f
                    list.animateScrollToItem(0)
                } else {
                    if (currentResults != null) model.backToQuery()
                    collapsePx = 0f
                    runCatching { focus.requestFocus() }
                    keyboard?.show()
                }
            }
        }
    }
    // Back from results returns to the search box; Back from the box puts Browse back.
    BackHandler(enabled = state.results != null) { model.backToQuery() }
    BackHandler(enabled = state.results == null && focused) { focusManager.clearFocus(); model.edit("") }

    val searching = focused || state.query.isNotBlank() || state.results != null
    LaunchedEffect(searching) { if (searching) collapsePx = 0f }
    val headerNestedScroll = remember(searching) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (searching || source != NestedScrollSource.UserInput || available.y >= 0f || headingHeightPx <= 0f) {
                    return Offset.Zero
                }
                val previous = collapsePx
                val next = (previous - available.y).coerceIn(0f, headingHeightPx)
                val consumed = previous - next
                collapsePx = next
                return Offset(0f, consumed)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (searching || source != NestedScrollSource.UserInput || available.y <= 0f || collapsePx <= 0f) {
                    return Offset.Zero
                }
                val previous = collapsePx
                val next = (previous - available.y).coerceIn(0f, headingHeightPx)
                val used = previous - next
                collapsePx = next
                return Offset(0f, used)
            }
        }
    }
    val chrome = LocalChromePadding.current
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val listPadding = remember(chrome, ime, density) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection) = 0.dp
            override fun calculateTopPadding() = 4.dp
            override fun calculateRightPadding(layoutDirection: LayoutDirection) = 0.dp
            override fun calculateBottomPadding(): Dp {
                val imeBottom = with(density) { ime.getBottom(this).toDp() }
                return searchListBottomPadding(chrome.calculateBottomPadding(), imeBottom)
            }
        }
    }
    val hideExplicit = LocalHideExplicit.current
    val readyResults = (state.results as? LoadState.Ready)?.value

    val showHeaderDivider by remember(list) {
        derivedStateOf { list.canScrollBackward || collapsePx > 2f }
    }
    Column(Modifier.fillMaxSize().imePadding().nestedScroll(headerNestedScroll)) {
        // Pinned Search header: large heading collapses 1:1 with scroll (exitUntilCollapsed), while query & filters stay pinned.
        Column(Modifier.fillMaxWidth().background(glass.page.copy(alpha = 0.96f)).padding(top = chrome.calculateTopPadding())) {
            AnimatedVisibility(visible = !searching) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clipToBounds()
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            val full = placeable.height
                            val collapsed = collapsePx.coerceIn(0f, full.toFloat()).roundToInt()
                            val shownHeight = (full - collapsed).coerceAtLeast(0)
                            layout(placeable.width, shownHeight) {
                                placeable.placeRelative(0, -collapsed)
                            }
                        }
                        .graphicsLayer {
                            val progress = if (headingHeightPx > 0f) (collapsePx / headingHeightPx).coerceIn(0f, 1f) else 0f
                            alpha = 1f - progress
                        },
                ) {
                    Box(Modifier.fillMaxWidth().onSizeChanged { if (it.height > 0) headingHeightPx = it.height.toFloat() }) {
                        ScreenHeading("Search", action = headerAction)
                    }
                }
            }
            TextField(
                value = state.query,
                onValueChange = model::edit,
                placeholder = { Text("Songs, artists, albums", maxLines = 1) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { model.edit(""); focus.requestFocus() }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear search")
                        }
                    } else {
                        Row {
                            singAction?.invoke()
                            aiSearchAction?.invoke()
                            // Android's speech recognizer fills in the box and submits the search.
                            IconButton(onClick = {
                                val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, if (isSpotify) "Search Spotify" else "Search music")
                                runCatching { voice.launch(intent) }
                            }) { Icon(Icons.Filled.Mic, contentDescription = "Search by voice") }
                        }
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
                modifier = Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = Dimens.gutter, top = 2.dp, bottom = 10.dp)
                    .border(1.dp, glass.hairlineStrong, CircleShape).focusRequester(focus)
                    .onFocusChanged { focused = it.isFocused },
            )
            if (online && searching) {
                val scopeLabels = listOf("All", "Library", "On device")
                val selectedIdx = when {
                    onDeviceScope -> 2
                    state.scope == SearchScope.LIBRARY -> 1
                    else -> 0
                }
                PillSegmentedControl(
                    scopeLabels,
                    selectedIdx,
                    Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = Dimens.gutter, bottom = 8.dp),
                ) { idx ->
                    when (idx) {
                        0 -> { onDeviceScope = false; model.scope(SearchScope.EVERYWHERE) }
                        1 -> { onDeviceScope = false; model.scope(SearchScope.LIBRARY) }
                        2 -> { onDeviceScope = true }
                    }
                }
            }
            if (online && !onDeviceScope && readyResults != null && readyResults.scope == SearchScope.EVERYWHERE) {
                val trackGroups = mapOf(
                    Filter.SONGS to readyResults.tracks, Filter.VIDEOS to readyResults.videos, Filter.EPISODES to readyResults.episodes,
                )
                val cardGroups = mapOf(
                    Filter.ALBUMS to readyResults.albums, Filter.ARTISTS to readyResults.artists, Filter.PLAYLISTS to readyResults.playlists,
                    Filter.COMMUNITY to readyResults.community, Filter.PODCASTS to readyResults.podcasts,
                )
                val available = Filter.entries.filter { kind ->
                    kind == Filter.ALL || kind == Filter.SOUNDTRACKS || kind == Filter.LYRICS ||
                        trackGroups[kind]?.visibleSongIndices(hideExplicit)?.isNotEmpty() == true || cardGroups[kind]?.isNotEmpty() == true
                }
                if (available.size > 2) LazyRow(
                    Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = Dimens.gutter, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(available) { kind ->
                        GlassChip(kind.title, state.filter == kind) { model.filter(kind) }
                    }
                }
            }
            if (showHeaderDivider) {
                HorizontalDivider(thickness = 1.dp, color = glass.hairline)
            }
        }

        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = listPadding,
        ) {
            if (!online) {
                offlineResults(state.query, onPhone, localMatches)
                return@LazyColumn
            }
            if (onDeviceScope) {
                when {
                    onPhone.isEmpty() -> item { MessageRow("No songs on this phone yet. Download some, or play them to the end, to search them here.") }
                    state.query.isBlank() -> onPhoneSongs(onPhone, "On this phone · ${onPhone.size}", radioOnTap = false)
                    localMatches.isEmpty() -> item { MessageRow("Nothing on this phone matches “${state.query.trim()}”.") }
                    else -> onPhoneSongs(localMatches)
                }
                return@LazyColumn
            }
            when (val results = state.results) {
                LoadState.Loading -> item { LoadingRow() }
                is LoadState.Failed -> {
                    item { MessageRow(results.message) { model.search() } }
                    // A weak connection: what's on the phone still plays.
                    if (localMatches.isNotEmpty()) onPhoneSongs(localMatches)
                }
                is LoadState.Ready -> if (results.value.scope == SearchScope.EVERYWHERE) results(results.value, state.filter, model, onTarget, state.soundtracks, state.lyrics)
                    else scopedResults(results.value, onTarget)
                null -> when (val suggestions = state.suggestions) {
                    LoadState.Loading -> item { LoadingRow() }
                    is LoadState.Failed -> item { MessageRow("Suggestions unavailable. You can still search.") }
                    is LoadState.Ready -> {
                        items(suggestions.value.terms) { term ->
                            QueryRow(term.text, Icons.Filled.Search, { submit(term.text) }) {
                                // Searches for the suggestion, like the row, so the suggestions give way to results.
                                IconButton(onClick = { submit(term.text) }) {
                                    Icon(Icons.AutoMirrored.Filled.CallMade, contentDescription = "Search “${term.text}”",
                                        Modifier.rotate(-90f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        if (suggestions.value.hits.isNotEmpty()) item {
                            CardShelf("Top suggestions", suggestions.value.hits, onTarget, radioOnTap = true)
                        }
                    }
                    null -> if (state.query.isBlank()) {
                        if (!focused) browse(
                            groups = moods,
                            isSpotify = isSpotify,
                            countryCode = activeCountry,
                            countryName = activeCountryName,
                            onOpenRegionPicker = { showRegionPicker = true },
                            open = openBrowse,
                            retry = { model.loadMoods() },
                        )
                        else if (recent.isEmpty()) item {
                            MessageRow("Search songs, artists, albums, playlists and podcasts. Your searches will show up here.")
                        } else {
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
                    }
                }
            }
        }
    }
    if (showRegionPicker) {
        RegionPickerSheet(
            countries = countries,
            activeCode = activeCountry,
            usingAuto = usingAutoCountry,
            onSelect = model::selectCountry,
            onDismiss = { showRegionPicker = false },
        )
    }
}

/**
 * Bottom content padding for the search list inside an [imePadding] container:
 * keeps clearing the floating chrome when the keyboard is closed or shorter than the chrome,
 * and leaves breathing room above the keyboard when it is open.
 */
internal fun searchListBottomPadding(chromeBottom: Dp, imeBottom: Dp, extra: Dp = 16.dp): Dp =
    (chromeBottom - imeBottom).coerceAtLeast(0.dp) + extra

/** Offline: the songs on the phone that match [query], or all of them while nothing is typed. */
private fun androidx.compose.foundation.lazy.LazyListScope.offlineResults(query: String, onPhone: List<Track>, matches: List<Track>) {
    item { MessageRow("You're offline. Search looks through the songs on this phone until you're back.") }
    when {
        onPhone.isEmpty() -> item { MessageRow("No songs on this phone yet. Download some, or play them to the end, and they'll play offline.") }
        query.isBlank() -> onPhoneSongs(onPhone, "Songs on this phone · ${onPhone.size}", radioOnTap = false)
        matches.isEmpty() -> item { MessageRow("Nothing on this phone matches “${query.trim()}”.") }
        else -> onPhoneSongs(matches)
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.onPhoneSongs(
    songs: List<Track>,
    title: String = "On this phone",
    radioOnTap: Boolean = true,
) {
    item { SectionTitle(title) }
    items(songs.size, key = { "phone-" + songs[it].id }) { TrackRow(songs, it, radioOnTap = radioOnTap) }
}

/**
 * The songs in [songs] that match [query]: every word typed appears in the title, artists or
 * album (a word can be the start of one, so "hone" doesn't match but "honey" does), best first.
 */
internal fun songsMatching(songs: List<Track>, query: String): List<Track> {
    fun words(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().split(" ").filter { it.isNotEmpty() }
    val q = words(query)
    if (q.isEmpty()) return emptyList()
    return songs.filter { song ->
        val hay = words(song.title + " " + song.artists.joinToString(" ") { it.name } + " " + song.album?.name.orEmpty())
        q.all { w -> hay.any { it.startsWith(w) } }
    }.sortedByDescending { relevance(query, it.title, it.artists.joinToString { a -> a.name }) }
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

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun androidx.compose.foundation.lazy.LazyListScope.results(
    found: SearchResults,
    filter: Filter,
    model: SearchViewModel,
    onTarget: (Target) -> Unit,
    soundtracks: LoadState<uniffi.ytm_ffi.Soundtracks>?,
    lyrics: LoadState<List<uniffi.ytm_ffi.LyricsHit>>?,
) {
    val tracks: Map<Filter, List<Track>> = mapOf(
        Filter.SONGS to found.tracks, Filter.VIDEOS to found.videos, Filter.EPISODES to found.episodes,
    )
    val cards: Map<Filter, List<Card>> = mapOf(
        Filter.ALBUMS to found.albums, Filter.ARTISTS to found.artists, Filter.PLAYLISTS to found.playlists,
        Filter.COMMUNITY to found.community, Filter.PODCASTS to found.podcasts,
    )
    if (filter == Filter.SOUNDTRACKS) {
        soundtrackResults(found.query, soundtracks, model, onTarget)
        return
    }
    if (filter == Filter.LYRICS) {
        lyricsResults(found.query, lyrics, model)
        return
    }
    // A few words typed: maybe a line of a song stuck in your head.
    if (filter == Filter.ALL && found.query.trim().split(Regex("\\s+")).size >= 4) item(key = "lyrics-hint") {
        LyricsHint { model.filter(Filter.LYRICS) }
    }
    // Under All, the kinds come in order of how well their best result matches what was typed,
    // so a search for a podcast's name leads with podcasts; ties keep the usual order.
    val usual = listOf(Filter.SONGS, Filter.ARTISTS, Filter.ALBUMS, Filter.VIDEOS, Filter.PLAYLISTS,
        Filter.COMMUNITY, Filter.PODCASTS, Filter.EPISODES)
    val best = usual.associateWith { kind ->
        val songScores = tracks[kind]?.take(3)?.map { relevance(found.query, it.title, it.artists.joinToString { a -> a.name }) }.orEmpty()
        val cardScores = cards[kind]?.take(3)?.map { relevance(found.query, it.title, it.subtitle) }.orEmpty()
        (songScores + cardScores).maxOrNull() ?: -1.0
    }
    val order = usual.sortedByDescending { best[it] ?: -1.0 }
    var any = false
    if (filter == Filter.ALL) topResult(found, tracks, cards, order.firstOrNull { (best[it] ?: -1.0) >= 0 }, onTarget)?.let { any = true }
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
                    shown.forEach { index ->
                        TrackRow(list, index, radioOnTap = kind == Filter.SONGS || list[index].musicVideo)
                    }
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

/** Search › Soundtracks: the official soundtrack albums, then playlists of the show's or film's songs. */
private fun androidx.compose.foundation.lazy.LazyListScope.soundtrackResults(
    query: String,
    state: LoadState<uniffi.ytm_ffi.Soundtracks>?,
    model: SearchViewModel,
    onTarget: (Target) -> Unit,
) {
    when (state) {
        null, LoadState.Loading -> item { LoadingRow() }
        is LoadState.Failed -> item { MessageRow(state.message) { model.loadSoundtracks() } }
        is LoadState.Ready -> {
            val found = state.value
            if (found.albums.isEmpty() && found.playlists.isEmpty()) {
                item { MessageRow("No soundtracks found for “$query”. Try the show's or film's full name.") }
                return
            }
            listOf("Official soundtracks" to found.albums, "Playlists" to found.playlists).forEach { (title, list) ->
                if (list.isEmpty()) return@forEach
                item { SectionTitle(title) }
                items(list.chunked(2)) { pair ->
                    Row(Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        pair.forEach { card -> GridCard(card, Modifier.weight(1f)) { onTarget(card.target) } }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** Search › By lyrics: the songs, those found by their lyrics first, each with the line it was found by. */
private fun androidx.compose.foundation.lazy.LazyListScope.lyricsResults(
    query: String,
    state: LoadState<List<uniffi.ytm_ffi.LyricsHit>>?,
    model: SearchViewModel,
) {
    when (state) {
        null, LoadState.Loading -> item { LoadingRow() }
        is LoadState.Failed -> item { MessageRow(state.message) { model.loadLyrics() } }
        is LoadState.Ready -> {
            val hits = state.value
            if (hits.isEmpty()) {
                item { MessageRow("No songs found with “$query” in them. Try a few more words of the line.") }
                return
            }
            val tracks = hits.map { it.track }
            if (hits.none { it.line != null }) item {
                Text("Couldn't find these words in any song's lyrics. These songs may still be it.",
                    Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.inkDim)
            }
            item(key = "lyrics-hits") {
                val hideExplicit = LocalHideExplicit.current
                androidx.compose.foundation.layout.Column {
                    tracks.visibleSongIndices(hideExplicit).forEach { index ->
                        TrackRow(tracks, index, radioOnTap = true)
                        hits[index].line?.let { line ->
                            Text("“$line”", Modifier.padding(start = Dimens.gutter + 64.dp, end = Dimens.gutter, bottom = 10.dp),
                                style = MaterialTheme.typography.bodyMedium.copy(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic),
                                color = LocalGlass.current.glow, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** Under All, for a query of a few words: a way to look for it in songs' lyrics. */
@Composable
private fun LyricsHint(open: () -> Unit) {
    val glass = LocalGlass.current
    Row(
        Modifier.padding(horizontal = Dimens.gutter, vertical = 6.dp).fillMaxWidth().glassFill(Shapes.small).clickable(onClick = open)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Filled.Lyrics, null, Modifier.size(20.dp), tint = glass.glow)
        Column(Modifier.weight(1f)) {
            Text("Stuck in your head?", style = MaterialTheme.typography.titleSmall, color = glass.ink)
            Text("Find songs with these words in their lyrics", style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
        }
    }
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
 * How well a result matches what was typed, 0..1: the share of the query's words in its
 * title (and, counting less, its subtitle), with exact and prefix matches on top.
 */
internal fun relevance(query: String, title: String, subtitle: String = ""): Double {
    fun words(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().split(" ").filter { it.isNotEmpty() }
    val q = words(query)
    if (q.isEmpty()) return 0.0
    val t = words(title)
    val joinedQ = q.joinToString(" ")
    val joinedT = t.joinToString(" ")
    if (joinedT == joinedQ) return 1.0
    if (joinedT.startsWith(joinedQ) || joinedQ.startsWith(joinedT) && t.isNotEmpty()) return 0.92
    val inTitle = q.count { it in t }.toDouble() / q.size
    val inSubtitle = q.count { it in words(subtitle) }.toDouble() / q.size
    return 0.8 * inTitle + 0.15 * inSubtitle
}

/**
 * The best match, shown large above everything else: the best-matching result of the
 * best-matching kind (a song, an artist, a podcast…). Returns null when nothing was found.
 */
private fun androidx.compose.foundation.lazy.LazyListScope.topResult(
    found: SearchResults,
    tracks: Map<Filter, List<Track>>,
    cards: Map<Filter, List<Card>>,
    kind: Filter?,
    onTarget: (Target) -> Unit,
): Unit? {
    kind ?: return null
    val song = tracks[kind]?.take(3)?.maxByOrNull { relevance(found.query, it.title, it.artists.joinToString { a -> a.name }) }
    val card = cards[kind]?.take(3)?.maxByOrNull { relevance(found.query, it.title, it.subtitle) }
    if (song == null && card == null) return null
    item(key = "top-result") {
        val glass = LocalGlass.current
        val actions = LocalSongActions.current
        val shown = song?.takeUnless { LocalHideExplicit.current && it.explicit }
        if (shown == null && card == null) return@item
        val round = shown == null && card?.round == true
        val thumbs = shown?.thumbs ?: card?.thumbs.orEmpty()
        val title = shown?.title ?: card?.title.orEmpty()
        val label = when (kind) {
            Filter.SONGS -> "Song"
            Filter.VIDEOS -> "Video"
            Filter.EPISODES -> "Episode"
            else -> ""
        }
        val subtitle = if (shown != null) "$label · " + shown.artists.joinToString { it.name } else card?.subtitle.orEmpty()
        val open = {
            when {
                shown == null -> card?.let { onTarget(it.target) }
                kind == Filter.SONGS || shown.musicVideo -> actions.tapRadio(shown)
                else -> actions.tap(listOf(shown), 0)
            }
        }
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
                    else GlassButton("Open", Icons.AutoMirrored.Filled.ArrowForward, Modifier.padding(top = 10.dp)) { open() }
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
    val where = "your library"
    if (found.tracks.isEmpty() && found.episodes.isEmpty() && found.scopedCards.isEmpty()) {
        item { MessageRow("Nothing in $where matches “${found.query}”.") }
        return
    }
    if (found.tracks.isNotEmpty()) {
        item { SectionHeader("Songs") }
        items(found.tracks.indices.toList()) { index -> TrackRow(found.tracks, index, radioOnTap = true) }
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
