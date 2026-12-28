package org.ytm.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassChip
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.GlassTextField
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.Shapes
import org.ytm.app.core.StyledCard
import org.ytm.app.core.TaraneSheet
import org.ytm.app.core.TrackExtrasStore
import org.ytm.app.playback.AbLoop
import java.util.Locale

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.getDefault(), "%d:%02d", min, sec)
}

@Composable
internal fun AbLoopBookmarksSheet(
    videoId: String,
    currentPositionMs: Long,
    extras: TrackExtrasStore,
    onSeek: (Long) -> Unit,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val glass = LocalGlass.current
    val loop by AbLoop.state.collectAsStateWithLifecycle()
    val allBookmarks by extras.bookmarks.collectAsStateWithLifecycle()
    val bookmarks = remember(allBookmarks, videoId) { allBookmarks[videoId].orEmpty() }
    val activeForTrack = loop.videoId == videoId
    var noteInput by remember { mutableStateOf("") }

    TaraneSheet(
        title = "A–B loop & bookmarks",
        subtitle = "Repeat passages or save timestamps on this track",
        icon = Icons.Filled.Repeat,
        onDismiss = onDismiss,
    ) {
        StyledCard(Modifier.fillMaxWidth(), strong = true, accent = if (activeForTrack && loop.active) glass.glow else null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Section A–B loop", style = MaterialTheme.typography.titleMedium, color = glass.ink)
                    Text(
                        when {
                            activeForTrack && loop.active ->
                                "Looping ${formatMs(loop.startMs!!)} → ${formatMs(loop.endMs!!)}"
                            activeForTrack && loop.startMs != null ->
                                "Point A set at ${formatMs(loop.startMs!!)} · tap Set B later"
                            else -> "Mark start (A) and end (B) to repeat any section"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.inkDim,
                    )
                }
                if (activeForTrack && loop.startMs != null) {
                    GlassIconButton(Icons.Filled.Close, "Clear A–B loop", size = 36.dp) {
                        AbLoop.clear()
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassChip(
                    label = if (activeForTrack && loop.startMs != null) "A · ${formatMs(loop.startMs!!)}" else "Set A (${formatMs(currentPositionMs)})",
                    selected = activeForTrack && loop.startMs != null,
                    modifier = Modifier.weight(1f),
                    fillWidth = true,
                ) {
                    AbLoop.setA(videoId, currentPositionMs)
                }
                GlassChip(
                    label = if (activeForTrack && loop.endMs != null) "B · ${formatMs(loop.endMs!!)}" else "Set B (${formatMs(currentPositionMs)})",
                    selected = activeForTrack && loop.endMs != null,
                    modifier = Modifier.weight(1f),
                    fillWidth = true,
                ) {
                    if (!AbLoop.setB(videoId, currentPositionMs)) {
                        onMessage("Set point A first, then set B at a later timestamp.")
                    }
                }
            }
        }

        StyledCard(Modifier.fillMaxWidth()) {
            Text("Timestamped bookmarks", style = MaterialTheme.typography.titleMedium, color = glass.ink)
            GlassTextField(
                value = noteInput,
                onValueChange = { noteInput = it.take(60) },
                placeholder = "Optional note (e.g. Guitar solo, drop, topic…)",
                modifier = Modifier.fillMaxWidth(),
            )
            GlowButton(
                text = "Add bookmark at ${formatMs(currentPositionMs)}",
                icon = Icons.Filled.BookmarkAdd,
                modifier = Modifier.fillMaxWidth(),
            ) {
                val label = noteInput.trim().ifBlank { "Bookmark · ${formatMs(currentPositionMs)}" }
                extras.addBookmark(videoId, currentPositionMs, label)
                noteInput = ""
            }

            if (bookmarks.isEmpty()) {
                Text(
                    "No bookmarks saved for this track yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.inkDim,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    bookmarks.forEach { bm ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(Shapes.art)
                                .background(glass.fillStrong)
                                .border(1.dp, glass.hairline, Shapes.art)
                                .clickable {
                                    onSeek(bm.positionMs)
                                    onDismiss()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .background(glass.glow.copy(alpha = 0.22f))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(formatMs(bm.positionMs), style = MaterialTheme.typography.labelMedium, color = glass.glow)
                            }
                            Text(
                                bm.label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = glass.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { extras.removeBookmark(videoId, bm.id) },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.Filled.Delete, "Delete bookmark", tint = glass.inkDim, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        if (activeForTrack && loop.startMs != null) {
            GlassButton("Clear A–B loop", modifier = Modifier.fillMaxWidth()) { AbLoop.clear() }
        }
    }
}
