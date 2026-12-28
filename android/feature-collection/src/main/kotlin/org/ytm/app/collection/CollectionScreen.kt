package org.ytm.app.collection

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.derivedStateOf
import org.ytm.app.core.DetailTopBar
import org.ytm.app.core.FeedbackMessage
import org.ytm.app.core.GlassChip
import org.ytm.app.core.LocalFeedback
import uniffi.ytm_ffi.DuplicatePolicy
import uniffi.ytm_ffi.PlaylistRemoval
import org.ytm.app.core.LocalDownloadedSongs
import org.ytm.app.core.TrackSelectionTopBar
import org.ytm.app.core.toggleSelection
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Verified
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import org.ytm.app.core.ArtistInstagramFeed
import org.ytm.app.core.ArtistInstagramPost
import org.ytm.app.core.glassFill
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
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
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
import androidx.compose.ui.graphics.graphicsLayer
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.PlayButton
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ytm.app.core.isLikedMusicPlaylist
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
import uniffi.ytm_ffi.PlaylistSort
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.HorizontalDivider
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
    val savedInLibrary: Boolean = false,
    /** An artist's channel, for Subscribe; null for releases. */
    val channelId: String? = null,
    val subscribed: Boolean = false,
    val subscribers: ULong? = null,
    /** Your own playlist's sort orders, as YouTube Music offers them; the one that's on is how it's listed. */
    val sorts: List<PlaylistSort> = emptyList(),
) {
    /** A sorted playlist keeps its sort, so its order can only be set by hand under Manual ordering. */
    val sortedByHand get() = sorts.none { it.on && !it.manual }
}

private data class CollectionState(
    val content: LoadState<Details> = LoadState.Loading,
    val hasMore: Boolean = false,
    val paging: Boolean = false,
    val pageError: String? = null,
    /** Edit order: the whole playlist is loaded and every song has a handle to drag. */
    val editing: Boolean = false,
    /** Loading the rest of the playlist before Edit order opens. */
    val preparing: Boolean = false,
    val savingLibrary: Boolean = false,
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
    /** The sort tokens the page shows; they're the bridge's objects, so they're released when replaced. */
    private var sorts: List<PlaylistSort> = emptyList()
    /** Moves are saved one at a time, in the order they were made, as each is relative to its neighbour. */
    private val saving = Mutex()
    private var moved = false

    private var skipOwnSaveRefresh = false
    private val isLikedMusic = kind == CollectionKind.PLAYLIST && isLikedMusicPlaylist(id)

    init {
        viewModelScope.launch {
            var previous: Triple<Pair<Long, Pair<Boolean, String?>>, Long, Long>? = null
            // Only Liked Music reloads when songs are liked/unliked; other collections observe playlistRevision.
            val revisions = if (isLikedMusic) {
                music.libraryRevision
            } else {
                music.playlistRevision.map { (browse, playlists) -> Triple(browse, playlists, 0L) }
            }
            revisions.collect { revision ->
                val skip = skipOwnSaveRefresh && previous?.first == revision.first &&
                    previous?.second?.plus(1) == revision.second &&
                    previous?.third == revision.third
                skipOwnSaveRefresh = false
                previous = revision
                if (!skip) refresh()
            }
        }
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
            (content as? LoadState.Ready)?.value?.let { loaded ->
                holdSorts(loaded.sorts)
                if (isLikedMusic) music.markLiked(loaded.tracks.map { it.id })
            }
            mutable.value = CollectionState(content = content, hasMore = cursor != null)
        }
    }

    /**
     * Opens Edit order: switches a sorted playlist to Manual ordering, then loads all of it, so
     * a song can be dropped anywhere and the song after it is known.
     */
    fun startEditing() {
        val state = mutable.value
        val details = (state.content as? LoadState.Ready)?.value ?: return
        if (state.editing || state.preparing || !details.editable) return
        request?.cancel()
        mutable.value = state.copy(preparing = true, paging = false, pageError = null)
        request = viewModelScope.launch {
            val result = load {
                val client = music.client()
                if (!details.sortedByHand) details.sorts.firstOrNull { it.manual }?.let { client.sortPlaylist(id, it.token) }
                val page = client.playlist(id)
                var next = page.continuation
                var all = page.collection.details()
                try {
                    while (next != null) {
                        val more = client.playlistMore(next)
                        next.destroy()
                        next = more.continuation
                        all = all.copy(tracks = all.tracks + more.entries.map { it.track },
                            setIds = all.setIds + more.entries.map { it.setVideoId })
                    }
                } finally {
                    next?.destroy()
                }
                all
            }
            when (result) {
                is LoadState.Ready -> {
                    replaceCursor(null)
                    holdSorts(result.value.sorts)
                    moved = false
                    mutable.value = CollectionState(content = result, editing = true)
                }
                is LoadState.Failed -> {
                    mutable.value = mutable.value.copy(preparing = false)
                    messages.tryEmit(FeedbackMessage(result.message))
                }
                LoadState.Loading -> Unit
            }
        }
    }

    /** Moves a song on the page while it's dragged; [saveMove] sends it once it's dropped. */
    fun moveLocally(from: Int, to: Int) {
        val state = mutable.value
        val details = (state.content as? LoadState.Ready)?.value ?: return
        if (!state.editing || from !in details.tracks.indices || to !in details.tracks.indices || from == to) return
        mutable.value = state.copy(content = LoadState.Ready(details.copy(
            tracks = details.tracks.moved(from, to), setIds = details.setIds.moved(from, to))))
    }

    /** Saves where the song [setId] now is: YouTube Music puts it before the song that follows it. */
    fun saveMove(setId: String) {
        val details = (mutable.value.content as? LoadState.Ready)?.value ?: return
        val at = details.setIds.indexOf(setId)
        if (at < 0) return
        val before = if (at + 1 < details.setIds.size) details.setIds[at + 1] ?: return else null
        moved = true
        viewModelScope.launch {
            saving.withLock {
                val result = load { music.client().moveInPlaylist(id, setId, before) }
                if (result is LoadState.Failed) {
                    // The page no longer matches the playlist: show it as it is.
                    messages.tryEmit(FeedbackMessage(result.message))
                    refresh()
                }
            }
        }
    }

    /** Closes Edit order once every move is saved; other pages showing the playlist then reload. */
    fun finishEditing() {
        mutable.value = mutable.value.copy(editing = false)
        viewModelScope.launch {
            saving.withLock { }
            if (moved) {
                moved = false
                messages.tryEmit(FeedbackMessage("Order saved"))
                music.playlistsChanged()
            }
        }
    }

    /** Saves one of YouTube Music's sort orders to the playlist, then shows it in that order. */
    fun sort(choice: PlaylistSort) {
        if (choice.on) return
        viewModelScope.launch {
            when (val result = load { music.client().sortPlaylist(id, choice.token) }) {
                is LoadState.Ready -> music.playlistsChanged()
                is LoadState.Failed -> messages.tryEmit(FeedbackMessage(result.message))
                LoadState.Loading -> Unit
            }
        }
    }

    private fun holdSorts(next: List<PlaylistSort>) {
        if (next === sorts) return
        sorts.forEach { it.destroy() }
        sorts = next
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
                    val moreTracks = result.value.entries.map { it.track }
                    if (isLikedMusic) music.markLiked(moreTracks.map { it.id })
                    mutable.update { latest ->
                        val current = (latest.content as? LoadState.Ready)?.value ?: details
                        latest.copy(
                            content = LoadState.Ready(current.copy(
                                tracks = current.tracks + moreTracks,
                                setIds = current.setIds + result.value.entries.map { it.setVideoId },
                            )),
                            hasMore = cursor != null,
                            paging = false,
                        )
                    }
                }
                is LoadState.Failed -> mutable.update { it.copy(paging = false, pageError = result.message) }
                LoadState.Loading -> Unit
            }
        }
    }

    val messages = kotlinx.coroutines.flow.MutableSharedFlow<FeedbackMessage>(extraBufferCapacity = 4)

    private var saveJob: Job? = null
    private val removing = mutableSetOf<String>()

    fun removeSong(track: Track, setId: String, feedback: org.ytm.app.core.FeedbackController) {
        val details = (state.value.content as? LoadState.Ready)?.value ?: return
        if (kind != CollectionKind.PLAYLIST || !details.editable || setId !in details.setIds || !removing.add(setId)) return
        val account = music.accountRevision.value
        viewModelScope.launch {
            try {
                when (val result = load { music.client().removeFromPlaylist(id, listOf(PlaylistRemoval(track.id, setId))) }) {
                    is LoadState.Ready -> {
                        music.playlistsChanged()
                        feedback.show("Removed “${track.title}”", "Undo") {
                            reAddSong(music, id, track, account, feedback)
                        }
                    }
                    is LoadState.Failed -> messages.tryEmit(FeedbackMessage(result.message))
                    LoadState.Loading -> Unit
                }
            } finally {
                removing.remove(setId)
            }
        }
    }

    private fun reAddSong(
        music: MusicRepository,
        playlistId: String,
        track: Track,
        account: Long,
        feedback: org.ytm.app.core.FeedbackController,
    ) {
        // Use application scope so Undo still works after leaving this playlist screen.
        music.scope.launch {
            if (music.accountRevision.value != account) return@launch
            when (val result = load { music.client().addToPlaylist(playlistId, listOf(track), DuplicatePolicy.SKIP) }) {
                is LoadState.Ready -> music.playlistsChanged()
                is LoadState.Failed -> feedback.show(result.message)
                LoadState.Loading -> Unit
            }
        }
    }

    /** Adds the album or playlist to the library, or takes it out. */
    fun save(saved: Boolean) {
        val saveId = ((state.value.content as? LoadState.Ready)?.value)?.saveId ?: return
        if (saveJob?.isActive == true) return
        val account = music.accountRevision.value
        mutable.update { it.copy(savingLibrary = true) }
        saveJob = viewModelScope.launch {
            try {
                val result = load { music.client().saveCollection(saveId, saved) }
                if (account != music.accountRevision.value) return@launch
                when (result) {
                    is LoadState.Ready -> {
                        val current = (state.value.content as? LoadState.Ready)?.value
                        if (current != null && current.saveId == saveId) {
                            mutable.update { it.copy(content = LoadState.Ready(current.copy(savedInLibrary = saved))) }
                            // Other library pages still reload. Keep this header mounted for the confirmation animation.
                            skipOwnSaveRefresh = true
                        }
                        music.playlistsChanged()
                        messages.tryEmit(FeedbackMessage(if (saved) "Saved to your library" else "Removed from your library"))
                    }
                    is LoadState.Failed -> messages.tryEmit(FeedbackMessage(result.message))
                    LoadState.Loading -> Unit
                }
            } finally {
                mutable.update { it.copy(savingLibrary = false) }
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
                    messages.tryEmit(FeedbackMessage(result.message))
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
        holdSorts(emptyList())
        super.onCleared()
    }
}

/** The page's view of a collection. Its sorts hold the bridge's objects, which the view model releases. */
private fun Collection.details(): Details = Details(
    title = title,
    subtitle = subtitle,
    description = description,
    thumbs = thumbs,
    tracks = entries.map { it.track },
    tracksTitle = "Tracks",
    editable = owned,
    setIds = entries.map { it.setVideoId },
    saveId = saveId?.takeUnless { owned },
    savedInLibrary = savedInLibrary == true,
    sorts = sorts,
)

private fun <T> List<T>.moved(from: Int, to: Int): List<T> = toMutableList().apply { add(to, removeAt(from)) }

@Composable
fun CollectionScreen(
    music: MusicRepository,
    kind: CollectionKind,
    id: String,
    onTarget: (Target) -> Unit,
    addSimilar: ((String) -> Unit)? = null,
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
    val settings by music.settings.values.collectAsStateWithLifecycle()
    val showSocials = settings?.artistSocials != false
    val showLiveInsta = settings?.artistInstagramPosts == true
    val instaBridgeUrl = settings?.instagramBridgeUrl.orEmpty()
    val igConnected by music.instagramConnected.collectAsStateWithLifecycle()
    var artistSocials by remember(kind, details?.title, showSocials) { mutableStateOf<org.ytm.app.core.ArtistSocials?>(null) }
    var instaFeed by remember(kind, details?.title, showLiveInsta, igConnected, instaBridgeUrl) {
        mutableStateOf<ArtistInstagramFeed?>(null)
    }
    LaunchedEffect(kind, details?.title, showSocials, showLiveInsta, igConnected, instaBridgeUrl) {
        val artistName = details?.title?.takeIf { kind == CollectionKind.ARTIST && it.isNotBlank() }
        if (artistName == null) {
            artistSocials = null
            instaFeed = null
            return@LaunchedEffect
        }
        val socials = if (showSocials || showLiveInsta) {
            music.artistInstagram.fetchSocials(artistName)
        } else {
            null
        }
        artistSocials = if (showSocials) socials else null
        if (!showLiveInsta) {
            instaFeed = null
            return@LaunchedEffect
        }
        val session = music.getInstagramSession()
        val direct = if (session != null) {
            music.artistInstagram.fetchDirectPosts(
                artistName = artistName,
                cookieHeader = session.first,
                csrfToken = session.second,
                knownHandle = socials?.instagramHandle,
            )
        } else null
        instaFeed = direct ?: if (instaBridgeUrl.isNotBlank()) {
            music.artistInstagram.fetch(
                baseUrl = instaBridgeUrl,
                artistName = artistName,
                bearerToken = music.getInstagramBridgeToken(),
            )
        } else null
    }
    val feedback = LocalFeedback.current
    val playlistKey = id.takeIf { kind == CollectionKind.PLAYLIST }
    val export = if (playlistKey != null) org.ytm.app.core.rememberPlaylistExporter(music, details?.title.orEmpty()) {
        music.playlistTracks(id)
    } else null
    LaunchedEffect(model, feedback) {
        model.messages.collect { feedback.show(it.text, it.actionLabel, it.onAction) }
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
    var selected by remember(model, details == null, state.editing) { mutableStateOf(emptySet<Int>()) }
    val downloaded = LocalDownloadedSongs.current
    val selectedTracks = selected.sorted().mapNotNull { details?.tracks?.getOrNull(it) }
    val selectedDownloads = selectedTracks.map { it.id }.toSet().intersect(downloaded)
    val removals = selected.mapNotNull { index ->
        val track = details?.tracks?.getOrNull(index) ?: return@mapNotNull null
        val setId = details.setIds.getOrNull(index) ?: return@mapNotNull null
        PlaylistRemoval(track.id, setId)
    }
    val remove: (suspend () -> Unit)? = if (details?.editable == true && removals.isNotEmpty() && removals.size == selected.size) {
        {
            music.client().removeFromPlaylist(id, removals)
            music.playlistsChanged()
        }
    } else null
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
                            playlistKey = playlistKey,
                            export = export,
                            pinCard = playlistKey?.let { Card(loaded.title, loaded.subtitle.orEmpty(), loaded.thumbs,
                                Target.Playlist(it), false, emptyList()) },
                            resume = {
                                if (playlistKey != null) org.ytm.app.core.PlaylistResumeButton(music, playlistKey, loaded.tracks,
                                    continuation = playlist,
                                    loadMore = if (state.hasMore) ({ music.playlistTracks(id) }) else null)
                            },
                            save = model::save,
                            savingLibrary = state.savingLibrary,
                            addSimilar = addSimilar?.takeIf { kind == CollectionKind.PLAYLIST && loaded.editable }
                                ?.let { action -> { action(id) } },
                            edit = EditOrder(state.editing, state.preparing, model::startEditing, model::finishEditing, model::sort),
                        ) { share(context, loaded.title, Links.of(shareTarget)) }
                    }
                    if (state.editing) {
                        // Every song, explicit ones too: hiding some would hide where the others land.
                        val keys = loaded.setIds.mapIndexed { i, set -> set ?: "row-$i" }
                        items(loaded.tracks.size, key = { keys[it] }) { index ->
                            val setId = loaded.setIds[index]
                            ReorderRow(loaded.tracks[index], index, loaded.tracks.lastIndex, movable = setId != null,
                                move = model::moveLocally) { setId?.let(model::saveMove) }
                        }
                        return@LazyColumn
                    }
                    val listed = loaded.tracks.visibleSongIndices(hideExplicit)
                    // Long lists get a find box that narrows them by title or artist.
                    val needle = find.trim()
                    val visible = if (needle.isEmpty()) listed else listed.filter { i ->
                        val t = loaded.tracks[i]
                        t.title.contains(needle, ignoreCase = true) || t.artists.any { it.name.contains(needle, ignoreCase = true) }
                    }
                    if (listed.size > 12 && !state.preparing) item {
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
                        items(
                            visible,
                            key = { index -> loaded.setIds.getOrNull(index) ?: "track-$index" },
                            contentType = { "track" },
                        ) { index ->
                            val setId = loaded.setIds.getOrNull(index)
                            val isLikedMusic = kind == CollectionKind.PLAYLIST && isLikedMusicPlaylist(id)
                            val canSwipeRemove = kind == CollectionKind.PLAYLIST && loaded.editable && !isLikedMusic
                            TrackRow(
                                loaded.tracks, index,
                                playlist = playlist,
                                playlistKey = playlistKey,
                                editablePlaylist = id.takeIf { kind == CollectionKind.PLAYLIST && loaded.editable },
                                setId = setId,
                                swipeToLike = kind == CollectionKind.PLAYLIST && !isLikedMusic,
                                swipeToRemove = setId?.takeIf { canSwipeRemove }?.let { rowId ->
                                    { model.removeSong(loaded.tracks[index], rowId, feedback) }
                                },
                                number = if (kind == CollectionKind.ALBUM) index + 1 else null,
                                selected = if (selected.isEmpty()) null else index in selected,
                                toggleSelection = if (kind == CollectionKind.PLAYLIST) {
                                    { selected = selected.toggleSelection(index) }
                                } else null,
                            )
                        }
                    }
                    loaded.topPlaylist?.let { top ->
                        item {
                            GlassButton("See all songs", Icons.AutoMirrored.Filled.ArrowForward,
                                Modifier.padding(horizontal = Dimens.gutter, vertical = Dimens.gap)) { onTarget(Target.Playlist(top)) }
                        }
                    }
                    if (kind == CollectionKind.ARTIST) {
                        val openExternal: (String) -> Unit = { url ->
                            runCatching {
                                context.startActivity(
                                    android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse(url),
                                    ),
                                )
                            }
                        }
                        artistSocials?.takeUnless { it.isEmpty }?.let { socials ->
                            item(key = "artist-socials") {
                                ArtistSocialsSection(socials, openExternal)
                            }
                        }
                        instaFeed?.takeIf { it.posts.isNotEmpty() }?.let { feed ->
                            item(key = "artist-instagram") {
                                ArtistInstagramSection(feed, openExternal)
                            }
                        }
                    }
                    loaded.groups.filter { it.second.isNotEmpty() }.forEach { (title, cards) ->
                        item { CardShelf(title, cards, onTarget) }
                    }
                    if (visible.isEmpty() && loaded.groups.all { it.second.isEmpty() } && !state.hasMore) {
                        item { MessageRow("No tracks or collections to show.") }
                    }
                    if (state.paging || state.preparing) item { SkeletonRows(3) }
                    else if (state.pageError != null) item { MessageRow(state.pageError.orEmpty(), model::more) }
                }
            }
        }
        val headerCollapsed by remember(list) {
            derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 520 }
        }
        BackHandler(enabled = state.editing) { model.finishEditing() }
        BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }
        if (selectedTracks.isNotEmpty()) {
            val isLikedMusic = kind == CollectionKind.PLAYLIST && isLikedMusicPlaylist(id)
            TrackSelectionTopBar(
                tracks = selectedTracks,
                downloads = selectedDownloads,
                music = music,
                clear = { selected = emptySet() },
                containerColor = page,
                canLike = !isLikedMusic,
                remove = remove,
            )
        } else {
            DetailTopBar(
                title = if (state.editing) "Edit order" else details?.title.orEmpty(),
                collapsed = headerCollapsed || state.editing,
                onBack = { if (state.editing) model.finishEditing() else onBack() },
                containerColor = page,
                backIcon = Icons.AutoMirrored.Filled.ArrowBack,
                backDescription = if (state.editing) "Finish editing" else "Back",
                trailing = if (state.editing) ({
                    GlassChip("Done", selected = true) { model.finishEditing() }
                }) else null,
            )
        }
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
    playlistKey: String?,
    export: ((org.ytm.app.core.PlaylistExport) -> Unit)?,
    pinCard: Card?,
    resume: @Composable () -> Unit,
    save: (Boolean) -> Unit,
    savingLibrary: Boolean,
    addSimilar: (() -> Unit)?,
    edit: EditOrder,
    shareIt: () -> Unit,
) {
    val actions = LocalSongActions.current
    val requestNotifications = LocalDownloadNotificationPermission.current
    val hideExplicit = LocalHideExplicit.current
    val glass = LocalGlass.current
    BoxWithConstraints {
        HeaderBackdrop(details.thumbs, page)
        val canSavePlaylist = kind == CollectionKind.PLAYLIST && details.saveId != null
        val actionWidth = maxWidth - Dimens.gutter * 2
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
            if (edit.editing) {
                Text("Hold ☰ and drag a song to move it.", style = MaterialTheme.typography.bodyMedium,
                    color = glass.inkDim, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 18.dp))
                GlowButton("Done", Icons.Filled.Check, Modifier.padding(top = 12.dp), onClick = edit.finish)
            } else if (details.tracks.isNotEmpty() || hasMore) {
                FlowRow(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    PlayButton(details.tracks, details.tracks.visibleSongIndices(hideExplicit).firstOrNull() ?: 0, playlist,
                        enabled = playable.isNotEmpty(), single = !hasMore && playable.size == 1,
                        compact = canSavePlaylist && actionWidth < 350.dp, playlistKey = playlistKey)
                    GlassIconButton(Icons.Filled.Shuffle, "Shuffle", size = 48.dp, enabled = playable.isNotEmpty()) { actions.playShuffled(playable, playlist) }
                    val downloaded = LocalDownloadedSongs.current
                    val all = !hasMore && details.tracks.isNotEmpty() && details.tracks.all { it.id in downloaded }
                    val what = if (kind == CollectionKind.ALBUM) "album" else "playlist"
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        GlassIconButton(if (all) Icons.Filled.DownloadDone else Icons.Filled.Download,
                            if (all) "Every song of this $what is downloaded" else "Download $what", size = 48.dp,
                            tint = if (all) glass.glow else null) {
                            requestNotifications()
                            actions.download(details.tracks, playlist)
                        }
                        if (canSavePlaylist) {
                            PlaylistLibraryButton(details.savedInLibrary, savingLibrary) { save(!details.savedInLibrary) }
                        }
                    }
                    var more by remember { mutableStateOf(false) }
                    Box {
                        GlassIconButton(Icons.Filled.MoreHoriz, "More options", size = 48.dp) { more = true }
                        DropdownMenu(more, onDismissRequest = { more = false }) {
                            if (canSavePlaylist) {
                                val saved = details.savedInLibrary
                                DropdownMenuItem(text = { Text(if (saved) "Remove from library" else "Save to library") },
                                    leadingIcon = { Icon(if (saved) Icons.Filled.LibraryAddCheck else Icons.Filled.LibraryAdd, null) },
                                    enabled = !savingLibrary, onClick = { more = false; save(!saved) })
                            } else if (details.saveId != null) {
                                DropdownMenuItem(text = { Text("Save to library") }, leadingIcon = { Icon(Icons.Filled.LibraryAdd, null) }, enabled = !savingLibrary,
                                    onClick = { more = false; save(true) })
                                DropdownMenuItem(text = { Text("Remove from library") }, leadingIcon = { Icon(Icons.Filled.LibraryAddCheck, null) }, enabled = !savingLibrary,
                                    onClick = { more = false; save(false) })
                            }
                            DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Filled.Share, null) },
                                onClick = { more = false; shareIt() })
                            if (export != null) org.ytm.app.core.PlaylistExportItems(export) { more = false }
                            if (pinCard != null) org.ytm.app.core.HomePinItem(pinCard) { more = false }
                            if (addSimilar != null && playable.isNotEmpty()) {
                                DropdownMenuItem(text = { Text("Add 10 like these") }, enabled = !edit.preparing,
                                    onClick = { more = false; addSimilar() })
                            }
                            if (details.editable && (details.tracks.size > 1 || hasMore)) {
                                DropdownMenuItem(text = { Text(if (edit.preparing) "Loading the playlist…" else "Edit order") },
                                    leadingIcon = { Icon(Icons.Filled.SwapVert, null) }, enabled = !edit.preparing,
                                    onClick = { more = false; edit.start() })
                            }
                            if (details.sorts.isNotEmpty()) {
                                HorizontalDivider()
                                Text("Sort", style = MaterialTheme.typography.labelMedium, color = glass.inkFaint,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                                details.sorts.forEach { choice ->
                                    DropdownMenuItem(text = { Text(choice.name) },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, null) },
                                        trailingIcon = { if (choice.on) Icon(Icons.Filled.Check, "In use") },
                                        onClick = { more = false; edit.sort(choice) })
                                }
                            }
                        }
                    }
                }
            }
            if (!edit.editing && details.tracks.isEmpty() && !hasMore && canSavePlaylist) {
                PlaylistLibraryButton(details.savedInLibrary, savingLibrary, Modifier.padding(top = 12.dp)) {
                    save(!details.savedInLibrary)
                }
            }
            if (!edit.editing) resume()
            details.description?.takeIf(String::isNotBlank)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    color = glass.inkFaint, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp))
            }
        }
    }
}

@Composable
private fun PlaylistLibraryButton(saved: Boolean, saving: Boolean, modifier: Modifier = Modifier, action: () -> Unit) {
    val glass = LocalGlass.current
    val scale = remember { Animatable(1f) }
    var wasSaved by remember { mutableStateOf(saved) }
    LaunchedEffect(saved, glass.motion) {
        val justSaved = saved && !wasSaved
        wasSaved = saved
        scale.snapTo(if (justSaved && glass.motion) 0.82f else 1f)
        if (justSaved && glass.motion) scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy))
    }
    GlassIconButton(
        if (saved) Icons.Filled.LibraryAddCheck else Icons.Filled.LibraryAdd,
        if (saved) "Saved to library. Remove playlist" else "Save playlist to library",
        modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value },
        size = 48.dp, enabled = !saving, tint = glass.glow.takeIf { saved && !saving }, onClick = action,
    )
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
                    PlayButton(playable, 0, playlist)
                    GlassIconButton(Icons.Filled.Shuffle, "Shuffle", size = 48.dp) { actions.playShuffled(playable, playlist) }
                }
                if (details.channelId != null) {
                    GlassButton(if (details.subscribed) "Subscribed" else "Subscribe",
                        if (details.subscribed) Icons.Filled.Check else Icons.Filled.Add, onClick = subscribe)
                }
            }
        }
        // Top right, across from Back: Play, Shuffle, Subscribe and Share don't fit one phone-wide row.
        GlassIconButton(Icons.Filled.Share, "Share",
            Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(end = Dimens.gap, top = 4.dp), onClick = shareIt)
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

@Composable
private fun ArtistSocialsSection(
    socials: org.ytm.app.core.ArtistSocials,
    onOpenUrl: (String) -> Unit,
) {
    val glass = LocalGlass.current
    Column(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 4.dp)) {
        Text(
            "Official & socials",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = glass.ink,
            modifier = Modifier.padding(horizontal = Dimens.gutter, vertical = 6.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = Dimens.gutter),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            socials.instagramUrl?.let { url ->
                item(key = "ig") {
                    GlassChip("Instagram · @${socials.instagramHandle}", selected = false) { onOpenUrl(url) }
                }
            }
            socials.twitterUrl?.let { url ->
                item(key = "x") {
                    GlassChip("X · @${socials.twitterHandle}", selected = false) { onOpenUrl(url) }
                }
            }
            socials.websiteUrl?.let { url ->
                item(key = "web") {
                    GlassChip("Official website", selected = false) { onOpenUrl(url) }
                }
            }
        }
    }
}

@Composable
private fun ArtistInstagramSection(feed: ArtistInstagramFeed, onOpenUrl: (String) -> Unit) {
    val glass = LocalGlass.current
    val instaGradient = remember {
        Brush.linearGradient(listOf(Color(0xFFF58529), Color(0xFFDD2A7B), Color(0xFF8134AF)))
    }
    Column(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 8.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.gutter, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(instaGradient)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(glass.page),
                contentAlignment = Alignment.Center,
            ) {
                val pic = feed.profilePicUrl
                if (!pic.isNullOrBlank()) {
                    Artwork(
                        thumbs = listOf(Thumb(pic, 0u, 0u)),
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape,
                    )
                } else {
                    Icon(Icons.Filled.PhotoCamera, null, Modifier.size(16.dp), tint = glass.ink)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "On Instagram",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = glass.ink,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "@${feed.username}",
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.inkDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (feed.isVerified) {
                        Icon(
                            Icons.Filled.Verified,
                            contentDescription = "Verified",
                            modifier = Modifier.size(13.dp),
                            tint = Color(0xFF3897F0),
                        )
                    }
                }
            }
            GlassChip("Profile", selected = false) { onOpenUrl(feed.profileUrl) }
        }
        val openReel = org.ytm.app.core.LocalOpenReel.current
        LazyRow(
            contentPadding = PaddingValues(horizontal = Dimens.gutter),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(feed.posts, key = { it.id }) { post ->
                ArtistInstagramCard(
                    post,
                    onClick = {
                        if (post.isVideo && openReel != null) {
                            openReel(post.url, feed.fullName, post.videoUrl)
                        } else {
                            onOpenUrl(post.url)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun ArtistInstagramCard(post: ArtistInstagramPost, onClick: () -> Unit) {
    val glass = LocalGlass.current
    Column(
        modifier = Modifier
            .width(176.dp)
            .clip(Shapes.card)
            .glassFill(Shapes.card)
            .border(1.dp, glass.hairline, Shapes.card)
            .clickable(onClick = onClick),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            Artwork(
                thumbs = listOf(Thumb(post.thumbnailUrl, 0u, 0u)),
                modifier = Modifier.matchParentSize(),
                shape = RectangleShape,
            )
            Box(
                Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.65f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.58f),
                        ),
                    ),
            )
            if (post.isVideo) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(5.dp),
                ) {
                    Icon(Icons.Filled.PlayArrow, "Reel", Modifier.size(14.dp), tint = Color.White)
                }
            }
            if (post.likeCount > 0) {
                Row(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.52f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Filled.Favorite, null, Modifier.size(11.dp), tint = Color(0xFFFF5A79))
                    Text(
                        compact(post.likeCount.toULong()),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                    )
                }
            }
            Icon(
                Icons.Filled.OpenInNew,
                contentDescription = null,
                modifier = Modifier.align(Alignment.BottomEnd).padding(9.dp).size(13.dp),
                tint = Color.White.copy(alpha = 0.78f),
            )
        }
        if (post.caption.isNotBlank()) {
            Text(
                text = post.caption,
                style = MaterialTheme.typography.bodySmall,
                color = glass.inkDim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}
