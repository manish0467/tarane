package org.ytm.app.collection

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import org.ytm.app.core.Artwork
import org.ytm.app.core.Dimens
import org.ytm.app.core.GlassChip
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.LoadState
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.LocalTabReselect
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.PillSegmentedControl
import org.ytm.app.core.ProfileProvider
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.Shapes
import org.ytm.app.core.SkeletonShelf
import org.ytm.app.core.chromePadding
import org.ytm.app.core.glassFill
import org.ytm.app.core.load
import org.ytm.app.core.pressable
import org.ytm.app.core.track
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.LibrarySnapshot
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

/** The liked songs playlist, as the desktop opens it. */
internal const val LIKED_MUSIC = org.ytm.app.core.LIKED_MUSIC_PLAYLIST_ID

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    music: MusicRepository,
    onTarget: (Target) -> Unit,
    openDownloads: () -> Unit,
    openTransfer: () -> Unit,
    openHistory: () -> Unit = {},
    openJamStats: () -> Unit = {},
    openOfflinePlaylist: () -> Unit = {},
    openSession: (String) -> Unit = {},
    openSmartPlaylist: (String) -> Unit = {},
    openClips: () -> Unit = {},
    openPasteLink: () -> Unit = {},
    headerAction: (@Composable () -> Unit)? = null,
) {
    val model = viewModel { LibraryViewModel(music) }
    val state by model.state.collectAsStateWithLifecycle()
    val account by music.accountRevision.collectAsStateWithLifecycle()
    val profilesState by music.profiles.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val activeProfile = profilesState.profiles.firstOrNull { it.id == profilesState.activeId } ?: profilesState.profiles.firstOrNull()
    var creating by remember(account) { mutableStateOf(false) }
    var selected by remember(account) { mutableStateOf<Card?>(null) }
    // 0 = Collection (saved playlists/albums/artists/shows), 1 = Activity (Replay, Smart mixes, History, Jams, Imports)
    var section by rememberSaveable { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var filterQuery by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var listView by rememberSaveable { mutableStateOf(false) }
    val glass = LocalGlass.current
    val list = rememberLazyListState()
    val tabReselect = LocalTabReselect.current
    LaunchedEffect(tabReselect, list) {
        tabReselect.collectLatest { route ->
            if (route == "library") list.animateScrollToItem(0)
        }
    }
    val downloads by music.downloads.rows.collectAsStateWithLifecycle(initialValue = emptyList())
    val offline = remember(downloads) {
        downloads.filter { it.status == org.ytm.app.core.DownloadStatus.DONE }.sortedByDescending { it.queuedAt }.map { it.track() }
    }
    val sessions by music.sessions.sessions.collectAsStateWithLifecycle(initialValue = emptyList())
    val prefs by music.settings.values.collectAsStateWithLifecycle(initialValue = null)
    if (creating) PlaylistManagementDialog(music, null) { creating = false }
    selected?.let { card -> PlaylistManagementDialog(music, card) { selected = null } }
    val pull = rememberPullToRefreshState()
    val top = org.ytm.app.core.LocalChromePadding.current.calculateTopPadding()
    PullToRefreshBox(
        isRefreshing = section == 0 && state == LoadState.Loading,
        onRefresh = model::refresh,
        state = pull,
        indicator = {
            PullToRefreshDefaults.Indicator(
                pull,
                section == 0 && state == LoadState.Loading,
                Modifier.align(Alignment.TopCenter).padding(top = top),
            )
        },
    ) {
        LazyColumn(state = list, contentPadding = chromePadding()) {
            item {
                ScreenHeading(
                    title = "Library",
                    action = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (profilesState.profiles.size >= 2 && activeProfile != null) {
                                val nextProfile = profilesState.profiles.firstOrNull { it.id != activeProfile.id }
                                val badge = if (activeProfile.provider == ProfileProvider.SPOTIFY) "Spotify" else "YTM"
                                GlassChip(
                                    label = badge,
                                    selected = true,
                                    onClick = {
                                        if (nextProfile != null) {
                                            scope.launch { music.switchProfile(nextProfile.id) }
                                        }
                                    },
                                )
                            }
                            GlassIconButton(Icons.Filled.Add, "New playlist", size = 40.dp) { creating = true }
                            GlassIconButton(Icons.Filled.Link, "Open or import link", size = 40.dp, onClick = openPasteLink)
                            headerAction?.invoke()
                        }
                    },
                )
            }
            item {
                PillSegmentedControl(
                    options = listOf("Collection", "Activity"),
                    selected = section,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.gutter, vertical = 4.dp),
                ) { section = it }
            }
            if (section == 0) {
                if (prefs?.clipsFeedMode != null && prefs?.clipsFeedMode != org.ytm.app.core.ClipsFeedMode.OFF) {
                    item(key = "artist-clips-entry") {
                        Row(
                            Modifier
                                .padding(start = Dimens.gutter, end = Dimens.gutter, top = 10.dp)
                                .fillMaxWidth()
                                .glassFill(Shapes.card)
                                .clickable(onClick = openClips)
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                Icons.Filled.Groups,
                                null,
                                tint = glass.glow,
                                modifier = Modifier.size(24.dp),
                            )
                            Column(Modifier.weight(1f)) {
                                Text("Artist Clips & Reels", style = MaterialTheme.typography.titleMedium, color = glass.ink)
                                Text("Reels & Shorts from artists you play", style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                            }
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = glass.inkDim)
                        }
                    }
                }
                // Pinned Liked songs row — compact and always 1 tap away above your saved music.
                item {
                    PinnedLikedRow(
                        modifier = Modifier.padding(start = Dimens.gutter, end = Dimens.gutter, top = 10.dp, bottom = 4.dp),
                        onClick = { onTarget(Target.Playlist(LIKED_MUSIC)) },
                    )
                }
                when (val result = state) {
                    LoadState.Loading -> item { Column(Modifier.padding(top = 8.dp)) { SkeletonShelf() } }
                    is LoadState.Failed -> item { MessageRow(result.message, model::refresh) }
                    is LoadState.Ready -> {
                        val library = result.value
                        val groups = listOf(
                            "Playlists" to library.playlists,
                            "Albums" to library.albums,
                            "Artists" to library.artists,
                            "Shows" to library.podcasts,
                        ).filter { it.second.isNotEmpty() || (it.first == "Playlists" && (offline.isNotEmpty() || sessions.isNotEmpty())) }
                        val failures = listOf(
                            "playlists" to library.playlistsFailed,
                            "albums" to library.albumsFailed,
                            "artists" to library.artistsFailed,
                        ).filter { it.second }.map { it.first }
                        if (groups.isNotEmpty()) {
                            val current = tab.coerceIn(0, groups.lastIndex)
                            item {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(start = Dimens.gutter, end = Dimens.gutter - 4.dp, top = 2.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        Modifier
                                            .weight(1f)
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        groups.forEachIndexed { idx, (label, _) ->
                                            GlassChip(label, selected = idx == current) { tab = idx }
                                        }
                                    }
                                    IconButton(
                                        onClick = {
                                            if (searchOpen) {
                                                searchOpen = false
                                                filterQuery = ""
                                            } else {
                                                searchOpen = true
                                            }
                                        },
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Icon(
                                            if (searchOpen) Icons.Filled.Close else Icons.Filled.Search,
                                            contentDescription = if (searchOpen) "Close filter" else "Filter library",
                                            tint = if (searchOpen || filterQuery.isNotEmpty()) glass.glow else glass.ink,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    IconButton(
                                        onClick = { listView = !listView },
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Icon(
                                            if (listView) Icons.Filled.GridView else Icons.AutoMirrored.Filled.ViewList,
                                            contentDescription = if (listView) "Grid view" else "List view",
                                            tint = glass.ink,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                            item {
                                AnimatedVisibility(
                                    visible = searchOpen || filterQuery.isNotEmpty(),
                                    enter = expandVertically() + fadeIn(),
                                    exit = shrinkVertically() + fadeOut(),
                                ) {
                                    LibraryFilterBar(filterQuery) { filterQuery = it }
                                }
                            }
                            val (title, cards) = groups[current]
                            val q = filterQuery.trim().lowercase()
                            val filteredCards = if (q.isEmpty()) cards else cards.filter {
                                it.title.lowercase().contains(q) || it.subtitle.lowercase().contains(q)
                            }
                            val filteredSessions = if (q.isEmpty()) sessions else sessions.filter {
                                it.name.lowercase().contains(q)
                            }
                            val showOffline = title == "Playlists" && offline.isNotEmpty() &&
                                (q.isEmpty() || "offline".contains(q) || "downloads".contains(q))
                            // The Offline playlist (every downloaded song) comes first among the playlists (null stands for
                            // it), then saved listening sessions, newest first.
                            val shown: List<Any?> = if (title == "Playlists") {
                                (if (showOffline) listOf(null) else emptyList<Any?>()) + filteredSessions + filteredCards
                            } else {
                                filteredCards
                            }
                            if (shown.isEmpty() && q.isNotEmpty()) {
                                item {
                                    Text(
                                        "No matches for “${filterQuery.trim()}”.",
                                        color = glass.inkDim,
                                        modifier = Modifier.padding(horizontal = Dimens.gutter, vertical = 18.dp),
                                    )
                                }
                            } else if (listView) {
                                items(shown) { card ->
                                    when {
                                        card == null -> LibraryListRow(
                                            title = "Offline",
                                            subtitle = "${offline.size} downloaded song${if (offline.size == 1) "" else "s"}",
                                            thumbs = offline.firstOrNull()?.thumbs.orEmpty(),
                                            round = false,
                                            manage = null,
                                            open = openOfflinePlaylist,
                                        )
                                        card is org.ytm.app.core.SavedSession -> LibraryListRow(
                                            title = card.name,
                                            subtitle = "${card.songs.size} song${if (card.songs.size == 1) "" else "s"} · Saved session",
                                            thumbs = card.songs.firstOrNull()?.track()?.thumbs.orEmpty(),
                                            round = false,
                                            manage = null,
                                            open = { openSession(card.id) },
                                        )
                                        card is Card -> LibraryListRow(
                                            title = card.title,
                                            subtitle = card.subtitle,
                                            thumbs = card.thumbs,
                                            round = card.round,
                                            manage = if (title == "Playlists" && (card.target as? Target.Playlist)?.id?.startsWith("PL") == true) {
                                                { selected = card }
                                            } else null,
                                            open = { onTarget(card.target) },
                                        )
                                    }
                                }
                            } else {
                                items(shown.chunked(2)) { pair ->
                                    Row(
                                        Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        pair.forEach { card ->
                                            if (card == null) {
                                                org.ytm.app.core.OfflinePlaylistTile(offline, Modifier.weight(1f), openOfflinePlaylist)
                                            } else if (card is org.ytm.app.core.SavedSession) {
                                                org.ytm.app.core.SavedSessionTile(card, Modifier.weight(1f)) { openSession(card.id) }
                                            } else if (card is Card) {
                                                LibraryCard(
                                                    card,
                                                    Modifier.weight(1f),
                                                    manage = if (title == "Playlists" && (card.target as? Target.Playlist)?.id?.startsWith("PL") == true) {
                                                        { selected = card }
                                                    } else null,
                                                ) { onTarget(card.target) }
                                            }
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                        if (failures.isNotEmpty()) {
                            item { MessageRow("Could not load ${failures.joinToString()}.", model::refresh) }
                        } else if (groups.isEmpty()) {
                            item {
                                Text(
                                    "Your saved music will appear here.",
                                    color = glass.inkDim,
                                    modifier = Modifier.padding(horizontal = Dimens.gutter, vertical = 24.dp),
                                )
                            }
                        }
                    }
                }
            } else {
                // Activity tab: only observe PlayLog & Smart Playlists when Activity is active (saves RAM on Collection).
                item {
                    LibraryActivityPanel(
                        music = music,
                        openReplay = openDownloads,
                        openHistory = openHistory,
                        openJamStats = openJamStats,
                        openSmartPlaylist = openSmartPlaylist,
                        openPasteLink = openPasteLink,
                        openTransfer = openTransfer,
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryActivityPanel(
    music: MusicRepository,
    openReplay: () -> Unit,
    openHistory: () -> Unit,
    openJamStats: () -> Unit,
    openSmartPlaylist: (String) -> Unit,
    openPasteLink: () -> Unit,
    openTransfer: () -> Unit,
) {
    val summary by music.plays.observeSummary().collectAsStateWithLifecycle(initialValue = org.ytm.app.core.PlaySummary())
    val minutes = summary.totalMs / 60_000L
    val replaySubtitle = if (summary.plays > 0) {
        "$minutes min · ${summary.plays} play${if (summary.plays == 1) "" else "s"} · Shareable 9:16 Wrapped card"
    } else {
        "Your listening stats & shareable Wrapped story cards"
    }
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(horizontal = Dimens.gutter, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ReplayHeroCard(subtitle = replaySubtitle, onClick = openReplay)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActivityQuickCard(
                    title = "History",
                    subtitle = "Recently played",
                    icon = Icons.Filled.History,
                    tint = Color(0xFFF59E42),
                    modifier = Modifier.weight(1f),
                    onClick = openHistory,
                )
                ActivityQuickCard(
                    title = "Jam stats",
                    subtitle = "Listen Together",
                    icon = Icons.Filled.Groups,
                    tint = Color(0xFF38C9D4),
                    modifier = Modifier.weight(1f),
                    onClick = openJamStats,
                )
            }
        }
        SmartPlaylistsGrid(
            music = music,
            onOpen = openSmartPlaylist,
        )
        ImportToolsCard(
            onOpenLink = openPasteLink,
            onOpenSpotify = openTransfer,
        )
    }
}

@Composable
private fun PinnedLikedRow(modifier: Modifier = Modifier, onClick: () -> Unit) {
    val glass = LocalGlass.current
    val rose = Color(0xFFFA2D48)
    Row(
        modifier
            .fillMaxWidth()
            .clip(Shapes.card)
            .background(Brush.horizontalGradient(listOf(rose.copy(alpha = 0.22f), Color.Transparent)))
            .glassFill(Shapes.card)
            .pressable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(Shapes.art)
                .background(Brush.linearGradient(listOf(Color(0xFFFF4F6D), Color(0xFFC81D4E)))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Favorite, null, Modifier.size(20.dp), tint = Color.White)
        }
        Column(Modifier.weight(1f)) {
            Text("Liked songs", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), color = glass.ink)
            Text("Your saved favorites", style = MaterialTheme.typography.bodySmall, color = glass.inkDim, maxLines = 1)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = glass.inkDim)
    }
}

@Composable
private fun ReplayHeroCard(subtitle: String, onClick: () -> Unit) {
    val glass = LocalGlass.current
    val accent = Color(0xFF38D49F)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(Shapes.card)
            .background(
                Brush.linearGradient(
                    listOf(accent.copy(alpha = 0.28f), Color(0xFF4F7DF9).copy(alpha = 0.16f)),
                ),
            )
            .glassFill(Shapes.card)
            .pressable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(46.dp)
                .clip(Shapes.art)
                .background(accent.copy(alpha = 0.24f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Insights, null, Modifier.size(24.dp), tint = accent)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "Replay & Anytime Wrapped",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = glass.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = glass.inkDim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = glass.inkDim)
    }
}

@Composable
private fun ActivityQuickCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val glass = LocalGlass.current
    Row(
        modifier
            .clip(Shapes.card)
            .glassFill(Shapes.card)
            .pressable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(Shapes.art)
                .background(tint.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(20.dp), tint = tint)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = glass.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = glass.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SmartPlaylistsGrid(
    music: MusicRepository,
    onOpen: (String) -> Unit,
) {
    val glass = LocalGlass.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.gutter, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "Smart playlists",
            style = MaterialTheme.typography.titleMedium,
            color = glass.ink,
        )
        org.ytm.app.core.SmartPlaylistKind.entries.chunked(2).forEach { pair ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                pair.forEach { kind ->
                    val tracksFlow = remember(kind, music) { music.plays.observeSmartPlaylist(kind, music.songsOnPhone) }
                    val tracks by tracksFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                    val accent = Color.hsl(kind.hue, 0.56f, 0.48f)
                    val coverThumbs = tracks.firstOrNull()?.thumbs.orEmpty()
                    Row(
                        Modifier
                            .weight(1f)
                            .height(78.dp)
                            .clip(Shapes.card)
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        accent.copy(alpha = if (glass.style == org.ytm.app.core.UiStyle.GLASS) 0.32f else 0.18f),
                                        Color.Transparent,
                                    ),
                                ),
                            )
                            .glassFill(Shapes.card)
                            .pressable { onOpen(kind.id) }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (coverThumbs.isNotEmpty()) {
                            Artwork(coverThumbs, Modifier.size(48.dp), shape = Shapes.art)
                        } else {
                            Box(
                                Modifier
                                    .size(44.dp)
                                    .clip(Shapes.art)
                                    .background(accent.copy(alpha = 0.24f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Insights, null, tint = accent, modifier = Modifier.size(20.dp))
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                kind.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = glass.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (tracks.isNotEmpty()) "${tracks.size} track${if (tracks.size == 1) "" else "s"}" else kind.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = glass.inkDim,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ImportToolsCard(
    onOpenLink: () -> Unit,
    onOpenSpotify: () -> Unit,
) {
    val glass = LocalGlass.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.gutter, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "Links & import",
            style = MaterialTheme.typography.titleMedium,
            color = glass.ink,
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(Shapes.card)
                .glassFill(Shapes.card),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenLink)
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Filled.Link, null, Modifier.size(20.dp), tint = glass.glow)
                Column(Modifier.weight(1f)) {
                    Text("Open or import any link", style = MaterialTheme.typography.titleSmall, color = glass.ink)
                    Text(
                        "Paste a Spotify or YouTube Music song, album, or playlist URL",
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.inkDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = glass.inkDim)
            }
            HorizontalDivider(color = glass.hairline, modifier = Modifier.padding(horizontal = 14.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenSpotify)
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Filled.SwapHoriz, null, Modifier.size(20.dp), tint = Color(0xFF1DB954))
                Column(Modifier.weight(1f)) {
                    Text("Import from Spotify", style = MaterialTheme.typography.titleSmall, color = glass.ink)
                    Text(
                        "Bring over your playlists and liked tracks",
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.inkDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = glass.inkDim)
            }
        }
    }
}

@Composable
private fun LibraryCard(card: Card, modifier: Modifier, manage: (() -> Unit)?, open: () -> Unit) {
    val glass = LocalGlass.current
    Column(modifier.pressable(onClick = open), horizontalAlignment = if (card.round) Alignment.CenterHorizontally else Alignment.Start) {
        Artwork(
            card.thumbs,
            Modifier.fillMaxWidth().aspectRatio(1f),
            round = card.round,
            shape = if (card.round) CircleShape else Shapes.card,
        )
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), horizontalAlignment = if (card.round) Alignment.CenterHorizontally else Alignment.Start) {
                Text(card.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, color = glass.ink)
                if (card.subtitle.isNotBlank()) {
                    Text(
                        card.subtitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.inkDim,
                    )
                }
            }
            if (manage != null) {
                IconButton(onClick = manage) {
                    Icon(Icons.Filled.Edit, contentDescription = "Manage ${card.title}", Modifier.size(18.dp), tint = glass.inkDim)
                }
            }
        }
    }
}

@Composable
private fun LibraryFilterBar(query: String, onQueryChange: (String) -> Unit) {
    val glass = LocalGlass.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = Dimens.gutter, end = Dimens.gutter, bottom = 10.dp)
            .glassFill(CircleShape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Filled.Search, null, Modifier.size(18.dp), tint = glass.inkDim)
        BasicTextField(
            value = query,
            onValueChange = { onQueryChange(it.take(80)) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = glass.ink),
            cursorBrush = SolidColor(glass.glow),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                if (query.isEmpty()) Text("Filter library…", style = MaterialTheme.typography.bodyMedium, color = glass.inkDim)
                inner()
            },
        )
        if (query.isNotEmpty()) {
            IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(22.dp)) {
                Icon(Icons.Filled.Close, "Clear filter", Modifier.size(16.dp), tint = glass.inkDim)
            }
        }
    }
}

@Composable
private fun LibraryListRow(
    title: String,
    subtitle: String,
    thumbs: List<uniffi.ytm_ffi.Thumb>,
    round: Boolean,
    manage: (() -> Unit)?,
    open: () -> Unit,
) {
    val glass = LocalGlass.current
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(onClick = open)
            .padding(horizontal = Dimens.gutter, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Artwork(thumbs, Modifier.size(52.dp), round = round, shape = if (round) CircleShape else Shapes.art)
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, color = glass.ink)
            if (subtitle.isNotBlank()) {
                Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
            }
        }
        if (manage != null) {
            IconButton(onClick = manage) {
                Icon(Icons.Filled.Edit, contentDescription = "Manage $title", Modifier.size(18.dp), tint = glass.inkDim)
            }
        }
    }
}
