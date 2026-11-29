package org.ytm.app.collection

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.SectionTitle
import org.ytm.app.core.LocalHideExplicit
import org.ytm.app.core.LocalSongActions
import org.ytm.app.core.LocalDownloadNotificationPermission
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
) {
    val model = viewModel(key = "${kind.name}:$id") { CollectionViewModel(music, kind, id) }
    val hideExplicit = LocalHideExplicit.current
    val actions = LocalSongActions.current
    val requestNotifications = LocalDownloadNotificationPermission.current
    val state by model.state.collectAsStateWithLifecycle()
    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
        when (val result = state.content) {
            LoadState.Loading -> item { LoadingRow() }
            is LoadState.Failed -> item { MessageRow(result.message, model::refresh) }
            is LoadState.Ready -> {
                val details = result.value
                item {
                    Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (details.thumbs.isNotEmpty()) {
                            Artwork(details.thumbs, Modifier.padding(start = 20.dp).size(180.dp), round = kind == CollectionKind.ARTIST)
                        }
                        ScreenHeading(details.title, details.subtitle)
                        if (kind != CollectionKind.ARTIST && (details.tracks.isNotEmpty() || state.hasMore)) {
                            TextButton(onClick = {
                                requestNotifications()
                                actions.download(details.tracks, id.takeIf { kind == CollectionKind.PLAYLIST && state.hasMore })
                            }) { Text(if (kind == CollectionKind.ALBUM) "Download album" else "Download playlist") }
                        }
                        details.description?.takeIf(String::isNotBlank)?.let { MessageRow(it) }
                    }
                }
                if (details.tracks.visibleSongIndices(hideExplicit).isNotEmpty()) {
                    item { SectionTitle(details.tracksTitle) }
                    items(details.tracks.visibleSongIndices(hideExplicit)) { index ->
                        TrackRow(
                            details.tracks, index,
                            playlist = id.takeIf { kind == CollectionKind.PLAYLIST && state.hasMore },
                            editablePlaylist = id.takeIf { kind == CollectionKind.PLAYLIST && details.editable },
                            setId = details.setIds.getOrNull(index),
                        )
                    }
                }
                details.topPlaylist?.let { id ->
                    item {
                        TextButton(onClick = { onTarget(Target.Playlist(id)) }, modifier = Modifier.padding(start = 12.dp)) {
                            Text("See all songs")
                        }
                    }
                }
                details.groups.filter { it.second.isNotEmpty() }.forEach { (title, cards) ->
                    item { CardShelf(title, cards, onTarget) }
                }
                if (details.tracks.visibleSongIndices(hideExplicit).isEmpty() && details.groups.all { it.second.isEmpty() } && !state.hasMore) {
                    item { MessageRow("No tracks or collections to show.") }
                }
                if (state.paging) item { LoadingRow() }
                else if (state.pageError != null) item { MessageRow(state.pageError.orEmpty(), model::more) }
                else if (state.hasMore) item {
                    TextButton(onClick = model::more, modifier = Modifier.padding(start = 12.dp)) { Text("Load more") }
                }
            }
        }
    }
}
