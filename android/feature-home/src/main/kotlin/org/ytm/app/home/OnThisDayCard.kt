package org.ytm.app.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.ytm.app.core.Artwork
import org.ytm.app.core.Dimens
import org.ytm.app.core.GlassChip
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.LocalSongActions
import org.ytm.app.core.Memory
import org.ytm.app.core.Shapes
import org.ytm.app.core.glassFill
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * "On this day": what you played on this date a year ago (or months, or a week), from this
 * phone's listening. A chip for each day there's one to look back on; tap a song to play the
 * day from it, or play the whole day in the order it played.
 */
@Composable
internal fun OnThisDayCard(memories: List<Memory>) {
    if (memories.isEmpty()) return
    val glass = LocalGlass.current
    val actions = LocalSongActions.current
    var chosen by rememberSaveable { mutableIntStateOf(0) }
    val memory = memories[chosen.coerceIn(0, memories.lastIndex)]
    val songs = memory.songs
    val tracks = songs.map { it.track() }
    Column(
        Modifier.padding(horizontal = Dimens.gutter).padding(top = 8.dp).fillMaxWidth().glassFill(Shapes.card, strong = true)
            .padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.History, null, Modifier.size(22.dp), tint = glass.glow)
            Column(Modifier.weight(1f)) {
                Text("On this day · ${memory.label.replaceFirstChar { it.lowercase() }}", style = MaterialTheme.typography.titleMedium,
                    color = glass.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    memory.day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)) +
                        " · ${songs.size} songs" + if (memory.minutes > 0) " · ${memory.minutes} min" else "",
                    style = MaterialTheme.typography.bodySmall, color = glass.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (memories.size > 1) LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(memories, key = { _, m -> m.day.toString() }) { i, m -> GlassChip(m.label, i == chosen) { chosen = i } }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(songs.take(20), key = { _, p -> p.videoId }) { i, play ->
                Column(Modifier.width(124.dp).clickable { actions.tap(tracks, i) }) {
                    Artwork(tracks[i].thumbs, Modifier.size(124.dp))
                    Text(play.title, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleSmall, color = glass.ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(play.artist, style = MaterialTheme.typography.bodySmall, color = glass.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Row(Modifier.padding(horizontal = 16.dp)) {
            // The day as it went: in the order the songs played.
            GlowButton("Play this day", Icons.Filled.PlayArrow) { actions.play(memory.plays.distinctBy { it.videoId }.map { it.track() }, 0) }
        }
    }
}
