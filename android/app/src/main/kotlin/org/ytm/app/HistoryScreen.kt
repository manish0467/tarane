package org.ytm.app

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.ytm.app.core.Artwork
import org.ytm.app.core.DetailTopBar
import org.ytm.app.core.Dimens
import org.ytm.app.core.GlassChip
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.JamStats
import org.ytm.app.core.JamSummary
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.LocalNowPlayingId
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.PillSegmentedControl
import org.ytm.app.core.PlayRow
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.Shapes
import org.ytm.app.core.chromePadding
import org.ytm.app.core.glassFill
import org.ytm.app.core.listenTime
import java.util.Calendar
import java.util.Date

/** The History button beside the account button: what you've played lately on this phone. */
@Composable
internal fun HistoryButton(open: () -> Unit) {
    IconButton(onClick = open, modifier = Modifier.semantics { contentDescription = "History" }) {
        Icon(Icons.Outlined.History, contentDescription = null, Modifier.size(28.dp))
    }
}

/**
 * History: the songs played on this phone, newest first, by day. It reads the play log as a
 * live query, so a song shows here the moment it counts as heard. Songs heard in a Jam carry
 * the room's badge, and the Jams tab lists each room with its songs.
 */
@Composable
internal fun HistoryScreen(music: MusicRepository, model: PlayerModel, openAccountHistory: () -> Unit, close: () -> Unit) {
    val glass = LocalGlass.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val plays by remember { music.plays.observeRecent() }.collectAsStateWithLifecycle(initialValue = null)
    val jams by remember { music.plays.observeJams() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val members by remember { music.plays.observeJamMembers() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val jamPlays by remember { music.plays.observeJamPlays() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val room by model.jam.collectAsStateWithLifecycle()
    // "2 min ago" moves on by itself while the page is open.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    val codes = remember(jams) { jams.associate { it.id to it.code } }
    val summaries = remember(jams, members, jamPlays, now, room.logId) { JamStats.summaries(jams, members, jamPlays, now, room.logId) }
    val listState = rememberLazyListState()
    val collapsed by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 80 }
    }
    Box(Modifier.fillMaxSize()) {
    LazyColumn(state = listState, contentPadding = chromePadding()) {
        item { Spacer(Modifier.height(52.dp)) }
        item {
            ScreenHeading("History", "Played on this phone, Jams included") {
                GlassChip("YouTube Music", selected = false, onClick = openAccountHistory)
            }
        }
        item {
            PillSegmentedControl(listOf("Songs", "Jams"), tab, Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter)) { tab = it }
        }
        item { Spacer(Modifier.height(8.dp)) }
        val list = plays ?: return@LazyColumn
        if (tab == 0) {
            if (list.isEmpty()) {
                item { MessageRow("Nothing yet. A song shows here once you've heard half of it or four minutes.") }
                return@LazyColumn
            }
            val tracks = list.map { it.track() }
            var day: String? = null
            list.forEachIndexed { i, play ->
                val label = dayLabel(play.playedAt, now)
                if (label != day) {
                    day = label
                    item(key = "d-$label-${play.id}") { DayHeader(label) }
                }
                item(key = play.id) {
                    HistoryRow(play, ago(play.playedAt, now), play.jamId?.let { codes[it] }, Modifier.animateItem()) {
                        model.tap(tracks, i)
                    }
                }
            }
        } else {
            if (summaries.isEmpty()) {
                item { MessageRow("No Jams yet. Host or join one from the player, and its songs show here.") }
                return@LazyColumn
            }
            jamSessions(summaries, now, room.logId, model)
        }
        item {
            Text(
                "History is kept only on this phone and never sent anywhere.",
                style = MaterialTheme.typography.bodySmall, color = glass.inkFaint,
                modifier = Modifier.padding(horizontal = Dimens.gutter, vertical = 16.dp),
            )
        }
    }
    DetailTopBar("History", collapsed = collapsed, onBack = close)
    }
}

/** Each Jam as a card (code, when, how long, who), its songs under it. Shared with Jam stats. */
internal fun LazyListScope.jamSessions(summaries: List<JamSummary>, now: Long, liveId: String?, model: PlayerModel, songsEach: Int = Int.MAX_VALUE) {
    for (summary in summaries) {
        item(key = "j-" + summary.jam.id) { JamCard(summary, now, live = summary.jam.id == liveId, model, Modifier.animateItem()) }
        val tracks = summary.plays.map { it.track() }
        items(summary.plays.take(songsEach), key = { "jp-${it.id}" }) { play ->
            HistoryRow(play, clock(play.playedAt), null, Modifier.animateItem(), addedBy = play.addedBy) {
                model.tap(tracks, summary.plays.indexOf(play))
            }
        }
        if (summary.plays.size > songsEach) item(key = "jm-" + summary.jam.id) {
            Text("and ${summary.plays.size - songsEach} more", style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.inkDim,
                modifier = Modifier.padding(horizontal = Dimens.gutter + 64.dp, vertical = 4.dp))
        }
    }
}

@Composable
private fun JamCard(summary: JamSummary, now: Long, live: Boolean, model: PlayerModel, modifier: Modifier) {
    val glass = LocalGlass.current
    val context = LocalContext.current
    Column(
        modifier.padding(horizontal = Dimens.gutter).padding(top = 14.dp, bottom = 6.dp).fillMaxWidth()
            .glassFill(Shapes.card, strong = true).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Filled.Groups, null, Modifier.size(20.dp), tint = glass.glow)
            Text("Jam · ${summary.jam.code}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = glass.ink)
            if (live) Text("NOW", style = MaterialTheme.typography.labelSmall, color = glass.page,
                modifier = Modifier.background(glass.ink, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp))
            if (summary.plays.isNotEmpty()) ShareRecapButton(model, summary.jam.id)
        }
        val date = DateUtils.formatDateTime(context, summary.jam.startedAt,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
        Text(
            "$date · ${listenTime(summary.durationMs)} · ${if (summary.jam.host) "you hosted" else "you joined"} · " +
                "${summary.plays.size} ${if (summary.plays.size == 1) "song" else "songs"}",
            style = MaterialTheme.typography.bodySmall, color = glass.inkDim,
        )
        val others = summary.others
        if (others.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            others.take(5).forEach { Initials(it, 26.dp) }
            Text(
                "with " + others.take(3).joinToString() + if (others.size > 3) " +${others.size - 3}" else "",
                style = MaterialTheme.typography.bodySmall, color = glass.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp),
            )
        } else Text("Just you", style = MaterialTheme.typography.bodySmall, color = glass.inkFaint)
    }
}

@Composable
private fun DayHeader(label: String) {
    Text(label, style = MaterialTheme.typography.titleMedium, color = LocalGlass.current.ink,
        modifier = Modifier.padding(start = Dimens.gutter, end = Dimens.gutter, top = 18.dp, bottom = 6.dp))
}

@Composable
private fun HistoryRow(play: PlayRow, time: String, jamCode: String?, modifier: Modifier, addedBy: String? = null, open: () -> Unit) {
    val glass = LocalGlass.current
    val playing = play.videoId == LocalNowPlayingId.current
    Row(
        modifier.fillMaxWidth().clickable(onClick = open).padding(horizontal = Dimens.gutter, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
    ) {
        Artwork(play.track().thumbs, Modifier.size(52.dp))
        Column(Modifier.weight(1f)) {
            Text(play.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
                color = if (playing) MaterialTheme.colorScheme.primary else glass.ink)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (jamCode != null) Row(
                    Modifier.background(glass.glow.copy(alpha = 0.22f), CircleShape).padding(horizontal = 6.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(Icons.Filled.Groups, null, Modifier.size(11.dp), tint = glass.ink)
                    Text("Jam", style = MaterialTheme.typography.labelSmall, color = glass.ink)
                }
                Text(play.artist + (addedBy?.let { " · added by $it" } ?: ""), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
            }
        }
        Text(time, style = MaterialTheme.typography.labelMedium, color = glass.inkFaint)
    }
}

private fun startOfDay(at: Long) = Calendar.getInstance().apply {
    timeInMillis = at; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun dayLabel(at: Long, now: Long): String {
    val days = ((startOfDay(now) - startOfDay(at)) / 86_400_000L).toInt()
    return when {
        days <= 0 -> "Today"
        days == 1 -> "Yesterday"
        days < 7 -> DateFormat.format("EEEE", Date(at)).toString()
        else -> DateFormat.format("d MMMM yyyy", Date(at)).toString()
    }
}

private fun clock(at: Long) = DateFormat.format("HH:mm", Date(at)).toString()

/** "just now" and "12 min ago" for the last hour, the time of day after that. */
private fun ago(at: Long, now: Long): String {
    val minutes = (now - at) / 60_000
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        else -> clock(at)
    }
}
