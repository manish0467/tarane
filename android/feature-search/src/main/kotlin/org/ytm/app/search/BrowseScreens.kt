package org.ytm.app.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.ytm.app.core.CardShelf
import org.ytm.app.core.Dimens
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LoadState
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.LocalSongActions
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.QuickPicksGrid
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.SectionHeader
import org.ytm.app.core.Shapes
import org.ytm.app.core.SkeletonRows
import org.ytm.app.core.SkeletonShelf
import org.ytm.app.core.TrackRow
import org.ytm.app.core.chromePadding
import org.ytm.app.core.load
import org.ytm.app.core.pressable
import org.ytm.app.core.skeleton
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.Mood
import uniffi.ytm_ffi.MoodGroup
import uniffi.ytm_ffi.ShelfKind
import uniffi.ytm_ffi.Target
import org.ytm.app.core.Artwork

/** Where Browse leads: the charts, new releases, or one Moods & genres category. */
sealed interface BrowseDestination {
    data object Charts : BrowseDestination
    data object NewReleases : BrowseDestination
    data class Category(val params: String, val title: String) : BrowseDestination
}

/** A colour for a category: YouTube Music's stripe colour, or a hue from its name when it gives none. */
private fun moodColor(mood: Mood): Color =
    if (mood.color != 0u) Color(mood.color.toInt()).copy(alpha = 1f)
    else Color.hsv((mood.title.hashCode().mod(360)).toFloat(), 0.6f, 0.75f)

/** The Browse part of an empty search page: Charts and New releases, then Moods & genres. */
internal fun androidx.compose.foundation.lazy.LazyListScope.browse(
    groups: LoadState<List<MoodGroup>>?,
    open: (BrowseDestination) -> Unit,
    retry: () -> Unit,
) {
    item { SectionHeader("Browse") }
    item {
        Row(Modifier.padding(horizontal = Dimens.gutter), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FeatureTile("Charts", "Top songs right now", Icons.AutoMirrored.Filled.TrendingUp, 350f, Modifier.weight(1f)) {
                open(BrowseDestination.Charts)
            }
            FeatureTile("New releases", "Albums and singles", Icons.Filled.NewReleases, 265f, Modifier.weight(1f)) {
                open(BrowseDestination.NewReleases)
            }
        }
    }
    when (groups) {
        null, LoadState.Loading -> item {
            Column(Modifier.padding(Dimens.gutter), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(3) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.weight(1f).height(72.dp).skeleton(Shapes.card))
                        Box(Modifier.weight(1f).height(72.dp).skeleton(Shapes.card))
                    }
                }
            }
        }
        is LoadState.Failed -> item { MessageRow(groups.message, retry) }
        is LoadState.Ready -> groups.value.forEach { group ->
            item(key = "mood-${group.title}") { SectionHeader(group.title) }
            items(group.moods.chunked(2), key = { "mood-${group.title}-${it.first().params}" }) { pair ->
                Row(Modifier.padding(horizontal = Dimens.gutter, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { mood -> MoodTile(mood, Modifier.weight(1f)) { open(BrowseDestination.Category(mood.params, mood.title)) } }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun FeatureTile(title: String, subtitle: String, icon: ImageVector, hue: Float, modifier: Modifier, open: () -> Unit) {
    val a = Color.hsv(hue, 0.78f, 0.88f)
    val b = Color.hsv((hue + 40f) % 360f, 0.85f, 0.42f)
    Column(
        modifier.height(112.dp).clip(Shapes.card).background(Brush.linearGradient(listOf(a, b)))
            .pressable(onClick = open).padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(icon, null, Modifier.size(26.dp), tint = Color.White)
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f), maxLines = 1)
        }
    }
}

/** A category: a dark glass tile with its colour as a stripe and glow, as YouTube Music draws them. */
@Composable
private fun MoodTile(mood: Mood, modifier: Modifier, open: () -> Unit) {
    val color = moodColor(mood)
    val glass = LocalGlass.current
    Row(
        modifier.height(64.dp).clip(Shapes.card)
            .background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.55f), color.copy(alpha = 0.12f), glass.fill)))
            .pressable(onClick = open),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(6.dp).fillMaxHeight().background(color))
        Text(mood.title, Modifier.padding(horizontal = 14.dp), style = MaterialTheme.typography.titleSmall,
            color = glass.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

private class BrowseViewModel(private val music: MusicRepository, private val destination: BrowseDestination) : ViewModel() {
    val state = MutableStateFlow<LoadState<Any>>(LoadState.Loading)

    init { refresh() }

    fun refresh() {
        state.value = LoadState.Loading
        viewModelScope.launch {
            state.value = load {
                val client = music.client()
                when (destination) {
                    BrowseDestination.Charts -> client.charts()
                    BrowseDestination.NewReleases -> client.newReleases()
                    is BrowseDestination.Category -> client.mood(destination.params)
                }
            }
        }
    }
}

/** A Browse page: the charts, new releases, or one category's playlists. */
@Composable
fun BrowseScreen(music: MusicRepository, destination: BrowseDestination, onTarget: (Target) -> Unit, back: () -> Unit) {
    val model = viewModel(key = destination.toString()) { BrowseViewModel(music, destination) }
    val state by model.state.collectAsStateWithLifecycle()
    val title = when (destination) {
        BrowseDestination.Charts -> "Charts"
        BrowseDestination.NewReleases -> "New releases"
        is BrowseDestination.Category -> destination.title
    }
    Box(Modifier.fillMaxSize()) {
        androidx.compose.foundation.lazy.LazyColumn(contentPadding = chromePadding()) {
            item { Spacer(Modifier.height(48.dp)) }
            item { ScreenHeading(title) }
            when (val result = state) {
                LoadState.Loading -> item { Column { SkeletonShelf(); SkeletonRows(5) } }
                is LoadState.Failed -> item { MessageRow(result.message, model::refresh) }
                is LoadState.Ready -> when (val value = result.value) {
                    is uniffi.ytm_ffi.Charts -> {
                        if (value.top.isNotEmpty()) {
                            item {
                                val actions = LocalSongActions.current
                                Row(Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp)) {
                                    GlowButton("Play the top songs", Icons.AutoMirrored.Filled.TrendingUp) { actions.play(value.top, 0) }
                                }
                            }
                            item { SectionHeader("Top songs") }
                            items(value.top.indices.toList()) { index -> TrackRow(value.top, index, number = index + 1) }
                        }
                        if (value.playlists.isNotEmpty()) item { CardShelf("Chart playlists", value.playlists, onTarget) }
                    }
                    is uniffi.ytm_ffi.MoodPage -> value.shelves.forEach { shelf ->
                        when (val kind = shelf.kind) {
                            is ShelfKind.Cards -> if (kind.cards.isNotEmpty()) item { CardShelf(shelf.title, kind.cards, onTarget) }
                            is ShelfKind.Songs -> if (kind.tracks.isNotEmpty()) item { QuickPicksGrid(shelf.title, kind.tracks) }
                        }
                    }
                    is List<*> -> {
                        val cards = value.filterIsInstance<Card>()
                        if (cards.isEmpty()) item { MessageRow("Nothing new right now.") }
                        items(cards.chunked(2)) { pair ->
                            Row(Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                pair.forEach { card -> ReleaseCard(card, Modifier.weight(1f)) { onTarget(card.target) } }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }
        GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back",
            Modifier.statusBarsPadding().padding(start = Dimens.gap, top = 4.dp), onClick = back)
    }
}

@Composable
private fun ReleaseCard(card: Card, modifier: Modifier, open: () -> Unit) {
    val glass = LocalGlass.current
    Column(modifier.pressable(onClick = open)) {
        Artwork(card.thumbs, Modifier.fillMaxWidth().aspectRatio(1f), shape = Shapes.card)
        Text(card.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
            color = glass.ink, modifier = Modifier.padding(top = 8.dp))
        if (card.subtitle.isNotBlank()) Text(card.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
    }
}
