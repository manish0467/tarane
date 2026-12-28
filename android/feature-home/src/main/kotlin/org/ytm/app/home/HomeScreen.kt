package org.ytm.app.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import org.ytm.app.core.Dimens
import org.ytm.app.core.LocalChromePadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.padding
import org.ytm.app.core.GlassChip
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.LocalFeedback
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.LocalTabReselect
import org.ytm.app.core.QuickPicksGrid
import org.ytm.app.core.SkeletonRows
import org.ytm.app.core.SkeletonShelf
import org.ytm.app.core.grain
import org.ytm.app.core.pressable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.ytm.app.core.CardShelf
import org.ytm.app.core.chromePadding
import org.ytm.app.core.LoadMoreWhenNearEnd
import androidx.compose.foundation.lazy.rememberLazyListState
import org.ytm.app.core.LoadState
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.LocalHideExplicit
import org.ytm.app.core.visibleSongIndices
import org.ytm.app.core.DaylistBuilder
import org.ytm.app.core.DaylistMix
import org.ytm.app.core.LocalNowPlayingColors
import org.ytm.app.core.Shapes
import org.ytm.app.core.glassFill
import org.ytm.app.core.load
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.WbTwilight
import uniffi.ytm_ffi.HomePage
import uniffi.ytm_ffi.ShelfKind
import uniffi.ytm_ffi.Target

private data class HomeState(
    val content: LoadState<HomePage> = LoadState.Loading,
    val paging: Boolean = false,
    val pageError: String? = null,
)

private class HomeViewModel(private val music: MusicRepository) : ViewModel() {
    private val mutable = MutableStateFlow(HomeState())
    val state = mutable.asStateFlow()
    private var request: Job? = null
    private var filter: String? = null
    /** Recently played songs for "Jump back in"; empty when signed out or unavailable. */
    val recent = MutableStateFlow<List<uniffi.ytm_ffi.Track>>(emptyList())
    /** "On this day": earlier days' listening from this phone's play log, offline too. */
    val memories = MutableStateFlow<List<org.ytm.app.core.Memory>>(emptyList())
    /** Private on-device Daylist grouped by time of day & weekday/weekend. */
    val daylist = MutableStateFlow<DaylistMix?>(null)
    /** Top 9 most-replayed songs for the 3x3 Speed dial grid at the top of Home. */
    val speedDial = MutableStateFlow<List<uniffi.ytm_ffi.Track>>(emptyList())

    init {
        viewModelScope.launch {
            music.browseRevision.collect { refresh(null) }
        }
    }

    fun refresh(params: String? = filter) {
        filter = params
        request?.cancel()
        mutable.value = HomeState()
        request = viewModelScope.launch {
            mutable.value = HomeState(content = load { music.client().home(params) })
        }
        // Only on the unfiltered feed: a mood chip asks for that mood, not for what you played.
        if (params == null) viewModelScope.launch {
            memories.value = (load { org.ytm.app.core.OnThisDay.load(music.plays) } as? LoadState.Ready)?.value.orEmpty()
        }
        if (params == null) viewModelScope.launch {
            val allPlays = runCatching { music.plays.observeSince(0L).first() }.getOrDefault(emptyList())
            daylist.value = DaylistBuilder.build(allPlays)
        } else daylist.value = null
        if (params == null) viewModelScope.launch {
            val ranked = (load { org.ytm.app.core.SmartOffline.current(music) } as? LoadState.Ready)?.value.orEmpty()
            speedDial.value = ranked.map { it.track }.distinctBy { it.id }.take(9)
        } else speedDial.value = emptyList()
        if (params == null) viewModelScope.launch {
            recent.value = (load { music.client().history() } as? LoadState.Ready)?.value
                .orEmpty().distinctBy { it.id }.take(12)
        } else recent.value = emptyList()
    }

    fun more() {
        val state = mutable.value
        val page = (state.content as? LoadState.Ready)?.value ?: return
        val token = page.continuation ?: return
        if (state.paging) return
        mutable.value = state.copy(paging = true, pageError = null)
        request = viewModelScope.launch {
            when (val next = load { music.client().homeMore(token) }) {
                is LoadState.Ready -> mutable.value = HomeState(
                    LoadState.Ready(page.copy(
                        shelves = page.shelves + next.value.shelves,
                        continuation = next.value.continuation.takeUnless { it == token },
                    )),
                )
                is LoadState.Failed -> mutable.value = state.copy(pageError = next.message)
                LoadState.Loading -> Unit
            }
        }
    }
}

/** "Good morning" and so on, by the phone's clock. */
private fun greeting(): String = when (java.time.LocalTime.now().hour) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    in 17..21 -> "Good evening"
    else -> "Good night"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    music: MusicRepository,
    onTarget: (Target) -> Unit,
    openOfflineMix: () -> Unit = {},
    openHistory: (() -> Unit)? = null,
    headerAction: (@Composable () -> Unit)? = null,
    /** A card under the heading, such as the offer to sign in; it hides itself when it has nothing to say. */
    topCard: (@Composable () -> Unit)? = null,
) {
    val model = viewModel { HomeViewModel(music) }
    val hideExplicit = LocalHideExplicit.current
    val state by model.state.collectAsStateWithLifecycle()
    val glass = LocalGlass.current
    val feedback = LocalFeedback.current
    val tabReselect = LocalTabReselect.current
    val list = rememberLazyListState()
    androidx.compose.runtime.LaunchedEffect(tabReselect, list) {
        tabReselect.collectLatest { route ->
            if (route == "home") list.animateScrollToItem(0)
        }
    }
    fun hideSection(title: String) {
        music.homeLayout.hide(title)
        feedback.show("Hidden “$title”", "Undo") { music.homeLayout.restore(title) }
    }
    val loaded = (state.content as? LoadState.Ready)?.value
    val recent by model.recent.collectAsStateWithLifecycle()
    val memories by model.memories.collectAsStateWithLifecycle()
    val daylist by model.daylist.collectAsStateWithLifecycle()
    val nowColors = LocalNowPlayingColors.current
    val speedDialLocal by model.speedDial.collectAsStateWithLifecycle()
    val pins by music.homeLayout.pins.collectAsStateWithLifecycle()
    val hidden by music.homeLayout.hidden.collectAsStateWithLifecycle()
    val pinnedSongs = pins.mapNotNull { (it.target as? Target.Song)?.track?.id }.toSet()
    val recents = recent.filterNot { it.id in pinnedSongs }
    val pull = rememberPullToRefreshState()
    // Offline (or when Home can't load), the songs on the phone come first: a mix to play, and the songs.
    val online by music.isOnline.collectAsStateWithLifecycle()
    val onPhone by music.songsOnPhone.collectAsStateWithLifecycle(initialValue = emptyList())
    val offline = !online || state.content is LoadState.Failed
    // Back online: Home tries again by itself.
    androidx.compose.runtime.LaunchedEffect(online) { if (online && state.content is LoadState.Failed) model.refresh() }
    val top = LocalChromePadding.current.calculateTopPadding()
    LoadMoreWhenNearEnd(list, enabled = loaded?.continuation != null && !state.paging && state.pageError == null, load = model::more)
    Box(Modifier.fillMaxSize()) {
        // Multi-color dynamic mesh hero backdrop reusing ArtAccent.mesh(bitmap), fading cleanly into the page.
        Box(
            Modifier.fillMaxWidth().height(480.dp)
                .graphicsLayer {
                    val first = list.firstVisibleItemIndex == 0
                    translationY = if (first) -list.firstVisibleItemScrollOffset.toFloat() else -size.height
                }
                // Drawn offscreen so the fade below can cut the glow's alpha, not paint over it.
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    val mesh = nowColors?.mesh
                    val a1 = if (glass.dark) 0.30f else 0.20f
                    val a2 = if (glass.dark) 0.20f else 0.13f
                    val c0 = mesh?.getOrNull(0) ?: glass.glow
                    val c1 = mesh?.getOrNull(1) ?: glass.glow
                    val c2 = mesh?.getOrNull(2) ?: glass.glow
                    val c3 = mesh?.getOrNull(3) ?: glass.glow
                    drawRect(Brush.radialGradient(
                        listOf(c0.copy(alpha = a1), Color.Transparent),
                        center = Offset(size.width * 0.12f, 0f), radius = size.width * 0.85f,
                    ))
                    drawRect(Brush.radialGradient(
                        listOf(c1.copy(alpha = a2), Color.Transparent),
                        center = Offset(size.width * 0.90f, size.height * 0.14f), radius = size.width * 0.68f,
                    ))
                    if (mesh != null && mesh.size >= 4) {
                        drawRect(Brush.radialGradient(
                            listOf(c2.copy(alpha = a2 * 0.7f), Color.Transparent),
                            center = Offset(size.width * 0.30f, size.height * 0.42f), radius = size.width * 0.65f,
                        ))
                        drawRect(Brush.radialGradient(
                            listOf(c3.copy(alpha = a2 * 0.6f), Color.Transparent),
                            center = Offset(size.width * 0.82f, size.height * 0.48f), radius = size.width * 0.60f,
                        ))
                    }
                    // Fade to nothing well before the box ends, so the glow never shows an edge.
                    drawRect(Brush.verticalGradient(0f to Color.Black, 0.55f to Color.Black, 1f to Color.Transparent),
                        blendMode = BlendMode.DstIn)
                }
                .grain(0.12f),
        )
        PullToRefreshBox(
            isRefreshing = state.content == LoadState.Loading,
            onRefresh = { model.refresh() },
            state = pull,
            indicator = {
                PullToRefreshDefaults.Indicator(pull, state.content == LoadState.Loading,
                    Modifier.align(Alignment.TopCenter).padding(top = top))
            },
        ) {
        LazyColumn(state = list, contentPadding = chromePadding()) {
            item { ScreenHeading(greeting(), action = headerAction) }
            topCard?.let { card -> item(key = "top-card") { card() } }
            val chips = loaded?.chips.orEmpty()
            if (chips.isNotEmpty()) item(key = "mood-filters") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = Dimens.gutter, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(chips) { chip ->
                        GlassChip(chip.title, chip.selected) { model.refresh(chip.params) }
                    }
                }
            }
            daylist?.takeIf { it.tracks.isNotEmpty() && "Daylist" !in hidden }?.let { mix ->
                item(key = "daylist-card") {
                    val actions = org.ytm.app.core.LocalSongActions.current
                    Row(
                        Modifier.padding(horizontal = Dimens.gutter, vertical = 6.dp)
                            .fillMaxWidth()
                            .glassFill(Shapes.card)
                            .clickable { actions.play(mix.tracks, 0) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        androidx.compose.material3.Icon(
                            Icons.Filled.WbTwilight,
                            null,
                            tint = glass.glow,
                            modifier = Modifier.size(28.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(mix.title, style = MaterialTheme.typography.titleMedium, color = glass.ink)
                            Text(mix.subtitle, style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                        }
                        org.ytm.app.core.GlassIconButton(Icons.Filled.PlayArrow, "Play Daylist", size = 38.dp) {
                            actions.play(mix.tracks, 0)
                        }
                    }
                }
            }
            if (memories.isNotEmpty() && "Listening memories" !in hidden) item(key = "on-this-day") {
                OnThisDayCard(memories) { hideSection("Listening memories") }
            }
            if (offline && onPhone.isNotEmpty()) {
                item { OfflineMixCard(onPhone, online, openOfflineMix) }
                item { QuickPicksGrid("On this phone", onPhone.take(24)) }
            }
            val speedDialTracks = (if (speedDialLocal.size >= 3) speedDialLocal else recents)
                .distinctBy { it.title.trim().lowercase() to it.artists.firstOrNull()?.name?.trim()?.lowercase().orEmpty() }
                .take(9)
            if (speedDialTracks.size >= 3 && "Speed dial" !in hidden) item(key = "speed-dial") {
                SpeedDialGrid(speedDialTracks) { hideSection("Speed dial") }
            }
            if ((pins.isNotEmpty() || recents.isNotEmpty()) && "Jump back in" !in hidden) item(key = "jump-back-in") {
                Column(Modifier.fillMaxWidth()) {
                    HomeSectionHeader("Jump back in", { hideSection("Jump back in") }, openHistory)
                    if (pins.isNotEmpty()) {
                        CardShelf("Pinned", pins, onTarget, header = {})
                    }
                    if (pins.isNotEmpty() && recents.isNotEmpty()) {
                        Spacer(Modifier.height(14.dp))
                    }
                    if (recents.isNotEmpty()) {
                        QuickPicksGrid("Recent", recents, rows = 2, header = {})
                    }
                }
            }
            when (val result = state.content) {
                LoadState.Loading -> item { Column { SkeletonRows(4); SkeletonShelf(); SkeletonShelf() } }
                is LoadState.Failed -> item {
                    if (onPhone.isEmpty()) MessageRow(result.message) { model.refresh() }
                    else MessageRow(if (online) "The rest of Home couldn't load. ${result.message}"
                        else "The rest of Home comes back when you're online.") { model.refresh() }
                }
                is LoadState.Ready -> {
                    val page = result.value
                    if (page.shelves.isEmpty()) item { MessageRow("No music to show here yet.") }
                    page.shelves.forEach { shelf ->
                        if (shelf.title in hidden) return@forEach
                        when (val kind = shelf.kind) {
                            is ShelfKind.Cards -> if (kind.cards.isNotEmpty()) item {
                                CardShelf(shelf.title, kind.cards, onTarget, header = {
                                    HomeSectionHeader(shelf.title, { hideSection(shelf.title) })
                                })
                            }
                            is ShelfKind.Songs -> if (kind.tracks.visibleSongIndices(hideExplicit).isNotEmpty()) item {
                                QuickPicksGrid(shelf.title, kind.tracks, header = {
                                    HomeSectionHeader(shelf.title, { hideSection(shelf.title) })
                                })
                            }
                        }
                    }
                    if (state.paging) item { SkeletonShelf() }
                    else if (state.pageError != null) item { MessageRow(state.pageError.orEmpty(), model::more) }
                }
            }
        }
        }
    }
}

@Composable
private fun HomeSectionHeader(title: String, hide: () -> Unit, history: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = Dimens.gutter - 6.dp, top = 20.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1)
        if (history != null) GlassChip("History", selected = false, onClick = history)
        HomeSectionMenu(hide)
    }
}

@Composable
internal fun HomeSectionMenu(hide: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        GlassIconButton(Icons.Filled.MoreHoriz, "Section options", size = 36.dp) { menu = true }
        DropdownMenu(menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Hide from Home") }, onClick = { menu = false; hide() })
        }
    }
}

/**
 * The offline mix: every song on the phone (downloads, and songs the song cache holds whole) as
 * one playlist to play or shuffle, with four of its covers.
 */
@Composable
private fun OfflineMixCard(songs: List<uniffi.ytm_ffi.Track>, online: Boolean, open: () -> Unit) {
    val glass = LocalGlass.current
    val actions = org.ytm.app.core.LocalSongActions.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 8.dp)
            .clip(org.ytm.app.core.Shapes.card)
            .background(Brush.linearGradient(listOf(glass.glow.copy(alpha = 0.32f), glass.glow.copy(alpha = 0.06f))))
            .pressable(onClick = open).padding(16.dp),
    ) {
        androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
            // Four covers in a square, like a mix's artwork.
            Column(Modifier.size(72.dp).clip(org.ytm.app.core.Shapes.art)) {
                val covers = songs.map { it.thumbs }.filter { it.isNotEmpty() }.distinctBy { it.first().url }.take(4)
                if (covers.size < 4) org.ytm.app.core.Artwork(covers.firstOrNull().orEmpty(), Modifier.fillMaxSize(),
                    shape = androidx.compose.ui.graphics.RectangleShape)
                else covers.chunked(2).forEach { row ->
                    androidx.compose.foundation.layout.Row(Modifier.weight(1f)) {
                        row.forEach { org.ytm.app.core.Artwork(it, Modifier.weight(1f).fillMaxSize(), shape = androidx.compose.ui.graphics.RectangleShape) }
                    }
                }
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text("Offline mix", style = androidx.compose.material3.MaterialTheme.typography.titleLarge, color = glass.ink)
                Text(
                    "${songs.size} song${if (songs.size == 1) "" else "s"} on this phone" +
                        if (online) " · Home couldn't load" else " · plays without a connection",
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = glass.inkDim,
                )
            }
        }
        androidx.compose.foundation.layout.Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            org.ytm.app.core.PlayButton(songs, 0)
            org.ytm.app.core.GlassButton("Shuffle", Icons.Filled.Shuffle) { actions.playShuffled(songs) }
        }
    }
}

/** 3×3 cover-art grid of the user's most-replayed songs for instant one-tap playback. */
@Composable
private fun SpeedDialGrid(songs: List<uniffi.ytm_ffi.Track>, hide: () -> Unit) {
    val glass = LocalGlass.current
    val actions = org.ytm.app.core.LocalSongActions.current
    Column(Modifier.fillMaxWidth()) {
        HomeSectionHeader("Speed dial", hide)
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            songs.take(9).chunked(3).forEachIndexed { rowIdx, row ->
                androidx.compose.foundation.layout.Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    row.forEachIndexed { colIdx, track ->
                        val index = rowIdx * 3 + colIdx
                        Box(
                            Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .clip(org.ytm.app.core.Shapes.art)
                                .pressable { actions.tap(songs, index) },
                        ) {
                            org.ytm.app.core.Artwork(track.thumbs, Modifier.fillMaxSize(), shape = androidx.compose.ui.graphics.RectangleShape)
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.BottomCenter)
                                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))))
                                    .padding(start = 8.dp, end = 8.dp, top = 16.dp, bottom = 7.dp),
                            ) {
                                Text(
                                    track.title,
                                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
