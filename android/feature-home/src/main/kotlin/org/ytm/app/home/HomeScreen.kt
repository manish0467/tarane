package org.ytm.app.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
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
import org.ytm.app.core.CardShelf
import org.ytm.app.core.chromePadding
import org.ytm.app.core.LoadMoreWhenNearEnd
import androidx.compose.foundation.lazy.rememberLazyListState
import org.ytm.app.core.Dimens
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

@Composable
fun HomeScreen(music: MusicRepository, onTarget: (Target) -> Unit, headerAction: (@Composable () -> Unit)? = null) {
    val model = viewModel { HomeViewModel(music) }
    val hideExplicit = LocalHideExplicit.current
    val state by model.state.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val loaded = (state.content as? LoadState.Ready)?.value
    LoadMoreWhenNearEnd(list, enabled = loaded?.continuation != null && !state.paging && state.pageError == null, load = model::more)
    LazyColumn(state = list, contentPadding = chromePadding()) {
        item { ScreenHeading("Home", action = headerAction) }
        when (val result = state.content) {
            LoadState.Loading -> item { LoadingRow() }
            is LoadState.Failed -> item { MessageRow(result.message) { model.refresh() } }
            is LoadState.Ready -> {
                val page = result.value
                if (page.chips.isNotEmpty()) item {
                    LazyRow(contentPadding = PaddingValues(horizontal = Dimens.gutter)) {
                        items(page.chips) { chip ->
                            FilterChip(
                                selected = chip.selected,
                                onClick = { model.refresh(chip.params) },
                                label = { Text(chip.title) },
                                modifier = Modifier.padding(end = 8.dp),
                            )
                        }
                    }
                }
                if (page.shelves.isEmpty()) item { MessageRow("No music to show here yet.") }
                page.shelves.forEach { shelf ->
                    when (val kind = shelf.kind) {
                        is ShelfKind.Cards -> if (kind.cards.isNotEmpty()) item {
                            CardShelf(shelf.title, kind.cards, onTarget)
                        }
                        is ShelfKind.Songs -> if (kind.tracks.visibleSongIndices(hideExplicit).isNotEmpty()) {
                            item { SectionTitle(shelf.title) }
                            items(kind.tracks.visibleSongIndices(hideExplicit)) { index -> TrackRow(kind.tracks, index) }
                        }
                    }
                }
                if (state.paging) item { LoadingRow() }
                else if (state.pageError != null) item { MessageRow(state.pageError.orEmpty(), model::more) }

            }
        }
    }
}
