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
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.ExperimentalMaterial3Api
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.border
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
import org.ytm.app.core.GlassChip
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LoadState
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.LocalSongActions
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ProfileProvider
import org.ytm.app.core.QuickPicksGrid
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.SectionHeader
import org.ytm.app.core.Shapes
import org.ytm.app.core.SkeletonRows
import org.ytm.app.core.SkeletonShelf
import org.ytm.app.core.TaraneSheet
import org.ytm.app.core.TrackRow
import org.ytm.app.core.chromePadding
import org.ytm.app.core.load
import org.ytm.app.core.pressable
import org.ytm.app.core.skeleton
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.Country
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

/** Regional spotlight tile tailored to the active ISO country code (gl), never hardcoded to one market. */
internal fun regionalSpotlight(
    countryCode: String,
    countryName: String? = null,
    isSpotify: Boolean = false,
): CuratedCollection {
    val code = countryCode.trim().uppercase()
    val suffix = if (isSpotify) "" else " YouTube Music"
    val (title, subtitle, hue, shelves) = when (code) {
        "IN" -> Quad(
            "India",
            "Bollywood, Punjabi, South Indian hits",
            25f,
            listOf(
                "Bollywood hits" to "Bollywood hits$suffix",
                "Trending in India" to "Trending India$suffix",
                "Punjabi hits" to "Punjabi hits$suffix",
                "Tamil hits" to "Tamil hits$suffix",
                "Telugu hits" to "Telugu hits$suffix",
                "Malayalam hits" to "Malayalam hits$suffix",
                "Hindi romance" to "Hindi romantic songs$suffix",
                "Indie India" to "Indian indie$suffix",
            ),
        )
        "US" -> Quad(
            "United States",
            "Pop, hip-hop, country, R&B & viral hits",
            215f,
            listOf(
                "Top in the US" to "Top hits USA$suffix",
                "Hip-Hop & Rap" to "Hip hop hits USA$suffix",
                "Pop Rising" to "Pop hits USA$suffix",
                "Country hits" to "Country hits$suffix",
                "R&B essentials" to "R&B hits$suffix",
                "US Viral" to "Viral hits USA$suffix",
            ),
        )
        "GB" -> Quad(
            "United Kingdom",
            "UK chart, grime, indie & dance hits",
            345f,
            listOf(
                "UK Top Hits" to "UK top hits$suffix",
                "UK Rap & Grime" to "UK rap grime$suffix",
                "UK Indie" to "UK indie hits$suffix",
                "UK Dance" to "UK dance hits$suffix",
                "BBC Radio favorites" to "UK pop radio hits$suffix",
            ),
        )
        "JP" -> Quad(
            "Japan",
            "J-Pop, anime, city pop & J-Rock",
            335f,
            listOf(
                "J-Pop hits" to "J-Pop hits$suffix",
                "Trending in Japan" to "Trending Japan$suffix",
                "Anime songs" to "Anime hits$suffix",
                "City Pop" to "City pop Japan$suffix",
                "J-Rock" to "J-Rock hits$suffix",
            ),
        )
        "KR" -> Quad(
            "South Korea",
            "K-Pop, K-R&B, K-Hip-Hop & OSTs",
            290f,
            listOf(
                "K-Pop hits" to "K-Pop hits$suffix",
                "Trending in Korea" to "Trending Korea$suffix",
                "K-R&B & Chill" to "K-R&B chill$suffix",
                "K-Hip-Hop" to "Korean hip hop$suffix",
                "K-Drama OSTs" to "K-Drama OST$suffix",
            ),
        )
        "BR" -> Quad(
            "Brazil",
            "Sertanejo, funk, MPB & pop hits",
            140f,
            listOf(
                "Top Brazil" to "Top Brazil hits$suffix",
                "Sertanejo" to "Sertanejo hits$suffix",
                "Funk" to "Funk Brasil hits$suffix",
                "MPB" to "MPB classics$suffix",
                "Pagode & Samba" to "Pagode samba hits$suffix",
            ),
        )
        "MX", "ES", "CO", "AR" -> {
            val label = countryName?.takeIf { it.isNotBlank() } ?: when (code) {
                "MX" -> "Mexico"
                "ES" -> "Spain"
                "CO" -> "Colombia"
                else -> "Argentina"
            }
            Quad(
                label,
                "Latin, reggaeton, pop & local hits",
                12f,
                listOf(
                    "Top in $label" to "Top hits $label$suffix",
                    "Reggaeton & Urbano" to "Reggaeton urbano hits$suffix",
                    "Latin Pop" to "Latin pop hits$suffix",
                    "Regional & Local" to "$label regional hits$suffix",
                    "Latin Rock & Indie" to "Latin indie rock$suffix",
                ),
            )
        }
        "DE" -> Quad(
            "Germany",
            "Deutschrap, pop, dance & indie",
            48f,
            listOf(
                "Top Germany" to "Top hits Germany$suffix",
                "Deutschrap" to "Deutschrap hits$suffix",
                "German Pop" to "German pop hits$suffix",
                "Club & Electronic" to "Electronic dance Germany$suffix",
            ),
        )
        "FR" -> Quad(
            "France",
            "Chanson, rap français, pop & electro",
            225f,
            listOf(
                "Top France" to "Top hits France$suffix",
                "Rap Français" to "Rap francais hits$suffix",
                "French Pop" to "French pop hits$suffix",
                "French Touch & Electro" to "French electronic hits$suffix",
            ),
        )
        "NG", "ZA" -> {
            val label = countryName?.takeIf { it.isNotBlank() } ?: if (code == "NG") "Nigeria" else "South Africa"
            Quad(
                label,
                "Afrobeats, amapiano & local hits",
                155f,
                listOf(
                    "Top in $label" to "Top hits $label$suffix",
                    "Afrobeats" to "Afrobeats hits$suffix",
                    "Amapiano" to "Amapiano hits$suffix",
                    "Afro-fusion & R&B" to "Afro R&B hits$suffix",
                ),
            )
        }
        "AU" -> Quad(
            "Australia",
            "Aussie pop, indie, rock & dance",
            190f,
            listOf(
                "Top Australia" to "Top hits Australia$suffix",
                "Aussie Indie" to "Australian indie hits$suffix",
                "Aussie Hip-Hop" to "Australian hip hop$suffix",
                "Dance & Chill" to "Australia dance hits$suffix",
            ),
        )
        "CA" -> Quad(
            "Canada",
            "Canadian pop, hip-hop, indie & French hits",
            0f,
            listOf(
                "Top Canada" to "Top hits Canada$suffix",
                "Canadian Hip-Hop & R&B" to "Canadian hip hop R&B$suffix",
                "Canadian Indie" to "Canadian indie hits$suffix",
                "Francophone hits" to "French Canadian hits$suffix",
            ),
        )
        else -> {
            val label = countryName?.takeIf { it.isNotBlank() } ?: if (code.isNotEmpty() && code != "ZZ") code else "Local hits"
            val queryRegion = if (code.isNotEmpty() && code != "ZZ") label else "Global"
            Quad(
                label,
                "Trending & local hits",
                195f,
                listOf(
                    "Trending in $label" to "Trending $queryRegion hits$suffix",
                    "Top songs" to "Top songs $queryRegion$suffix",
                    "Viral hits" to "Viral hits $queryRegion$suffix",
                    "Local favorites" to "$queryRegion popular music$suffix",
                ),
            )
        }
    }
    return CuratedCollection("regional", title, subtitle, hue, Icons.Filled.Public, shelves, official = true)
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

/** Playlists tailored to the active provider (Spotify or YouTube Music) and country. */
internal fun officialCollections(
    isSpotify: Boolean,
    countryCode: String,
    countryName: String? = null,
): List<CuratedCollection> {
    val regional = regionalSpotlight(countryCode, countryName, isSpotify)
    if (isSpotify) {
        return listOf(
            CuratedCollection("sp-hits", "Hits & new music", "Today's Top Hits, New Music Friday, Global 50", 142f, Icons.Filled.Star, listOf(
                "Today's Top Hits" to "Today's Top Hits",
                "New Music Friday" to "New Music Friday",
                "Global Top 50" to "Top 50 Global",
                "RapCaviar" to "RapCaviar",
                "Pop Rising" to "Pop Rising",
                "Viral 50" to "Viral 50 Global",
            ), official = true),
            regional,
            CuratedCollection("sp-world", "Around the world", "K-pop, Latin, Afrobeats, J-pop, Bollywood & more", 180f, Icons.Filled.Language, listOf(
                "K-pop" to "K-Pop ON!",
                "Latin" to "Viva Latino",
                "Afrobeats" to "African Heat",
                "J-pop" to "Tokyo Super Hits",
                "Bollywood" to "Hot Hits Hindi",
                "Arabic" to "Yalla",
                "UK" to "Hot Hits UK",
            ), official = true),
            CuratedCollection("sp-moods", "Moods", "Chill, focus, workout, sleep, party", 300f, Icons.Filled.SelfImprovement, listOf(
                "Chill" to "Chill Hits",
                "Feel good" to "Mood Booster",
                "Focus" to "Deep Focus",
                "Workout" to "Beast Mode",
                "Party" to "Party Hits",
                "Sleep" to "Sleep",
                "Romance" to "Love Pop",
            ), official = true),
            CuratedCollection("sp-decades", "Decades", "All Out 70s to the 2010s", 60f, Icons.Filled.History, listOf(
                "2010s" to "All Out 2010s",
                "2000s" to "All Out 2000s",
                "90s" to "All Out 90s",
                "80s" to "All Out 80s",
                "70s" to "All Out 70s",
                "Classic rock" to "Rock Classics",
            ), official = true),
            CuratedCollection("sp-genres", "Genres", "Rock, R&B, jazz, classical, lo-fi", 230f, Icons.Filled.LibraryMusic, listOf(
                "Rock" to "Rock This",
                "R&B" to "Are & Be",
                "Rap" to "Most Necessary",
                "Jazz" to "Jazz Vibes",
                "Classical" to "Classical Essentials",
                "Lo-fi" to "lofi beats",
                "Indie" to "Indie Pop",
                "Metal" to "Kickass Metal",
            ), official = true),
        )
    }
    return listOf(
        CuratedCollection("ytm-hits", "Hits & new music", "The Hit List, Released, the Hotlists", 150f, Icons.Filled.Star, listOf(
            "The Hit List" to "The Hit List YouTube Music",
            "Released · new this week" to "Released YouTube Music new music this week",
            "Pop Hotlist" to "Pop Hotlist YouTube Music",
            "Hip-Hop Hotlist" to "Hip Hop Hotlist YouTube Music",
            "Indie Hotlist" to "Indie Hotlist YouTube Music",
            "Country Hotlist" to "Country Hotlist YouTube Music",
            "Dance & Electronic" to "Dance Electronic hits YouTube Music",
        ), official = true),
        regional,
        CuratedCollection("ytm-world", "Around the world", "K-pop, Latin, Afrobeats, J-pop, Bollywood & more", 180f, Icons.Filled.Language, listOf(
            "K-pop" to "K-Pop hits YouTube Music",
            "Latin" to "Latin hits YouTube Music",
            "Afrobeats" to "Afrobeats hits YouTube Music",
            "J-pop" to "J-Pop hits YouTube Music",
            "Bollywood" to "Bollywood hits YouTube Music",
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
}

internal fun officialFirst(cards: List<Card>, isSpotify: Boolean = false): List<Card> {
    val needle = if (isSpotify) "Spotify" else "YouTube Music"
    return cards.sortedByDescending { it.subtitle.contains(needle, ignoreCase = true) }
}

internal fun curated(
    id: String,
    isSpotify: Boolean = false,
    countryCode: String = "US",
    countryName: String? = null,
): CuratedCollection =
    (CURATED + officialCollections(isSpotify, countryCode, countryName)).firstOrNull { it.id == id }
        ?: regionalSpotlight(countryCode, countryName, isSpotify)

internal fun countryFlag(code: String): String {
    val upper = code.trim().uppercase()
    if (upper.length != 2 || upper == "ZZ" || upper.any { it !in 'A'..'Z' }) return "🌐"
    val first = 0x1F1E6 + (upper[0] - 'A')
    val second = 0x1F1E6 + (upper[1] - 'A')
    return String(intArrayOf(first, second), 0, 2)
}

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

/** What a curated page holds: each shelf's title and the playlists its search found. */
internal data class CuratedPage(val shelves: List<Pair<String, List<Card>>>, val isSpotify: Boolean = false)

/** A colour for a category: YouTube Music's stripe colour, or a hue from its name when it gives none. */
private fun moodColor(mood: Mood): Color =
    if (mood.color != 0u) Color(mood.color.toInt()).copy(alpha = 1f)
    else Color.hsv((mood.title.hashCode().mod(360)).toFloat(), 0.6f, 0.75f)

/** The Browse part of an empty search page: Charts and New releases, then provider-aware collections & Moods & genres. */
internal fun androidx.compose.foundation.lazy.LazyListScope.browse(
    groups: LoadState<List<MoodGroup>>?,
    isSpotify: Boolean,
    countryCode: String,
    countryName: String?,
    onOpenRegionPicker: () -> Unit,
    open: (BrowseDestination) -> Unit,
    retry: () -> Unit,
) {
    val official = officialCollections(isSpotify, countryCode, countryName)
    val providerLabel = if (isSpotify) "From Spotify" else "From YouTube Music"
    val regionLabel = buildString {
        append(countryFlag(countryCode))
        append(' ')
        append(countryName?.takeIf { it.isNotBlank() } ?: if (countryCode.isBlank() || countryCode == "ZZ") "Global" else countryCode)
    }
    item(key = "browse-header") {
        Row(
            Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = Dimens.gutter, top = 14.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Browse", style = MaterialTheme.typography.titleLarge, color = LocalGlass.current.ink)
            GlassChip(regionLabel, selected = false, onClick = onOpenRegionPicker)
        }
    }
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
    item(key = "official-header") { SectionHeader(providerLabel) }
    items(official.chunked(2), key = { "official-" + it.first().id }) { pair ->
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RegionPickerSheet(
    countries: List<Country>,
    activeCode: String,
    usingAuto: Boolean,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val glass = LocalGlass.current
    TaraneSheet(title = "Browse region", onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                item(key = "auto") {
                    Row(
                        Modifier.fillMaxWidth().clickable { onSelect(null); onDismiss() }
                            .padding(horizontal = Dimens.gutter, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("🌐  Automatic (device region)", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = glass.ink)
                        if (usingAuto) Icon(Icons.Filled.Check, "Selected", tint = glass.glow)
                    }
                }
                items(countries, key = { it.code }) { country ->
                    val selected = !usingAuto && country.code.equals(activeCode, ignoreCase = true)
                    Row(
                        Modifier.fillMaxWidth().clickable { onSelect(country.code); onDismiss() }
                            .padding(horizontal = Dimens.gutter, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${countryFlag(country.code)}  ${country.name}",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                            color = glass.ink,
                        )
                        if (selected) Icon(Icons.Filled.Check, "Selected", tint = glass.glow)
                    }
                }
            }
        }
    }
}

@Composable
private fun FeatureTile(title: String, subtitle: String, icon: ImageVector, hue: Float, modifier: Modifier, open: () -> Unit) {
    val a = Color.hsv(hue, 0.78f, 0.88f)
    val b = Color.hsv((hue + 40f) % 360f, 0.85f, 0.42f)
    val rim = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.04f)))
    Box(
        // Grows to fit its words instead of cutting them; the row keeps both tiles the same height.
        modifier.fillMaxHeight().heightIn(min = 112.dp).clip(Shapes.card)
            .background(Brush.linearGradient(listOf(a, b)))
            .border(1.dp, rim, Shapes.card)
            .pressable(onClick = open),
    ) {
        // Editorial layered diagonal watermark icon in the bottom-right corner
        Icon(
            icon,
            null,
            Modifier.align(Alignment.BottomEnd)
                .size(72.dp)
                .offset(x = 12.dp, y = 14.dp)
                .graphicsLayer { rotationZ = -15f; alpha = 0.16f },
            tint = Color.White,
        )
        Column(
            Modifier.fillMaxSize().padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Icon(icon, null, Modifier.size(26.dp), tint = Color.White)
            Column(Modifier.padding(top = 10.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.84f),
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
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

private data class NewReleasesPage(val fromYourArtists: List<Card>, val all: List<Card>)

private val ARTIST_DELIMITERS = Regex("""[•·,&]|\bfeat\.?\b|\bft\.?\b""", RegexOption.IGNORE_CASE)

internal fun filterReleasesForArtists(releases: List<Card>, listenedArtists: Set<String>): List<Card> {
    if (releases.isEmpty() || listenedArtists.isEmpty()) return emptyList()
    val normalized = listenedArtists.asSequence()
        .map { it.trim().lowercase() }
        .filter { it.length >= 2 }
        .toSet()
    if (normalized.isEmpty()) return emptyList()
    return releases.filter { card ->
        card.subtitle.split(ARTIST_DELIMITERS)
            .map { it.trim().lowercase() }
            .any { token -> token.isNotEmpty() && token in normalized }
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
                    BrowseDestination.NewReleases -> {
                        val releases = client.newReleases()
                        val listened = runCatching {
                            music.plays.observeSince(0).first()
                                .flatMap { it.artist.split(ARTIST_DELIMITERS) }
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                                .toSet()
                        }.getOrDefault(emptySet())
                        NewReleasesPage(
                            fromYourArtists = filterReleasesForArtists(releases, listened),
                            all = releases,
                        )
                    }
                    is BrowseDestination.Category -> client.mood(destination.params)
                    is BrowseDestination.Curated -> {
                        val isSpotify = music.profiles.activeProfile().provider == ProfileProvider.SPOTIFY
                        val code = client.country()
                        val name = client.countries().firstOrNull { it.code.equals(code, ignoreCase = true) }?.name
                        val collection = curated(destination.id, isSpotify, code, name)
                        // Every shelf at once; one that fails or finds nothing is left out.
                        CuratedPage(
                            shelves = kotlinx.coroutines.coroutineScope {
                                collection.shelves.map { (title, query) ->
                                    async {
                                        val found = runCatching { client.findPlaylists(query) }.getOrNull().orEmpty()
                                        title to (if (collection.official) officialFirst(found, isSpotify) else found).take(12)
                                    }
                                }.awaitAll()
                            }.filter { it.second.isNotEmpty() },
                            isSpotify = isSpotify,
                        )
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
    val profilesState by music.profiles.state.collectAsStateWithLifecycle()
    val isSpotify = profilesState.profiles.firstOrNull { it.id == profilesState.activeId }?.provider == ProfileProvider.SPOTIFY
    val prefs by music.settings.values.collectAsStateWithLifecycle(initialValue = null)
    val countryCode = prefs?.country ?: java.util.Locale.getDefault().country.ifBlank { "US" }
    val title = when (destination) {
        BrowseDestination.Charts -> "Charts"
        BrowseDestination.NewReleases -> "New releases"
        is BrowseDestination.Category -> destination.title
        is BrowseDestination.Curated -> curated(destination.id, isSpotify, countryCode).title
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
                        val serviceName = if (value.isSpotify) "Spotify" else "YouTube Music"
                        item {
                            Text("Playlists on $serviceName, published by $serviceName, labels and listeners. " +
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
                    is NewReleasesPage -> {
                        if (value.fromYourArtists.isNotEmpty()) {
                            item(key = "radar-yours") { CardShelf("From artists you play", value.fromYourArtists, onTarget) }
                            item(key = "radar-all-header") { SectionHeader("All new releases") }
                        }
                        if (value.all.isEmpty()) item { MessageRow("Nothing new right now.") }
                        items(value.all.chunked(2)) { pair ->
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
