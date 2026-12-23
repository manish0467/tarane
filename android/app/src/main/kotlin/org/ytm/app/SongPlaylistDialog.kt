package org.ytm.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.ytm.app.core.Artwork
import org.ytm.app.core.Covers
import org.ytm.app.core.Dimens
import org.ytm.app.core.EditKind
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LoadState
import org.ytm.app.core.LocalFeedback
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.PendingEdit
import org.ytm.app.core.Shapes
import org.ytm.app.core.SkeletonRows
import org.ytm.app.core.glassFill
import org.ytm.app.core.load
import org.ytm.app.core.pressable
import uniffi.ytm_ffi.AddResult
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.DuplicatePolicy
import uniffi.ytm_ffi.PlaylistRemoval
import uniffi.ytm_ffi.Target
import uniffi.ytm_ffi.Thumb
import uniffi.ytm_ffi.Track

internal sealed interface SongPlaylistEdit {
    val track: Track
    data class Add(override val track: Track) : SongPlaylistEdit
    data class AddMany(val tracks: List<Track>) : SongPlaylistEdit {
        override val track get() = tracks.first()
    }
    data class Remove(override val track: Track, val id: String, val setId: String) : SongPlaylistEdit
}

internal data class PlaylistOption(
    val id: String,
    val title: String,
    val subtitle: String,
    val thumbs: List<Thumb>,
)

internal fun editablePlaylists(cards: List<Card>): List<PlaylistOption> =
    cards.mapNotNull { card ->
        val id = (card.target as? Target.Playlist)?.id?.takeIf { it.startsWith("PL") } ?: return@mapNotNull null
        PlaylistOption(id = id, title = card.title, subtitle = card.subtitle, thumbs = card.thumbs)
    }.distinctBy { it.id }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SongPlaylistDialog(music: MusicRepository, edit: SongPlaylistEdit, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val feedback = LocalFeedback.current
    val glass = LocalGlass.current
    var busy by remember(edit) { mutableStateOf(false) }
    var addingId by remember(edit) { mutableStateOf<String?>(null) }
    var error by remember(edit) { mutableStateOf<String?>(null) }
    var duplicate by remember(edit) { mutableStateOf<PlaylistOption?>(null) }
    var reload by remember(edit) { mutableIntStateOf(0) }
    var playlists by remember(edit) { mutableStateOf<LoadState<List<PlaylistOption>>>(LoadState.Loading) }

    LaunchedEffect(edit, reload) {
        if (edit !is SongPlaylistEdit.Remove) {
            playlists = LoadState.Loading
            playlists = load {
                val library = music.client().library()
                check(!library.playlistsFailed)
                editablePlaylists(library.playlists)
            }
        }
    }

    fun submit(targetPlaylistId: String? = null, action: suspend () -> AddResult) {
        busy = true
        addingId = targetPlaylistId
        error = null
        scope.launch {
            try {
                when (val result = load(action)) {
                    is LoadState.Ready -> if (result.value is AddResult.Added) {
                        music.playlistsChanged()
                        close()
                    }
                    is LoadState.Failed -> error = result.message
                    LoadState.Loading -> Unit
                }
            } finally {
                busy = false
                addingId = null
            }
        }
    }

    fun savedForLater() = feedback.show("Saved on this phone. It syncs when you're back online.")

    // Offline, the change is kept on the phone and sent once there's a connection.
    fun add(playlist: PlaylistOption, policy: DuplicatePolicy) = submit(playlist.id) {
        if (edit is SongPlaylistEdit.AddMany) {
            val tracks = edit.tracks.distinctBy { it.id }
            val sent = music.edits.sendOrKeep(tracks.map { PendingEdit(kind = EditKind.ADD, videoId = it.id, playlistId = playlist.id) }) {
                music.client().addToPlaylist(playlist.id, tracks, DuplicatePolicy.SKIP)
            }
            if (!sent) savedForLater()
            else {
                val label = if (tracks.size == 1) "1 song" else "${tracks.size} songs"
                feedback.show("Added $label to ${playlist.title}")
            }
            return@submit AddResult.Added
        }
        var result: AddResult = AddResult.Added
        val sent = music.edits.sendOrKeep(PendingEdit(kind = EditKind.ADD, videoId = edit.track.id, playlistId = playlist.id)) {
            result = music.client().addToPlaylist(playlist.id, listOf(edit.track), policy)
            if (result is AddResult.Duplicates) duplicate = playlist
        }
        if (!sent) savedForLater()
        else if (result is AddResult.Added) feedback.show("Added to ${playlist.title}")
        result
    }

    if (edit is SongPlaylistEdit.Remove) {
        AlertDialog(
            onDismissRequest = { if (!busy) close() },
            title = { Text("Remove from playlist") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Remove “${edit.track.title}” from this playlist?")
                    error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    submit {
                        val sent = music.edits.sendOrKeep(
                            PendingEdit(kind = EditKind.REMOVE, videoId = edit.track.id, playlistId = edit.id, setId = edit.setId),
                        ) {
                            music.client().removeFromPlaylist(edit.id, listOf(PlaylistRemoval(edit.track.id, edit.setId)))
                        }
                        if (!sent) savedForLater()
                        else feedback.show("Removed from playlist")
                        AddResult.Added
                    }
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = close, enabled = !busy) { Text("Cancel") } },
        )
        return
    }

    val isBusy by rememberUpdatedState(busy)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !isBusy || it != SheetValue.Hidden },
    )
    val selectedCount = remember(edit) {
        if (edit is SongPlaylistEdit.AddMany) edit.tracks.distinctBy { it.id }.size else 1
    }
    val headerSubtitle = remember(edit, selectedCount) {
        if (edit is SongPlaylistEdit.AddMany) {
            if (selectedCount == 1) edit.track.title else "$selectedCount songs selected"
        } else {
            val artists = edit.track.artists.joinToString { it.name }
            if (artists.isBlank()) edit.track.title else "${edit.track.title} · $artists"
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) close() },
        sheetState = sheetState,
        containerColor = glass.page,
        contentColor = glass.ink,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = Dimens.gap),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = Dimens.gutter, end = Dimens.gutter, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (edit is SongPlaylistEdit.Add || selectedCount == 1) {
                    Artwork(edit.track.thumbs, Modifier.size(48.dp), px = Covers.SMALL)
                } else {
                    Box(
                        Modifier.size(48.dp).glassFill(Shapes.art, strong = true),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.PlaylistAdd,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                            tint = glass.glow,
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "Add to playlist",
                        style = MaterialTheme.typography.titleLarge,
                        color = glass.ink,
                        maxLines = 1,
                    )
                    Text(
                        headerSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.inkDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            HorizontalDivider(
                color = glass.hairline,
                modifier = Modifier.padding(horizontal = Dimens.gutter),
            )

            error?.let { message ->
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.gutter, vertical = 10.dp)
                        .clip(Shapes.small)
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.12f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }

            val dup = duplicate
            if (dup != null) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.gutter, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        "“${edit.track.title}” is already in “${dup.title}”. Add it again?",
                        style = MaterialTheme.typography.bodyMedium,
                        color = glass.inkDim,
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        GlassButton(
                            text = "Cancel",
                            modifier = Modifier.weight(1f),
                            enabled = !busy,
                            onClick = close,
                        )
                        GlowButton(
                            text = if (busy) "Adding…" else "Add again",
                            modifier = Modifier.weight(1f),
                            enabled = !busy,
                            onClick = { add(dup, DuplicatePolicy.ADD) },
                        )
                    }
                }
            } else {
                when (val result = playlists) {
                    LoadState.Loading -> Column(Modifier.padding(vertical = 8.dp)) {
                        SkeletonRows(4)
                    }
                    is LoadState.Failed -> Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Dimens.gutter, vertical = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(result.message, style = MaterialTheme.typography.bodyMedium, color = glass.inkDim)
                        GlassButton("Try again", enabled = !busy) { reload++ }
                    }
                    is LoadState.Ready -> if (result.value.isEmpty()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Dimens.gutter, vertical = 22.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.QueueMusic,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp),
                                tint = glass.inkFaint,
                            )
                            Text(
                                "No playlists yet. Create one from Library.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = glass.inkDim,
                            )
                        }
                    } else {
                        LazyColumn(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 380.dp)
                                .padding(horizontal = Dimens.gutter - 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            items(result.value, key = { it.id }) { playlist ->
                                PlaylistPickerRow(
                                    playlist = playlist,
                                    loading = addingId == playlist.id,
                                    enabled = !busy,
                                    dimmed = busy && addingId != playlist.id,
                                    onClick = { add(playlist, DuplicatePolicy.ASK) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistPickerRow(
    playlist: PlaylistOption,
    loading: Boolean,
    enabled: Boolean,
    dimmed: Boolean,
    onClick: () -> Unit,
) {
    val glass = LocalGlass.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .alpha(if (dimmed) 0.5f else 1f)
            .clip(Shapes.art)
            .pressable(enabled = enabled, haptic = true, onClick = onClick)
            .semantics { role = Role.Button }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (playlist.thumbs.isNotEmpty()) {
            Artwork(playlist.thumbs, Modifier.size(48.dp), px = Covers.SMALL)
        } else {
            Box(
                Modifier.size(48.dp).glassFill(Shapes.art),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.QueueMusic,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = glass.inkDim,
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                playlist.title,
                style = MaterialTheme.typography.titleMedium,
                color = glass.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (playlist.subtitle.isNotBlank()) {
                Text(
                    playlist.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.inkDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (loading) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = glass.glow)
        } else {
            Icon(
                Icons.Filled.Add,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = glass.inkFaint,
            )
        }
    }
}
