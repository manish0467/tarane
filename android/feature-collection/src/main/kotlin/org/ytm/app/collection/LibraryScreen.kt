package org.ytm.app.collection

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.ytm.app.core.CardShelf
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ScreenHeading
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import org.ytm.app.core.Artwork
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import org.ytm.app.core.Dimens
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.LocalTabReselect
import org.ytm.app.core.PillSegmentedControl
import org.ytm.app.core.Shapes
import org.ytm.app.core.SkeletonShelf
import org.ytm.app.core.pressable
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
    headerAction: (@Composable () -> Unit)? = null,
) {
    val model = viewModel { LibraryViewModel(music) }
    val state by model.state.collectAsStateWithLifecycle()
    val account by music.accountRevision.collectAsStateWithLifecycle()
    var creating by remember(account) { mutableStateOf(false) }
    var selected by remember(account) { mutableStateOf<Card?>(null) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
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
    // Saved sessions from other phones: one small request to Drive, a download only if something changed.
    androidx.compose.runtime.LaunchedEffect(Unit) { music.drive.refreshSessions() }
    if (creating) PlaylistManagementDialog(music, null) { creating = false }
    selected?.let { card -> PlaylistManagementDialog(music, card) { selected = null } }
    val pull = rememberPullToRefreshState()
    val top = org.ytm.app.core.LocalChromePadding.current.calculateTopPadding()
    PullToRefreshBox(
        isRefreshing = state == LoadState.Loading,
        onRefresh = model::refresh,
        state = pull,
        indicator = {
            PullToRefreshDefaults.Indicator(pull, state == LoadState.Loading, Modifier.align(Alignment.TopCenter).padding(top = top))
        },
    ) {
    LazyColumn(state = list, contentPadding = chromePadding()) {
        item { ScreenHeading("Library", action = headerAction) }
        // Shortcuts as colour tiles, two to a row.
        item {
            Column(Modifier.padding(horizontal = Dimens.gutter), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ShortcutTile("Liked songs", Icons.Filled.Favorite, 345f, Modifier.weight(1f)) { onTarget(Target.Playlist(LIKED_MUSIC)) }
                    ShortcutTile("Replay", Icons.Filled.Insights, 150f, Modifier.weight(1f), openDownloads)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ShortcutTile("History", Icons.Filled.History, 30f, Modifier.weight(1f), openHistory)
                    ShortcutTile("Jam stats", Icons.Filled.Groups, 195f, Modifier.weight(1f), openJamStats)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ShortcutTile("Spotify", Icons.Filled.SwapHoriz, 135f, Modifier.weight(1f), openTransfer)
                    ShortcutTile("New playlist", Icons.Filled.Add, 255f, Modifier.weight(1f)) { creating = true }
                }
            }
        }
        when (val result = state) {
            LoadState.Loading -> item { Column(Modifier.padding(top = 18.dp)) { SkeletonShelf() } }
            is LoadState.Failed -> item { MessageRow(result.message, model::refresh) }
            is LoadState.Ready -> {
                val library = result.value
                val groups = listOf("Playlists" to library.playlists, "Albums" to library.albums,
                    "Artists" to library.artists, "Shows" to library.podcasts)
                    .filter { it.second.isNotEmpty() || (it.first == "Playlists" && (offline.isNotEmpty() || sessions.isNotEmpty())) }
                val failures = listOf("playlists" to library.playlistsFailed, "albums" to library.albumsFailed,
                    "artists" to library.artistsFailed).filter { it.second }.map { it.first }
                if (groups.isNotEmpty()) {
                    val current = tab.coerceIn(0, groups.lastIndex)
                    item {
                        PillSegmentedControl(groups.map { it.first }, current,
                            Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 18.dp)) { tab = it }
                    }
                    val (title, cards) = groups[current]
                    // The Offline playlist (every downloaded song) comes first among the playlists (null stands for
                    // it), then saved listening sessions, newest first.
                    val shown: List<Any?> = if (title == "Playlists") (if (offline.isNotEmpty()) listOf(null) else emptyList<Any?>()) + sessions + cards
                        else cards
                    items(shown.chunked(2)) { pair ->
                        Row(Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            pair.forEach { card ->
                                if (card == null) org.ytm.app.core.OfflinePlaylistTile(offline, Modifier.weight(1f), openOfflinePlaylist)
                                else if (card is org.ytm.app.core.SavedSession) {
                                    org.ytm.app.core.SavedSessionTile(card, Modifier.weight(1f)) { openSession(card.id) }
                                } else if (card is Card) LibraryCard(card, Modifier.weight(1f),
                                    manage = if (title == "Playlists" && (card.target as? Target.Playlist)?.id?.startsWith("PL") == true) {
                                        { selected = card }
                                    } else null) { onTarget(card.target) }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                if (failures.isNotEmpty()) {
                    item { MessageRow("Could not load ${failures.joinToString()}.", model::refresh) }
                } else if (groups.isEmpty()) {
                    item {
                        Text("Your saved music will appear here.", color = glass.inkDim,
                            modifier = Modifier.padding(horizontal = Dimens.gutter, vertical = 24.dp))
                    }
                }
            }
        }
    }
}
}

@Composable
private fun ShortcutTile(label: String, icon: ImageVector, hue: Float, modifier: Modifier, open: () -> Unit) {
    val a = Color.hsv(hue, 0.7f, 0.82f)
    val b = Color.hsv((hue + 40f) % 360f, 0.8f, 0.42f)
    Row(
        modifier.height(64.dp).clip(Shapes.card).background(Brush.linearGradient(listOf(a, b)))
            .pressable(onClick = open).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = Color.White)
        Text(label, style = MaterialTheme.typography.titleSmall, color = Color.White, maxLines = 1)
    }
}

@Composable
private fun LibraryCard(card: Card, modifier: Modifier, manage: (() -> Unit)?, open: () -> Unit) {
    val glass = LocalGlass.current
    Column(modifier.pressable(onClick = open), horizontalAlignment = if (card.round) Alignment.CenterHorizontally else Alignment.Start) {
        Artwork(card.thumbs, Modifier.fillMaxWidth().aspectRatio(1f), round = card.round,
            shape = if (card.round) CircleShape else Shapes.card)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), horizontalAlignment = if (card.round) Alignment.CenterHorizontally else Alignment.Start) {
                Text(card.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, color = glass.ink)
                if (card.subtitle.isNotBlank()) Text(card.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
            }
            if (manage != null) IconButton(onClick = manage) {
                Icon(Icons.Filled.Edit, contentDescription = "Manage ${card.title}", Modifier.size(18.dp), tint = glass.inkDim)
            }
        }
    }
}
