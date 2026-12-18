package org.ytm.app.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.MilitaryTech
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryMusic
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import org.ytm.app.core.DetailTopBar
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
    /** One of [CURATED]'s collections, by its id. */
    data class Curated(val id: String) : BrowseDestination
}

/**
 * A collection built from YouTube Music playlists: charts and award lists published as
 * playlists (by YouTube Music, labels or listeners), found by search. Each shelf is one
 * search; the page says the playlists are YouTube Music's, not the charts' own data.
 */
internal data class CuratedCollection(
    val id: String,
    val title: String,
    val subtitle: String,
    val hue: Float,
    val icon: ImageVector,
    /** Shelf title to the search that fills it. */
    val shelves: List<Pair<String, String>>,
    /**
     * YouTube Music's own playlists: a shelf keeps the playlists YouTube Music made, when its
     * search finds any, before the ones by labels and listeners.
     */
    val official: Boolean = false,
)

private val year = java.time.Year.now().value

/** Playlists made by YouTube Music itself, by kind of listening. Shown under "From YouTube Music". */
internal val OFFICIAL = listOf(
    CuratedCollection("ytm-hits", "Hits & new music", "The Hit List, Released, the Hotlists", 150f, Icons.Filled.Star, listOf(
        "The Hit List" to "The Hit List YouTube Music",
        "Released · new this week" to "Released YouTube Music new music this week",
        "Pop Hotlist" to "Pop Hotlist YouTube Music",
        "Hip-Hop Hotlist" to "Hip Hop Hotlist YouTube Music",
        "Indie Hotlist" to "Indie Hotlist YouTube Music",
        "Country Hotlist" to "Country Hotlist YouTube Music",
        "Dance & Electronic" to "Dance Electronic hits YouTube Music",
    ), official = true),
    CuratedCollection("ytm-india", "India", "Bollywood, Punjabi, South Indian hits", 25f, Icons.Filled.Public, listOf(
        "Bollywood hits" to "Bollywood hits YouTube Music",
        "Trending in India" to "Trending India YouTube Music",
        "Punjabi hits" to "Punjabi hits YouTube Music",
        "Tamil hits" to "Tamil hits YouTube Music",
        "Telugu hits" to "Telugu hits YouTube Music",
        "Malayalam hits" to "Malayalam hits YouTube Music",
        "Hindi romance" to "Hindi romantic songs YouTube Music",
        "Indie India" to "Indian indie YouTube Music",
    ), official = true),
    CuratedCollection("ytm-world", "Around the world", "K-pop, Latin, Afrobeats and more", 180f, Icons.Filled.Language, listOf(
        "K-pop" to "K-Pop hits YouTube Music",
        "Latin" to "Latin hits YouTube Music",
        "Afrobeats" to "Afrobeats hits YouTube Music",
        "J-pop" to "J-Pop hits YouTube Music",
        "Arabic" to "Arabic hits YouTube Music",
        "UK" to "UK hits YouTube Music",
    ), official = true),
    CuratedCollection("ytm-moods", "Moods", "Chill, focus, workout, sleep, party", 300f, Icons.Filled.SelfImprovement, listOf(
        "Chill" to "Chill vibes YouTube Music",
        "Feel good" to "Feel good YouTube Music",
        "Focus" to "Focus music YouTube Music",
        "Workout" to "Workout YouTube Music",
        "Party" to "Party hits YouTube Music",
        "Romance" to "Love songs YouTube Music",
        "Sleep" to "Sleep music YouTube Music",
        "Commute" to "Commute YouTube Music",
    ), official = true),
    CuratedCollection("ytm-decades", "Decades", "Hits from the 70s to the 2010s", 60f, Icons.Filled.History, listOf(
        "2010s" to "2010s hits YouTube Music",
        "2000s" to "2000s hits YouTube Music",
        "90s" to "90s hits YouTube Music",
        "80s" to "80s hits YouTube Music",
        "70s" to "70s hits YouTube Music",
        "Classic rock" to "Classic rock YouTube Music",
    ), official = true),
    CuratedCollection("ytm-genres", "Genres", "Rock, R&B, jazz, classical, lo-fi", 230f, Icons.Filled.LibraryMusic, listOf(
        "Rock" to "Rock hits YouTube Music",
        "R&B" to "R&B hits YouTube Music",
        "Rap" to "Rap hits YouTube Music",
        "Jazz" to "Jazz classics YouTube Music",
        "Classical" to "Classical essentials YouTube Music",
        "Lo-fi" to "Lo-fi beats YouTube Music",
        "Acoustic" to "Acoustic YouTube Music",
        "Metal" to "Metal YouTube Music",
    ), official = true),
)

internal val CURATED = listOf(
    CuratedCollection("billboard", "Billboard charts", "Hot 100, Billboard 200, Global 200", 4f, Icons.AutoMirrored.Filled.TrendingUp, listOf(
        "Billboard Hot 100" to "Billboard Hot 100 this week",
        "Billboard 200" to "Billboard 200 top albums",
        "Billboard Global 200" to "Billboard Global 200",
        "Hot R&B / Hip-Hop" to "Billboard Hot R&B Hip-Hop Songs",
        "Hot Country" to "Billboard Hot Country Songs",
        "Year-end Hot 100" to "Billboard year end Hot 100 ${year - 1}",
    )),
    CuratedCollection("grammys", "Grammy Awards", "Winners and nominees", 44f, Icons.Filled.EmojiEvents, listOf(
        "Nominees · $year" to "Grammy nominees $year",
        "Winners · ${year - 1}" to "Grammy winners ${year - 1}",
        "Record of the Year" to "Grammy Record of the Year winners",
        "Album of the Year" to "Grammy Album of the Year winners",
        "Best New Artist" to "Grammy Best New Artist winners",
    )),
    CuratedCollection("awards", "More awards", "Oscars, BRITs, VMAs, Billboard Music Awards", 280f, Icons.Filled.MilitaryTech, listOf(
        "Oscar · Best Original Song" to "Oscar best original song winners",
        "BRIT Awards" to "BRIT Awards winners",
        "MTV Video Music Awards" to "MTV VMA winners",
        "Billboard Music Awards" to "Billboard Music Awards winners",
        "American Music Awards" to "American Music Awards winners",
    )),
    CuratedCollection("most", "Most played ever", "The most-streamed songs and most-viewed videos", 200f, Icons.Filled.Whatshot, listOf(
        "Most streamed songs" to "most streamed songs of all time",
        "Most viewed music videos" to "most viewed music videos of all time",
        "Biggest songs of $year" to "biggest songs of $year",
        "Biggest songs of ${year - 1}" to "biggest songs of ${year - 1}",
    )),
    CuratedCollection("soundtracks", "TV & film soundtracks", "Official playlists for shows, films and musicals", 330f, Icons.Filled.Movie, listOf(
        "TV series" to "official soundtrack TV series",
        "Streaming originals" to "original series soundtrack official playlist",
        "Films" to "official movie soundtrack",
        "Musicals" to "original cast recording musical",
        "Anime" to "anime opening theme songs",
        "Video games" to "video game soundtrack official",
    )),
)

internal fun curated(id: String) = (CURATED + OFFICIAL).first { it.id == id }

/** YouTube Music's own playlists first (its name is in their subtitle), then the rest as found. */
internal fun officialFirst(cards: List<Card>): List<Card> =
    cards.sortedByDescending { it.subtitle.contains("YouTube Music", ignoreCase = true) }

/** What a curated page holds: each shelf's title and the playlists its search found. */
internal data class CuratedPage(val shelves: List<Pair<String, List<Card>>>)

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
        Row(Modifier.padding(horizontal = Dimens.gutter).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FeatureTile("Charts", "Top songs right now", Icons.AutoMirrored.Filled.TrendingUp, 350f, Modifier.weight(1f)) {
                open(BrowseDestination.Charts)
            }
            FeatureTile("New releases", "Albums and singles", Icons.Filled.NewReleases, 265f, Modifier.weight(1f)) {
                open(BrowseDestination.NewReleases)
            }
        }
    }
    item { SectionHeader("From YouTube Music") }
    items(OFFICIAL.chunked(2), key = { "official-" + it.first().id }) { pair ->
        Row(Modifier.padding(horizontal = Dimens.gutter, vertical = 5.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            pair.forEach { c -> FeatureTile(c.title, c.subtitle, c.icon, c.hue, Modifier.weight(1f)) { open(BrowseDestination.Curated(c.id)) } }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    item { SectionHeader("Charts & awards") }
    items(CURATED.chunked(2), key = { "curated-" + it.first().id }) { pair ->
        Row(Modifier.padding(horizontal = Dimens.gutter, vertical = 5.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            pair.forEach { c -> FeatureTile(c.title, c.subtitle, c.icon, c.hue, Modifier.weight(1f)) { open(BrowseDestination.Curated(c.id)) } }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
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
                Row(Modifier.padding(horizontal = Dimens.gutter, vertical = 5.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
        // Grows to fit its words instead of cutting them; the row keeps both tiles the same height.
        modifier.fillMaxHeight().heightIn(min = 112.dp).clip(Shapes.card).background(Brush.linearGradient(listOf(a, b)))
            .pressable(onClick = open).padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(icon, null, Modifier.size(26.dp), tint = Color.White)
        Column(Modifier.padding(top = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f),
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A category: a dark glass tile with its colour as a stripe and glow, as YouTube Music draws them. */
@Composable
private fun MoodTile(mood: Mood, modifier: Modifier, open: () -> Unit) {
    val color = moodColor(mood)
    val glass = LocalGlass.current
    Row(
        modifier.fillMaxHeight().heightIn(min = 64.dp).clip(Shapes.card)
            .background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.55f), color.copy(alpha = 0.12f), glass.fill)))
            .pressable(onClick = open),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(6.dp).fillMaxHeight().background(color))
        Text(mood.title, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.titleSmall,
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
                    is BrowseDestination.Curated -> {
                        val collection = curated(destination.id)
                        // Every shelf at once; one that fails or finds nothing is left out.
                        CuratedPage(kotlinx.coroutines.coroutineScope {
                            collection.shelves.map { (title, query) ->
                                async {
                                    val found = runCatching { client.findPlaylists(query) }.getOrNull().orEmpty()
                                    title to (if (collection.official) officialFirst(found) else found).take(12)
                                }
                            }.awaitAll()
                        }.filter { it.second.isNotEmpty() })
                    }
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
        is BrowseDestination.Curated -> (CURATED + OFFICIAL).firstOrNull { it.id == destination.id }?.title.orEmpty()
    }
    val listState = rememberLazyListState()
    val collapsed by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 80 }
    }
    Box(Modifier.fillMaxSize()) {
        androidx.compose.foundation.lazy.LazyColumn(state = listState, contentPadding = chromePadding()) {
            item { Spacer(Modifier.height(52.dp)) }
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
                    is CuratedPage -> {
                        item {
                            Text("Playlists on YouTube Music, published by YouTube Music, labels and listeners. " +
                                "They're matched by name, so check a playlist's owner and date.",
                                Modifier.padding(horizontal = Dimens.gutter, vertical = 4.dp),
                                style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.inkDim)
                        }
                        if (value.shelves.isEmpty()) item { MessageRow("Couldn't find these playlists right now.", model::refresh) }
                        value.shelves.forEach { (title, cards) -> item(key = title) { CardShelf(title, cards, onTarget) } }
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
        DetailTopBar(title, collapsed = collapsed, onBack = back)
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
