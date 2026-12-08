package org.ytm.app.core

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uniffi.ytm_ffi.Track

/** The playlist every downloaded song is in, made on the phone (it isn't on YouTube Music). */
const val OFFLINE_PLAYLIST = "Offline playlist"

fun offlinePlaylistSubtitle(count: Int): String =
    if (count == 1) "1 song · plays with no connection" else "$count songs · plays with no connection"

/**
 * A playlist's cover made of its songs': four covers in a square, or the one cover when there
 * are fewer than four different ones. Empty, a download tick on the accent.
 */
@Composable
fun CoverMosaic(songs: List<Track>, modifier: Modifier, shape: Shape = Shapes.card) {
    val glass = LocalGlass.current
    val covers = remember(songs) { songs.map { it.thumbs }.filter { it.isNotEmpty() }.distinctBy { it.first().url }.take(4) }
    Box(modifier.aspectRatio(1f).clip(shape).background(glass.fillStrong)) {
        when {
            covers.size >= 4 -> Column(Modifier.fillMaxSize()) {
                for (pair in covers.chunked(2)) Row(Modifier.weight(1f)) {
                    for (thumbs in pair) Artwork(thumbs, Modifier.weight(1f).fillMaxSize(), shape = RectangleShape, px = Covers.LARGE)
                }
            }
            covers.isNotEmpty() -> Artwork(covers.first(), Modifier.fillMaxSize(), shape = RectangleShape, px = Covers.HUGE)
            else -> Box(
                Modifier.fillMaxSize().background(Brush.linearGradient(listOf(glass.glow.copy(alpha = 0.7f), glass.glow.copy(alpha = 0.2f)))),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.DownloadDone, null, Modifier.size(40.dp), tint = glass.ink) }
        }
    }
}

/** The Offline playlist as a card in a grid of playlists. */
@Composable
fun OfflinePlaylistTile(songs: List<Track>, modifier: Modifier, open: () -> Unit) {
    val glass = LocalGlass.current
    Column(modifier.pressable(onClick = open)) {
        CoverMosaic(songs, Modifier.fillMaxWidth())
        Text(OFFLINE_PLAYLIST, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
            color = glass.ink, modifier = Modifier.padding(top = 8.dp))
        Text(offlinePlaylistSubtitle(songs.size), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
    }
}

/** A saved listening session in Library's playlists: its songs' covers, its name, how many songs. */
@Composable
fun SavedSessionTile(session: SavedSession, modifier: Modifier, open: () -> Unit) {
    val glass = LocalGlass.current
    val songs = androidx.compose.runtime.remember(session) { session.songs.map { it.track() } }
    Column(modifier.pressable(onClick = open)) {
        CoverMosaic(songs, Modifier.fillMaxWidth())
        Text(session.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
            color = glass.ink, modifier = Modifier.padding(top = 8.dp))
        Text("Session · ${songs.size} song${if (songs.size == 1) "" else "s"}", maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
    }
}
