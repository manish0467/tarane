package org.ytm.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.ytm.app.core.Artwork
import org.ytm.app.core.Dimens
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.JamStats
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.SectionHeader
import org.ytm.app.core.Shapes
import org.ytm.app.core.chromePadding
import org.ytm.app.core.glassFill
import org.ytm.app.core.listenTime

/** Jam stats: who you listen with most, for how long, the songs your Jams play, and every Jam. */
@Composable
internal fun JamStatsScreen(music: MusicRepository, model: PlayerModel, close: () -> Unit) {
    val glass = LocalGlass.current
    val jams by remember { music.plays.observeJams() }.collectAsStateWithLifecycle(initialValue = null)
    val members by remember { music.plays.observeJamMembers() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val plays by remember { music.plays.observeJamPlays() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val room by model.jam.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    LazyColumn(contentPadding = chromePadding()) {
        item { GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.padding(start = Dimens.gap, top = 4.dp), onClick = close) }
        item { ScreenHeading("Jam stats", "Who you listen with, and what") }
        val all = jams ?: return@LazyColumn
        val summaries = JamStats.summaries(all, members, plays, now, room.logId)
        if (summaries.isEmpty()) {
            item { MessageRow("No Jams yet. Host or join one from the player: who joins, how long you listen together and every song are kept here.") }
            return@LazyColumn
        }
        val companions = JamStats.companions(summaries)
        val songs = JamStats.topSongs(summaries)
        item {
            Row(Modifier.padding(Dimens.gutter), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("${summaries.size}", if (summaries.size == 1) "jam" else "jams", Modifier.weight(1f))
                Stat("${summaries.sumOf { it.durationMs } / 60_000}", "minutes", Modifier.weight(1f))
                Stat("${summaries.sumOf { it.plays.size }}", "songs", Modifier.weight(1f))
                Stat("${companions.size}", "people", Modifier.weight(1f))
            }
        }
        if (companions.isNotEmpty()) {
            item { SectionHeader("Listened most with") }
            items(companions.take(10).withIndex().toList(), key = { "c-" + it.value.name }) { (i, person) ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
                ) {
                    Text("${i + 1}", Modifier.width(24.dp), style = MaterialTheme.typography.titleSmall, color = if (i < 3) glass.glow else glass.inkFaint)
                    Initials(person.name, 44.dp)
                    Column(Modifier.weight(1f)) {
                        Text(person.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, color = glass.ink)
                        Text(
                            "${listenTime(person.togetherMs)} together · ${person.jams} ${if (person.jams == 1) "jam" else "jams"} · ${person.songs} songs" +
                                if (person.added > 0) " · picked ${person.added}" else "",
                            style = MaterialTheme.typography.bodySmall, color = glass.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (songs.isNotEmpty()) {
            item { SectionHeader("Top Jam songs") }
            item {
                Row(Modifier.padding(horizontal = Dimens.gutter, vertical = 4.dp)) {
                    GlowButton("Play your Jam favourites", Icons.Filled.PlayArrow) { model.play(songs.take(50).map { it.play.track() }, 0) }
                }
            }
            items(songs.take(10).withIndex().toList(), key = { "s-" + it.value.play.videoId }) { (i, song) ->
                Row(
                    Modifier.fillMaxWidth().clickable { model.play(songs.take(50).map { it.play.track() }, i) }
                        .padding(horizontal = Dimens.gutter, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
                ) {
                    Text("${i + 1}", Modifier.width(24.dp), style = MaterialTheme.typography.titleSmall, color = if (i < 3) glass.glow else glass.inkFaint)
                    Artwork(song.play.track().thumbs, Modifier.size(48.dp))
                    Column(Modifier.weight(1f)) {
                        Text(song.play.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, color = glass.ink)
                        Text(song.play.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                    }
                    Text("${song.count}×", style = MaterialTheme.typography.labelLarge, color = glass.inkDim)
                }
            }
        }
        item { SectionHeader("Your Jams") }
        jamSessions(summaries, now, room.logId, model, songsEach = 5)
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier) {
    val glass = LocalGlass.current
    Column(modifier.glassFill(Shapes.card).padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineSmall, color = glass.ink, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = glass.inkDim)
    }
}
