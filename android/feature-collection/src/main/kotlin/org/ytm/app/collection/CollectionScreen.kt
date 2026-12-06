package org.ytm.app.collection

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import org.ytm.app.core.Corners
import org.ytm.app.core.Dimens
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.LibraryAddCheck
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.ytm.app.core.Links
import org.ytm.app.core.share
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LocalChromePadding
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.Motion
import org.ytm.app.core.SectionHeader
import org.ytm.app.core.Shapes
import org.ytm.app.core.SkeletonRows
import org.ytm.app.core.rememberArtColors
import org.ytm.app.core.skeleton
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.chromePadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import org.ytm.app.core.LoadMoreWhenNearEnd
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.ytm.app.core.Artwork
import org.ytm.app.core.CardShelf
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.SectionTitle
import org.ytm.app.core.LocalHideExplicit
import org.ytm.app.core.LocalSongActions
import org.ytm.app.core.LocalDownloadNotificationPermission
import org.ytm.app.core.LocalDownloadedSongs
import org.ytm.app.core.visibleSongIndices
import org.ytm.app.core.TrackRow
import org.ytm.app.core.load
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.Collection
import uniffi.ytm_ffi.PlaylistCursor
import uniffi.ytm_ffi.Target
import uniffi.ytm_ffi.Thumb
import uniffi.ytm_ffi.Track

enum class CollectionKind { ALBUM, PLAYLIST, ARTIST }

private data class Details(
    val title: String,
    val subtitle: String? = null,
    val description: String? = null,
    val thumbs: List<Thumb>,
    val tracks: List<Track>,
    val tracksTitle: String,
    val editable: Boolean = false,
    val setIds: List<String?> = emptyList(),
    val topPlaylist: String? = null,
    val groups: List<Pair<String, List<Card>>> = emptyList(),
    /** What Save to library saves (albums and others' playlists); null when it can't be saved. */
    val saveId: String? = null,
    /** An artist's channel, for Subscribe; null for releases. */
    val channelId: String? = null,
    val subscribed: Boolean = false,
    val subscribers: ULong? = null,
)

private data class CollectionState(
    val content: LoadState<Details> = LoadState.Loading,
    val hasMore: Boolean = false,
    val paging: Boolean = false,
    val pageError: String? = null,
)

private class CollectionViewModel(
    private val music: MusicRepository,
    private val kind: CollectionKind,
    private val id: String,
) : ViewModel() {
    private val mutable = MutableStateFlow(CollectionState())
    val state = mutable.asStateFlow()
    private var request: Job? = null
    private var cursor: PlaylistCursor? = null

    init {
        viewModelScope.launch { music.libraryRevision.collect { refresh() } }
    }

    fun refresh() {
        request?.cancel()
        replaceCursor(null)
        mutable.value = CollectionState()
        request = viewModelScope.launch {
            val content = load {
                val client = music.client()
                when (kind) {
                    CollectionKind.ALBUM -> client.album(id).details()
                    CollectionKind.PLAYLIST -> client.playlist(id).let { page ->
                        replaceCursor(page.continuation)
                        page.collection.details()
                    }
                    CollectionKind.ARTIST -> client.artist(id).let { artist ->
                        Details(
                            title = artist.name,
                            description = artist.description,
                            thumbs = artist.banner,
                            tracks = artist.top,
                            tracksTitle = "Top songs",
                            topPlaylist = artist.topPlaylist,
                            groups = listOf(
                                "Albums" to artist.albums, "Videos" to artist.videos,
                                "From your library" to artist.library, "Playlists" to artist.playlists,
                                "Similar artists" to artist.similar,
                            ),
                            channelId = artist.channelId,
                            subscribed = artist.subscribed,
                            subscribers = artist.subscribers,
                        )
                    }
                }
            }
            mutable.value = CollectionState(content = content, hasMore = cursor != null)
        }
    }

    fun more() {
        val current = cursor ?: return
        val state = mutable.value
        val details = (state.content as? LoadState.Ready)?.value ?: return
        if (state.paging) return
        mutable.value = state.copy(paging = true, pageError = null)
        request = viewModelScope.launch {
            when (val result = load { music.client().playlistMore(current) }) {
                is LoadState.Ready -> {
                    replaceCursor(result.value.continuation)
                    mutable.value = CollectionState(
                        content = LoadState.Ready(details.copy(
                            tracks = details.tracks + result.value.entries.map { it.track },
                            setIds = details.setIds + result.value.entries.map { it.setVideoId },
                        )),
                        hasMore = cursor != null,
                    )
                }
                is LoadState.Failed -> mutable.value = state.copy(pageError = result.message)
                LoadState.Loading -> Unit
            }
        }
    }

    val messages = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** Adds the album or playlist to the library, or takes it out. */
    fun save(saved: Boolean) {
        val saveId = ((state.value.content as? LoadState.Ready)?.value)?.saveId ?: return
        viewModelScope.launch {
            when (val result = load { music.client().saveCollection(saveId, saved) }) {
                is LoadState.Ready -> {
                    music.playlistsChanged()
                    messages.tryEmit(if (saved) "Saved to your library" else "Removed from your library")
                }
                is LoadState.Failed -> messages.tryEmit(result.message)
                LoadState.Loading -> Unit
            }
        }
    }

    /** Subscribes to the artist's channel, or unsubscribes, updating the page as it goes. */
    fun subscribe() {
        val details = (state.value.content as? LoadState.Ready)?.value ?: return
        val channel = details.channelId ?: return
        val wanted = !details.subscribed
        mutable.value = state.value.copy(content = LoadState.Ready(details.copy(subscribed = wanted)))
        viewModelScope.launch {
            when (val result = load { music.client().subscribe(channel, wanted) }) {
                is LoadState.Ready -> music.playlistsChanged()
                is LoadState.Failed -> {
                    // Put the button back as it was.
                    (mutable.value.content as? LoadState.Ready)?.value?.let {
                        mutable.value = mutable.value.copy(content = LoadState.Ready(it.copy(subscribed = !wanted)))
                    }
                    messages.tryEmit(result.message)
                }
                LoadState.Loading -> Unit
            }
        }
    }

    private fun replaceCursor(next: PlaylistCursor?) {
        cursor?.destroy()
        cursor = next
    }

    override fun onCleared() {
        replaceCursor(null)
        super.onCleared()
    }
}

private fun Collection.details(): Details = try {
    Details(
        title = title,
        subtitle = subtitle,
        description = description,
        thumbs = thumbs,
        tracks = entries.map { it.track },
        tracksTitle = "Tracks",
        editable = owned,
        setIds = entries.map { it.setVideoId },
        saveId = saveId?.takeUnless { owned },
    )
} finally {
    destroy()
}

@Composable
fun CollectionScreen(
    music: MusicRepository,
    kind: CollectionKind,
    id: String,
    onTarget: (Target) -> Unit,
    onBack: () -> Unit,
) {
    val model = viewModel(key = "${kind.name}:$id") { CollectionViewModel(music, kind, id) }
    val hideExplicit = LocalHideExplicit.current
    val state by model.state.collectAsStateWithLifecycle()
    val glass = LocalGlass.current
    val list = rememberLazyListState()
    LoadMoreWhenNearEnd(list, enabled = state.hasMore && !state.paging && state.pageError == null, load = model::more)
    val details = (state.content as? LoadState.Ready)?.value
    var find by rememberSaveable { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(model) {
        model.messages.collect { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show() }
    }
    val shareTarget = when (kind) {
        CollectionKind.ALBUM -> Target.Album(id)
        CollectionKind.PLAYLIST -> Target.Playlist(id)
        CollectionKind.ARTIST -> Target.Artist(id)
    }
    // The page takes its colour from its own cover, as Apple Music's release pages do.
    val colors = rememberArtColors(details?.thumbs?.let { org.ytm.app.core.Covers.url(it, org.ytm.app.core.Covers.SMALL) })
    val tint by animateColorAsState(colors?.accent ?: glass.glow, tween(Motion.SLOW), label = "page")
    val page = tint.copy(alpha = if (glass.dark) 0.10f else 0.07f).compositeOver(glass.page)
    val bottom = LocalChromePadding.current.calculateBottomPadding() + 16.dp
    Box(Modifier.fillMaxSize().background(page)) {
        LazyColumn(state = list, contentPadding = PaddingValues(bottom = bottom)) {
            when (val result = state.content) {
                LoadState.Loading -> item {
                    Column(Modifier.statusBarsPadding().padding(top = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(Dimens.headerArt).skeleton(Shapes.card))
                        Spacer(Modifier.height(20.dp))
                        Box(Modifier.width(200.dp).height(24.dp).skeleton(CircleShape))
                        Spacer(Modifier.height(24.dp))
                        SkeletonRows(6)
                    }
                }
                is LoadState.Failed -> item {
                    Column(Modifier.statusBarsPadding().padding(top = 64.dp)) { MessageRow(result.message, model::refresh) }
                }
                is LoadState.Ready -> {
                    val loaded = result.value
                    val playlist = id.takeIf { kind == CollectionKind.PLAYLIST && state.hasMore }
                    item {
                        if (kind == CollectionKind.ARTIST) ArtistHeader(loaded, page, playlist, model::subscribe) {
                            share(context, loaded.title, Links.of(shareTarget))
                        }
                        else ReleaseHeader(loaded, kind, page, tint, playlist, hasMore = state.hasMore,
                            save = model::save) { share(context, loaded.title, Links.of(shareTarget)) }
                    }
                    val listed = loaded.tracks.visibleSongIndices(hideExplicit)
                    // Long lists get a find box that narrows them by title or artist.
                    val needle = find.trim()
                    val visible = if (needle.isEmpty()) listed else listed.filter { i ->
                        val t = loaded.tracks[i]
                        t.title.contains(needle, ignoreCase = true) || t.artists.any { it.name.contains(needle, ignoreCase = true) }
                    }
                    if (listed.size > 12) item {
                        androidx.compose.material3.TextField(
                            value = find,
                            onValueChange = { find = it },
                            placeholder = { Text(if (kind == CollectionKind.ALBUM) "Find in album" else "Find in playlist") },
                            leadingIcon = { Icon(Icons.Filled.Search, null) },
                            singleLine = true,
                            shape = CircleShape,
                            colors = androidx.compose.material3.TextFieldDefaults.colors(
                                focusedContainerColor = glass.fillStrong, unfocusedContainerColor = glass.fill,
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                            ),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 8.dp),
                        )
                    }
                    if (needle.isNotEmpty() && visible.isEmpty()) item { MessageRow("No songs match “$needle”.") }
                    if (visible.isNotEmpty()) {
                        if (kind == CollectionKind.ARTIST) item { SectionHeader(loaded.tracksTitle) }
                        items(visible) { index ->
                            TrackRow(
                                loaded.tracks, index,
                                playlist = playlist,
                                editablePlaylist = id.takeIf { kind == CollectionKind.PLAYLIST && loaded.editable },
                                setId = loaded.setIds.getOrNull(index),
                                number = if (kind == CollectionKind.ALBUM) index + 1 else null,
                            )
                        }
                    }
                    loaded.topPlaylist?.let { top ->
                        item {
                            GlassButton("See all songs", Icons.AutoMirrored.Filled.ArrowForward,
                                Modifier.padding(horizontal = Dimens.gutter, vertical = Dimens.gap)) { onTarget(Target.Playlist(top)) }
                        }
                    }
                    loaded.groups.filter { it.second.isNotEmpty() }.forEach { (title, cards) ->
                        item { CardShelf(title, cards, onTarget) }
                    }
                    if (visible.isEmpty() && loaded.groups.all { it.second.isEmpty() } && !state.hasMore) {
                        item { MessageRow("No tracks or collections to show.") }
                    }
                    if (state.paging) item { SkeletonRows(3) }
                    else if (state.pageError != null) item { MessageRow(state.pageError.orEmpty(), model::more) }
                }
            }
        }
        GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back",
            Modifier.statusBarsPadding().padding(start = Dimens.gap, top = 4.dp), onClick = onBack)
    }
}

/** The cover blurred behind a header, fading into [page] at its foot. */
@Composable
private fun BoxScope.HeaderBackdrop(thumbs: List<Thumb>, page: Color) {
    if (thumbs.isNotEmpty() && LocalGlass.current.blur) {
        Artwork(thumbs, Modifier.matchParentSize().blur(70.dp).alpha(0.55f), shape = RectangleShape)
    }
    Box(Modifier.matchParentSize().background(Brush.verticalGradient(
        listOf(page.copy(alpha = 0.15f), page.copy(alpha = 0.55f), page),
    )))
}

@Composable
private fun ReleaseHeader(
    details: Details,
    kind: CollectionKind,
    page: Color,
    tint: Color,
    playlist: String?,
    hasMore: Boolean,
    save: (Boolean) -> Unit,
    shareIt: () -> Unit,
) {
    val actions = LocalSongActions.current
    val requestNotifications = LocalDownloadNotificationPermission.current
    val hideExplicit = LocalHideExplicit.current
    val glass = LocalGlass.current
    Box {
        HeaderBackdrop(details.thumbs, page)
        Column(
            Modifier.fillMaxWidth().statusBarsPadding().padding(start = Dimens.gutter, end = Dimens.gutter, top = 56.dp, bottom = Dimens.gap),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (details.thumbs.isNotEmpty()) {
                Artwork(details.thumbs,
                    Modifier.size(240.dp).shadow(32.dp, Shapes.card, ambientColor = tint, spotColor = tint),
                    shape = Shapes.card, px = org.ytm.app.core.Covers.HUGE)
            }
            Text(details.title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center,
                color = glass.ink, modifier = Modifier.padding(top = 22.dp))
            details.subtitle?.takeIf(String::isNotBlank)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = glass.inkDim,
                    modifier = Modifier.padding(top = 4.dp))
            }
            val playable = details.tracks.filterIndexed { i, _ -> i in details.tracks.visibleSongIndices(hideExplicit) }
            if (details.tracks.isNotEmpty() || hasMore) {
                // Play, then round buttons: four labelled buttons don't fit a phone, and pushed ⋯ (Share) off the edge.
                Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlowButton("Play", Icons.Filled.PlayArrow, enabled = playable.isNotEmpty()) {
                        val first = details.tracks.visibleSongIndices(hideExplicit).firstOrNull() ?: return@GlowButton
                        actions.play(details.tracks, first, playlist)
                    }
                    GlassIconButton(Icons.Filled.Shuffle, "Shuffle", size = 48.dp, enabled = playable.isNotEmpty()) { actions.playShuffled(playable, playlist) }
                    val downloaded = LocalDownloadedSongs.current
                    val all = !hasMore && details.tracks.isNotEmpty() && details.tracks.all { it.id in downloaded }
                    val what = if (kind == CollectionKind.ALBUM) "album" else "playlist"
                    GlassIconButton(if (all) Icons.Filled.DownloadDone else Icons.Filled.Download,
                        if (all) "Every song of this $what is downloaded" else "Download $what", size = 48.dp,
                        tint = if (all) glass.glow else null) {
                        requestNotifications()
                        actions.download(details.tracks, playlist)
                    }
                    var more by remember { mutableStateOf(false) }
                    Box {
                        GlassIconButton(Icons.Filled.MoreHoriz, "More options", size = 48.dp) { more = true }
                        DropdownMenu(more, onDismissRequest = { more = false }) {
                            if (details.saveId != null) {
                                DropdownMenuItem(text = { Text("Save to library") }, leadingIcon = { Icon(Icons.Filled.LibraryAdd, null) },
                                    onClick = { more = false; save(true) })
                                DropdownMenuItem(text = { Text("Remove from library") }, leadingIcon = { Icon(Icons.Filled.LibraryAddCheck, null) },
                                    onClick = { more = false; save(false) })
                            }
                            DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Filled.Share, null) },
                                onClick = { more = false; shareIt() })
                        }
                    }
                }
            }
            details.description?.takeIf(String::isNotBlank)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    color = glass.inkFaint, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp))
            }
        }
    }
}

/** An artist: their picture across the whole width, the name over its foot. */
@Composable
private fun ArtistHeader(details: Details, page: Color, playlist: String?, subscribe: () -> Unit, shareIt: () -> Unit) {
    val actions = LocalSongActions.current
    val hideExplicit = LocalHideExplicit.current
    val glass = LocalGlass.current
    val playable = details.tracks.filterIndexed { i, _ -> i in details.tracks.visibleSongIndices(hideExplicit) }
    Box(Modifier.fillMaxWidth().aspectRatio(0.95f)) {
        if (details.thumbs.isNotEmpty()) Artwork(details.thumbs, Modifier.matchParentSize(), shape = RectangleShape, px = org.ytm.app.core.Covers.HUGE)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.25f), 0.45f to Color.Transparent, 1f to page,
        )))
        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = Dimens.gutter, vertical = Dimens.gap)) {
            Text(details.title, style = MaterialTheme.typography.displaySmall, color = glass.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            (details.subscribers?.let { "${compact(it)} subscribers" } ?: details.subtitle)?.takeIf(String::isNotBlank)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = glass.inkDim, maxLines = 1)
            }
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (playable.isNotEmpty()) {
                    GlowButton("Play", Icons.Filled.PlayArrow) { actions.play(playable, 0, playlist) }
                    GlassIconButton(Icons.Filled.Shuffle, "Shuffle", size = 48.dp) { actions.playShuffled(playable, playlist) }
                }
                if (details.channelId != null) {
                    GlassButton(if (details.subscribed) "Subscribed" else "Subscribe",
                        if (details.subscribed) Icons.Filled.Check else Icons.Filled.Add, onClick = subscribe)
                }
                GlassIconButton(Icons.Filled.Share, "Share", size = 48.dp, onClick = shareIt)
            }
        }
    }
}

/** 1234567 as "1.2M", as YouTube shows subscriber counts. */
private fun compact(n: ULong): String {
    val v = n.toDouble()
    return when {
        v >= 1e9 -> "%.1fB".format(v / 1e9)
        v >= 1e6 -> "%.1fM".format(v / 1e6)
        v >= 1e3 -> "%.1fK".format(v / 1e3)
        else -> n.toString()
    }.replace(".0", "")
}
