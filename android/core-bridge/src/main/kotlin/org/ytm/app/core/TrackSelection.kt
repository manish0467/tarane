package org.ytm.app.core

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import uniffi.ytm_ffi.Track

fun <T> Set<T>.toggleSelection(item: T): Set<T> = if (item in this) this - item else this + item

/** Tracks eligible for bulk Like: empty when liking is disabled (e.g. inside Liked Music) or all are already liked. */
fun tracksToLike(tracks: List<Track>, canLike: Boolean, knownLiked: Set<String>): List<Track> =
    if (!canLike) emptyList() else tracks.filterNot { it.id in knownLiked }

/**
 * Single contextual top bar for multi-selected tracks: replaces [DetailTopBar] while selection is
 * active, hides the floating bottom tab bar via [LocalSelectionChrome], and offers bulk actions
 * (Play next, Add to queue, Like, Add to playlist, Download, plus optional Remove / Delete downloads).
 */
@Composable
fun TrackSelectionTopBar(
    tracks: List<Track>,
    downloads: Set<String>,
    music: MusicRepository,
    clear: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = LocalGlass.current.page,
    canLike: Boolean = true,
    remove: (suspend () -> Unit)? = null,
) {
    if (tracks.isEmpty()) return
    val count = tracks.size
    val selectionChrome = LocalSelectionChrome.current
    DisposableEffect(selectionChrome) {
        selectionChrome?.acquire()
        onDispose { selectionChrome?.release() }
    }
    val actions = LocalSongActions.current
    val requestNotifications = LocalDownloadNotificationPermission.current
    val feedback = LocalFeedback.current
    val glass = LocalGlass.current
    val scope = rememberCoroutineScope()
    var confirmedAction by remember { mutableStateOf<BulkTrackAction?>(null) }
    var busy by remember { mutableStateOf(false) }

    val knownLiked by music.likedSongs.collectAsStateWithLifecycle()
    val toLike = remember(tracks, canLike, knownLiked) { tracksToLike(tracks, canLike, knownLiked) }
    val toDownload = remember(tracks, downloads) { tracks.filterNot { it.id in downloads } }

    fun submit(action: suspend () -> String?) {
        busy = true
        scope.launch {
            try {
                when (val result = load { action() }) {
                    is LoadState.Ready -> {
                        val message = result.value
                        if (message == null) clear()
                        else feedback.show(message)
                    }
                    is LoadState.Failed -> feedback.show(result.message)
                    LoadState.Loading -> Unit
                }
            } finally {
                busy = false
            }
        }
    }

    Column(modifier.fillMaxWidth().background(containerColor.copy(alpha = 0.96f))) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(horizontal = Dimens.gap),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlassIconButton(Icons.Filled.Close, "Clear selection", size = 40.dp, enabled = !busy, onClick = clear)
            Text(
                "$count selected",
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                color = glass.ink,
                maxLines = 1,
            )
        }
        LazyRow(
            Modifier.fillMaxWidth().padding(bottom = 8.dp),
            contentPadding = PaddingValues(horizontal = Dimens.gutter),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item(key = "play-next") {
                SelectionActionPill(Icons.AutoMirrored.Filled.PlaylistPlay, "Play next", enabled = !busy) {
                    actions.enqueueMany(tracks, next = true)
                    clear()
                }
            }
            item(key = "add-queue") {
                SelectionActionPill(Icons.AutoMirrored.Filled.QueueMusic, "Add to queue", enabled = !busy) {
                    actions.enqueueMany(tracks, next = false)
                    clear()
                }
            }
            if (toLike.isNotEmpty()) {
                item(key = "like") {
                    SelectionActionPill(Icons.Filled.FavoriteBorder, "Like", enabled = !busy) {
                        actions.likeSongs(tracks)
                        clear()
                    }
                }
            }
            item(key = "add-playlist") {
                SelectionActionPill(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to playlist", enabled = !busy) {
                    actions.addManyToPlaylist(tracks)
                    clear()
                }
            }
            if (toDownload.isNotEmpty()) {
                item(key = "download") {
                    SelectionActionPill(Icons.Filled.Download, "Download", enabled = !busy) {
                        requestNotifications()
                        actions.download(toDownload)
                        clear()
                    }
                }
            }
            if (remove != null) {
                item(key = "remove") {
                    SelectionActionPill(
                        Icons.Filled.RemoveCircleOutline,
                        "Remove",
                        enabled = !busy,
                        destructive = true,
                    ) {
                        confirmedAction = BulkTrackAction(
                            "Remove $count selected ${if (count == 1) "song" else "songs"}?",
                            "The selected entries will be removed from this playlist.",
                            "Remove",
                        ) {
                            remove()
                            null
                        }
                    }
                }
            }
            if (downloads.isNotEmpty()) {
                item(key = "delete-downloads") {
                    SelectionActionPill(
                        Icons.Filled.DeleteOutline,
                        "Delete downloads",
                        enabled = !busy,
                        destructive = true,
                    ) {
                        confirmedAction = BulkTrackAction(
                            "Delete downloaded copies?",
                            "${downloads.size} downloaded ${if (downloads.size == 1) "copy" else "copies"} will be deleted from this phone. Playlist entries will be kept.",
                            "Delete",
                        ) {
                            val failures = downloads.count { id -> load { music.downloads.remove(id) } is LoadState.Failed }
                            if (failures == 0) null else "Couldn't delete $failures of ${downloads.size} downloads."
                        }
                    }
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = glass.hairline)
    }

    confirmedAction?.let { action ->
        AlertDialog(
            onDismissRequest = { confirmedAction = null },
            title = { Text(action.title) },
            text = { Text(action.message) },
            confirmButton = {
                TextButton(onClick = {
                    confirmedAction = null
                    submit(action.run)
                }) { Text(action.button) }
            },
            dismissButton = { TextButton(onClick = { confirmedAction = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SelectionActionPill(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val glass = LocalGlass.current
    val fg = when {
        !enabled -> glass.inkFaint
        destructive -> MaterialTheme.colorScheme.error
        else -> glass.ink
    }
    val bg = if (destructive) MaterialTheme.colorScheme.error.copy(alpha = 0.12f) else glass.fill
    val stroke = if (destructive) MaterialTheme.colorScheme.error.copy(alpha = 0.35f) else glass.hairlineStrong
    Box(
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .pressable(enabled, onClick = onClick)
            .semantics { role = Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .height(36.dp)
                .clip(CircleShape)
                .background(bg)
                .border(1.dp, stroke, CircleShape)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = fg)
            Text(label, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1)
        }
    }
}

private data class BulkTrackAction(
    val title: String,
    val message: String,
    val button: String,
    val run: suspend () -> String?,
)
