package org.ytm.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ytm.app.core.Dimens
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.Shapes
import org.ytm.app.core.SmartPlaylistKind
import org.ytm.app.core.SongActions
import org.ytm.app.core.TrackRow
import org.ytm.app.core.buildSmartPlaylist
import org.ytm.app.core.chromePadding

@Composable
internal fun SmartPlaylistScreen(
    kind: SmartPlaylistKind,
    music: MusicRepository,
    actions: SongActions,
    back: () -> Unit,
) {
    val glass = LocalGlass.current
    val tracksFlow = remember(kind, music) { music.plays.observeSmartPlaylist(kind, music.songsOnPhone) }
    val tracks by tracksFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val accent = Color.hsl(kind.hue, 0.58f, 0.52f)

    LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.gutter, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = back)
                org.ytm.app.core.StyledCard(
                    modifier = Modifier.fillMaxWidth(),
                    strong = true,
                    accent = accent,
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        val coverThumbs = tracks.firstOrNull()?.thumbs.orEmpty()
                        if (coverThumbs.isNotEmpty()) {
                            org.ytm.app.core.Artwork(coverThumbs, Modifier.size(68.dp), shape = Shapes.art)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Filled.AutoAwesome, null, tint = accent, modifier = Modifier.size(16.dp))
                                Text("SMART PLAYLIST", style = MaterialTheme.typography.labelSmall, color = accent)
                            }
                            Text(kind.title, style = MaterialTheme.typography.headlineMedium, color = glass.ink)
                            Text(
                                "${kind.subtitle} · ${tracks.size} track${if (tracks.size == 1) "" else "s"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = glass.inkDim,
                            )
                        }
                    }
                }
                if (tracks.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlowButton("Play", Icons.Filled.PlayArrow, Modifier.weight(1f)) {
                            actions.play(tracks, 0)
                        }
                        GlassButton("Shuffle", Icons.Filled.Shuffle, Modifier.weight(1f)) {
                            actions.play(tracks.shuffled(), 0)
                        }
                    }
                }
            }
        }
        if (tracks.isEmpty()) {
            item {
                Text(
                    "Listen to a few more songs and ${kind.title} will fill automatically.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = glass.inkDim,
                    modifier = Modifier.padding(horizontal = Dimens.gutter, vertical = 24.dp),
                )
            }
        } else {
            itemsIndexed(tracks, key = { idx, t -> "${t.id}_$idx" }) { index, _ ->
                TrackRow(
                    songs = tracks,
                    index = index,
                    modifier = Modifier.padding(horizontal = Dimens.gutter, vertical = 2.dp),
                )
            }
        }
    }
}
