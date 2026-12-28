package org.ytm.app

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.ytm.app.core.Artwork
import org.ytm.app.core.CoverMosaic
import org.ytm.app.core.OFFLINE_PLAYLIST
import org.ytm.app.core.offlinePlaylistSubtitle
import org.ytm.app.core.Dimens
import org.ytm.app.core.DownloadRow
import org.ytm.app.core.DownloadStatus
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.PlayButton
import org.ytm.app.core.LoadState
import org.ytm.app.core.LocalDownloadNotificationPermission
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.LocalTabReselect
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.SectionHeader
import org.ytm.app.core.Shapes
import org.ytm.app.core.SmartOffline
import org.ytm.app.core.TrackRow
import org.ytm.app.core.chromePadding
import org.ytm.app.core.glassFill
import org.ytm.app.core.load
import org.ytm.app.core.pressable

/**
 * The Downloads tab, kept quiet like a library page: how much is saved, the Offline playlist
 * (every downloaded song, opened as one playlist), and one card for Smart Offline and the songs
 * played on this phone. Downloads still on their way and ones that failed fold into one line.
 */
@Composable
internal fun DownloadsScreen(
    music: MusicRepository, rows: List<DownloadRow>, model: PlayerModel,
    openSmart: () -> Unit, openOnPhone: () -> Unit, openOffline: () -> Unit,
    headerAction: (@Composable () -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val glass = LocalGlass.current
    val list = rememberLazyListState()
    val tabReselect = LocalTabReselect.current
    androidx.compose.runtime.LaunchedEffect(tabReselect, list) {
        tabReselect.collectLatest { route ->
            if (route == "downloads") list.animateScrollToItem(0)
        }
    }
    val requestNotifications = LocalDownloadNotificationPermission.current
    val settings by music.settings.values.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }
    var queueOpen by rememberSaveable { mutableStateOf(false) }

    fun change(action: suspend () -> Unit) {
        scope.launch { message = (load(action) as? LoadState.Failed)?.message }
    }

    val done = rows.filter { it.status == DownloadStatus.DONE }
    val active = rows.filter { it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED }
    val failed = rows.filter { it.status == DownloadStatus.FAILED }
    val paused = rows.filter { it.status == DownloadStatus.PAUSED }
    val gone = done.filter { it.unavailable }
    var showGone by rememberSaveable { mutableStateOf(false) }
    val offline = remember(done) { done.offlineOrder().map { it.track() } }
    val bytes = done.sumOf { it.total ?: it.completed }
    // The mix counts as kept when its songs are downloaded or held whole by the song cache.
    val cached by music.songCache.songs.collectAsStateWithLifecycle()
    var mixIds by remember { mutableStateOf<List<String>?>(null) }
    androidx.compose.runtime.LaunchedEffect(settings?.smartMode, settings?.smartSize, cached.size) {
        mixIds = SmartOffline.current(music).map { it.track.id }
    }
    val downloadedIds = remember(done) { done.mapTo(HashSet()) { it.videoId } }
    val mixKept = mixIds?.count { it in downloadedIds || it in cached } ?: 0
    val played = cached - downloadedIds
    var hasLocalPerm by remember { mutableStateOf(org.ytm.app.core.hasLocalAudioPermission(context)) }
    var localTracks by remember { mutableStateOf<List<uniffi.ytm_ffi.Track>>(emptyList()) }
    var localExpanded by rememberSaveable { mutableStateOf(false) }
    var scanningLocal by remember { mutableStateOf(false) }
    val localPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasLocalPerm = granted
        if (granted) {
            scope.launch {
                scanningLocal = true
                localTracks = org.ytm.app.core.scanLocalAudioTracks(context)
                scanningLocal = false
                localExpanded = true
            }
        }
    }
    androidx.compose.runtime.LaunchedEffect(hasLocalPerm) {
        if (hasLocalPerm) {
            scanningLocal = true
            localTracks = org.ytm.app.core.scanLocalAudioTracks(context)
            scanningLocal = false
        }
    }

    LazyColumn(state = list, contentPadding = chromePadding()) {
        item {
            val limit = (settings?.storageLimitMb ?: 2048) * 1048576L
            ScreenHeading(
                "Downloads",
                if (done.isEmpty()) "Nothing saved yet"
                else "${done.size} song${if (done.size == 1) "" else "s"} · ${Formatter.formatShortFileSize(context, bytes)} of ${Formatter.formatShortFileSize(context, limit)}",
                action = headerAction,
            )
            if (done.isNotEmpty()) LinearProgressIndicator(
                progress = { (bytes.toFloat() / limit).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = Dimens.gutter, bottom = 12.dp).height(3.dp).clip(CircleShape),
                color = if (bytes > limit * 0.9) Color(0xFFFFB347) else glass.glow,
                trackColor = glass.fill,
                drawStopIndicator = {},
            )
        }
        // Every download, as one playlist you open, play and shuffle.
        if (done.isNotEmpty()) item { OfflinePlaylistCard(offline, model, openOffline) }
        item {
            SmartOfflineCard(
                enabled = settings?.smartOffline == true,
                kept = mixKept,
                noHistory = mixIds?.isEmpty() == true,
                openSmart = openSmart,
            ) {
                change { music.settings.smartOffline(it) }
            }
        }
        val onPhoneCount = done.size + played.size
        if (onPhoneCount > 0) {
            item {
                CachedOfflineMixCard(
                    played = onPhoneCount,
                    cachedOnly = done.isEmpty(),
                    openOnPhone = openOnPhone,
                )
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 6.dp).clip(Shapes.card)
                    .glassFill(Shapes.card).pressable {
                        if (!hasLocalPerm) localPermissionLauncher.launch(org.ytm.app.core.localAudioPermission())
                        else localExpanded = !localExpanded
                    }
                    .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.FolderOpen, null, Modifier.size(22.dp), tint = glass.glow)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Local audio files", style = MaterialTheme.typography.titleSmall, color = glass.ink)
                    Text(
                        when {
                            !hasLocalPerm -> "Allow audio access to play MP3/FLAC/M4A files on this phone"
                            scanningLocal -> "Scanning audio files…"
                            localTracks.isEmpty() -> "No local music files found"
                            else -> "${localTracks.size} file${if (localTracks.size == 1) "" else "s"} on this phone"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.inkDim,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (hasLocalPerm && localTracks.isNotEmpty()) {
                    IconButton(onClick = { model.playPlaylist(localTracks, 0, org.ytm.app.core.LOCAL_MUSIC_PLAYLIST_KEY, null) }) {
                        Icon(Icons.Filled.PlayArrow, "Play local music", tint = glass.ink)
                    }
                    IconButton(onClick = { model.playPlaylist(localTracks.shuffled(), 0, org.ytm.app.core.LOCAL_MUSIC_PLAYLIST_KEY, null) }) {
                        Icon(Icons.Filled.Shuffle, "Shuffle local music", tint = glass.inkDim)
                    }
                    Icon(if (localExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = glass.inkDim)
                } else if (!hasLocalPerm) {
                    TextButton(onClick = { localPermissionLauncher.launch(org.ytm.app.core.localAudioPermission()) }) {
                        Text("Allow")
                    }
                } else {
                    IconButton(onClick = {
                        scope.launch {
                            scanningLocal = true
                            localTracks = org.ytm.app.core.scanLocalAudioTracks(context)
                            scanningLocal = false
                        }
                    }) {
                        Icon(Icons.Filled.Refresh, "Rescan local music", tint = glass.inkDim)
                    }
                }
            }
        }
        if (hasLocalPerm && localExpanded && localTracks.isNotEmpty()) {
            items(localTracks.size, key = { idx -> "local-" + localTracks[idx].id }) { idx ->
                TrackRow(
                    songs = localTracks,
                    index = idx,
                    playlistKey = org.ytm.app.core.LOCAL_MUSIC_PLAYLIST_KEY,
                )
            }
        }
        message?.let { item { MessageRow(it) } }
        if (active.isNotEmpty() || failed.isNotEmpty() || paused.isNotEmpty()) {
            item {
                QueueSummary(active, failed, paused, queueOpen, { queueOpen = !queueOpen },
                    pauseAll = { change { music.downloads.pause(active.map { it.videoId }) } },
                    resumeAll = { requestNotifications(); change { music.downloads.resume(paused.map { it.videoId }) } },
                ) {
                    requestNotifications(); change { music.downloads.retryAll() }
                }
            }
            if (queueOpen) {
                items(active, key = { "a-" + it.videoId }) { row ->
                    DownloadRowView(row, subtitle = row.error ?: row.track().artists.joinToString { it.name }) {
                        val progress = row.total?.takeIf { it > 0 }?.let { (row.completed.toFloat() / it).coerceIn(0f, 1f) }
                        Column(Modifier.width(56.dp)) {
                            if (row.status == DownloadStatus.RUNNING) {
                                if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                                else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                            } else Text("Waiting", style = MaterialTheme.typography.labelSmall, color = glass.inkFaint)
                        }
                        IconButton(onClick = { change { music.downloads.pause(listOf(row.videoId)) } }) {
                            Icon(Icons.Filled.Pause, "Pause ${row.title}", tint = glass.ink)
                        }
                        IconButton(onClick = { change { music.downloads.remove(row.videoId, row.attempt, activeOnly = true) } }) {
                            Icon(Icons.Filled.Close, "Cancel ${row.title}", tint = glass.inkDim)
                        }
                    }
                }
                items(paused, key = { "p-" + it.videoId }) { row ->
                    DownloadRowView(row, subtitle = "Paused") {
                        IconButton(onClick = { requestNotifications(); change { music.downloads.resume(listOf(row.videoId)) } }) {
                            Icon(Icons.Filled.PlayArrow, "Resume ${row.title}", tint = glass.ink)
                        }
                        IconButton(onClick = { change { music.downloads.remove(row.videoId) } }) {
                            Icon(Icons.Filled.Close, "Cancel ${row.title}", tint = glass.inkDim)
                        }
                    }
                }
                items(failed, key = { "f-" + it.videoId }) { row ->
                    DownloadRowView(row, subtitle = row.error, failed = true) {
                        IconButton(onClick = { requestNotifications(); change { music.downloads.retry(row.videoId) } }) {
                            Icon(Icons.Filled.Refresh, "Retry ${row.title}", tint = glass.ink)
                        }
                        IconButton(onClick = { change { music.downloads.remove(row.videoId) } }) {
                            Icon(Icons.Filled.Close, "Remove ${row.title}", tint = glass.inkDim)
                        }
                    }
                }
            }
        }
        // Songs YouTube Music no longer has: still on the phone, yours to remove.
        if (gone.isNotEmpty()) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 6.dp).clip(Shapes.card)
                        .glassFill(Shapes.card).pressable { showGone = !showGone }
                        .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.ErrorOutline, null, Modifier.size(20.dp), tint = FAILED)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${gone.size} no longer on YouTube Music", style = MaterialTheme.typography.titleSmall, color = glass.ink)
                        Text("Removed or no longer licensed. They still play here", style = MaterialTheme.typography.bodySmall,
                            color = glass.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = { change { gone.forEach { music.downloads.remove(it.videoId) } } }) { Text("Remove") }
                    Icon(if (showGone) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, if (showGone) "Hide" else "Show",
                        Modifier.padding(end = 8.dp).size(22.dp), tint = glass.inkDim)
                }
            }
            if (showGone) items(gone, key = { "g-" + it.videoId }) { row ->
                DownloadRowView(row) {
                    IconButton(onClick = { change { music.downloads.remove(row.videoId) } }) {
                        Icon(Icons.Filled.Close, "Remove ${row.title}", tint = glass.inkDim)
                    }
                }
            }
        }
        if (rows.isEmpty()) item {
            MessageRow("Download songs from their ⋯ menu, a whole album or playlist from its page, or turn on Smart Offline.")
        }
    }
}

/** The Offline playlist in Downloads: its cover, name and size, and Play; tap to open it. */
@Composable
private fun OfflinePlaylistCard(songs: List<uniffi.ytm_ffi.Track>, model: PlayerModel, open: () -> Unit) {
    val glass = LocalGlass.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 8.dp).clip(Shapes.card)
            .glassFill(Shapes.card).pressable(onClick = open).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        CoverMosaic(songs, Modifier.size(76.dp), shape = Shapes.art)
        Column(Modifier.weight(1f)) {
            Text(OFFLINE_PLAYLIST, style = MaterialTheme.typography.titleMedium, color = glass.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(offlinePlaylistSubtitle(songs.size), style = MaterialTheme.typography.bodySmall, color = glass.inkDim,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        org.ytm.app.core.GlassIconButton(Icons.Filled.Shuffle, "Shuffle $OFFLINE_PLAYLIST", size = 44.dp) { model.playShuffled(songs) }
        // One song on the phone, playing, with "Tap the playing song to pause" on: this pauses and resumes it.
        val toggles = org.ytm.app.core.playTogglesSong(songs, 0)
        val pausing = toggles && org.ytm.app.core.LocalNowPlayingActive.current
        org.ytm.app.core.GlassIconButton(if (pausing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            (if (pausing) "Pause " else "Play ") + OFFLINE_PLAYLIST, size = 44.dp, tint = glass.glow) {
            if (toggles) model.tap(songs, 0) else model.play(songs, 0)
        }
    }
}

/** A download still on its way or one that failed: the song, why (two lines, so the reason reads), and what to do. */
@Composable
private fun DownloadRowView(row: DownloadRow, subtitle: String? = null, failed: Boolean = false, end: @Composable () -> Unit) {
    val glass = LocalGlass.current
    Row(
        Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
    ) {
        Artwork(row.track().thumbs, Modifier.size(44.dp))
        Column(Modifier.weight(1f)) {
            Text(row.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, color = glass.ink)
            Text(subtitle ?: row.track().artists.joinToString { it.name }, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = if (failed) FAILED.copy(alpha = 0.85f) else glass.inkDim)
        }
        end()
    }
}

/** One line for every download that isn't done: how many are coming, how many failed; tap to see them. */
@Composable
private fun QueueSummary(
    active: List<DownloadRow>, failed: List<DownloadRow>, paused: List<DownloadRow>, open: Boolean, toggle: () -> Unit,
    pauseAll: () -> Unit, resumeAll: () -> Unit, retryAll: () -> Unit,
) {
    val glass = LocalGlass.current
    val title = listOfNotNull(
        active.size.takeIf { it > 0 }?.let { "Downloading $it" },
        paused.size.takeIf { it > 0 }?.let { "$it paused" },
        failed.size.takeIf { it > 0 }?.let { "$it failed" },
    ).joinToString(" · ")
    val detail = active.firstNotNullOfOrNull { it.error } ?: when {
        active.isNotEmpty() -> "Saving to this phone"
        paused.isNotEmpty() -> "Resume when you're ready"
        else -> "Tap to see why"
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 6.dp).clip(Shapes.card)
            .glassFill(Shapes.card).pressable(onClick = toggle).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (active.isNotEmpty()) Icons.Filled.Downloading else Icons.Filled.ErrorOutline, null, Modifier.size(20.dp),
            tint = if (active.isNotEmpty()) glass.glow else FAILED)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = glass.ink)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = glass.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        when {
            active.isNotEmpty() -> TextButton(onClick = pauseAll) { Text("Pause") }
            paused.isNotEmpty() -> TextButton(onClick = resumeAll) { Text("Resume") }
        }
        if (failed.isNotEmpty()) TextButton(onClick = retryAll) { Text("Retry") }
        Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, if (open) "Hide" else "Show",
            Modifier.padding(end = 8.dp).size(22.dp), tint = glass.inkDim)
    }
}

/** Smart Offline auto-download card (strictly off unless the user enables it). */
@Composable
private fun SmartOfflineCard(
    enabled: Boolean,
    kept: Int,
    noHistory: Boolean,
    openSmart: () -> Unit,
    toggle: (Boolean) -> Unit,
) {
    val glass = LocalGlass.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 6.dp).clip(Shapes.card)
            .then(
                if (enabled) Modifier.background(Brush.linearGradient(listOf(glass.glow.copy(alpha = 0.28f), glass.glow.copy(alpha = 0.06f))))
                else Modifier,
            )
            .glassFill(Shapes.card),
    ) {
        OfflineCardRow(
            Icons.Filled.AutoAwesome,
            "Smart Offline",
            when {
                !enabled -> "Off · turn on to auto-save your most-played songs on Wi-Fi"
                noHistory -> "On · play a few songs and your favourites will save automatically"
                else -> "On · $kept of your most-played songs ready on Wi-Fi"
            },
            openSmart,
        ) { Switch(enabled, toggle, colors = SwitchDefaults.colors(checkedTrackColor = glass.glow, checkedThumbColor = Color.White)) }
    }
}

/** Separate card for songs already cached from listening or manually downloaded. */
@Composable
private fun CachedOfflineMixCard(
    played: Int,
    cachedOnly: Boolean,
    openOnPhone: () -> Unit,
) {
    val glass = LocalGlass.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 6.dp).clip(Shapes.card)
            .glassFill(Shapes.card),
    ) {
        OfflineCardRow(
            Icons.Filled.OfflinePin,
            if (cachedOnly) "Cached from listening" else "On this phone",
            "$played song${if (played == 1) "" else "s"} ready offline · sort, filter, shuffle",
            openOnPhone,
        ) { Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.padding(horizontal = 12.dp).size(18.dp), tint = glass.ink) }
    }
}

@Composable
private fun OfflineCardRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, open: () -> Unit, end: @Composable () -> Unit) {
    val glass = LocalGlass.current
    Row(
        Modifier.fillMaxWidth().pressable(onClick = open).padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = glass.glow)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = glass.ink)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = glass.inkDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        end()
    }
}

private val FAILED = Color(0xFFFF6B6B)

/** Smart Offline's settings and its current mix, with the reason for each song. */
@Composable
internal fun SmartOfflineScreen(music: MusicRepository, model: PlayerModel, close: () -> Unit) {
    val glass = LocalGlass.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by music.settings.values.collectAsStateWithLifecycle()
    val downloads by music.downloads.rows.collectAsStateWithLifecycle(initialValue = emptyList())
    val kept = remember(downloads) { downloads.filter { it.status == DownloadStatus.DONE }.mapTo(HashSet()) { it.videoId } }
    val cached by music.songCache.songs.collectAsStateWithLifecycle()
    var mix by remember { mutableStateOf<List<org.ytm.app.core.RankedSong>?>(null) }
    androidx.compose.runtime.LaunchedEffect(settings?.smartMode, settings?.smartSize) { mix = SmartOffline.current(music) }
    LazyColumn(contentPadding = chromePadding()) {
        item {
            org.ytm.app.core.GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back",
                Modifier.padding(start = Dimens.gap, top = 4.dp), onClick = close)
        }
        item { ScreenHeading("Smart Offline", "Built only from what you've played on this phone in the last ${SmartOffline.WINDOW_DAYS} days") }
        val prefs = settings ?: return@LazyColumn
        item {
            Column(Modifier.padding(horizontal = Dimens.gutter).glassFill(Shapes.card).padding(vertical = 8.dp)) {
                SettingSwitch("Keep the mix downloaded", prefs.smartOffline, subtitle = "On Wi-Fi, when the battery isn't low") {
                    scope.launch { music.settings.smartOffline(it) }
                }
                Text("How many songs", Modifier.padding(start = 16.dp, top = 10.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.titleSmall, color = glass.ink)
                org.ytm.app.core.PillSegmentedControl(org.ytm.app.core.SMART_SIZES.map { "$it" },
                    org.ytm.app.core.SMART_SIZES.indexOf(prefs.smartSize).coerceAtLeast(0),
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp)) { scope.launch { music.settings.smartSize(org.ytm.app.core.SMART_SIZES[it]) } }
                Text("Lean towards", Modifier.padding(start = 16.dp, top = 14.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.titleSmall, color = glass.ink)
                val modes = org.ytm.app.core.SmartMode.entries
                org.ytm.app.core.PillSegmentedControl(modes.map { it.title }, modes.indexOf(prefs.smartMode),
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp)) { scope.launch { music.settings.smartMode(modes[it]) } }
                Text(prefs.smartMode.explain, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
                    style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                if (prefs.smartOffline) TextButton(onClick = { SmartOffline.runNow(context) }, modifier = Modifier.padding(start = 8.dp)) {
                    Text("Update now (on Wi-Fi)")
                }
            }
        }
        val songs = mix
        when {
            songs == null -> item { org.ytm.app.core.SkeletonRows(6) }
            songs.isEmpty() -> item {
                MessageRow("Nothing to keep yet. Songs count once you've listened to half of them (or four minutes); play some and they'll show up here.")
            }
            else -> {
                item {
                    Row(Modifier.padding(horizontal = Dimens.gutter, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlowButton("Play the mix", Icons.Filled.PlayArrow) { model.play(songs.map { it.track }, 0) }
                        GlassButton("Shuffle", Icons.Filled.Shuffle) { model.playShuffled(songs.map { it.track }) }
                    }
                }
                item { SectionHeader("The mix · ${songs.size}") }
                items(songs.size) { i ->
                    val song = songs[i]
                    Row(
                        Modifier.fillMaxWidth().clickable { model.tap(songs.map { it.track }, i) }
                            .padding(horizontal = Dimens.gutter, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
                    ) {
                        Text("${i + 1}", Modifier.width(24.dp), style = MaterialTheme.typography.titleSmall, color = glass.inkFaint)
                        Artwork(song.track.thumbs, Modifier.size(48.dp))
                        Column(Modifier.weight(1f)) {
                            Text(song.track.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleSmall, color = glass.ink)
                            Text(song.reason, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                        }
                        if (song.track.id in kept) Icon(Icons.Filled.DownloadDone, "Downloaded",
                            Modifier.size(18.dp), tint = glass.glow)
                        else if (song.track.id in cached) Icon(Icons.Filled.OfflinePin, "On this phone (song cache)",
                            Modifier.size(18.dp), tint = glass.inkDim)
                    }
                }
            }
        }
    }
}

/** How the offline mix is ordered. */
private enum class MixSort(val title: String) { ADDED("Latest first"), TITLE("Title"), ARTIST("Artist") }

/**
 * The offline mix: every song on the phone (downloads, then songs the song cache holds whole,
 * latest first), to play or shuffle, sorted and narrowed to one artist. YouTube Music gives no
 * genre or mood for a song, so those can't be filtered here.
 */
@Composable
internal fun OnPhoneScreen(music: MusicRepository, model: PlayerModel, close: () -> Unit) {
    val glass = LocalGlass.current
    val songs by music.songsOnPhone.collectAsStateWithLifecycle(initialValue = null)
    var sort by rememberSaveable { mutableStateOf(MixSort.ADDED) }
    var artist by rememberSaveable { mutableStateOf<String?>(null) }
    var sorting by remember { mutableStateOf(false) }
    val all = songs
    // The artists with the most songs here, for the filter chips.
    val artists = remember(all) {
        all.orEmpty().mapNotNull { it.artists.firstOrNull()?.name }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.take(12).map { it.key }
    }
    val shown = remember(all, sort, artist) {
        all.orEmpty().filter { artist == null || it.artists.firstOrNull()?.name == artist }.let { list ->
            when (sort) {
                MixSort.ADDED -> list
                MixSort.TITLE -> list.sortedBy { it.title.lowercase() }
                MixSort.ARTIST -> list.sortedBy { it.artists.firstOrNull()?.name?.lowercase().orEmpty() }
            }
        }
    }
    LazyColumn(contentPadding = chromePadding()) {
        item {
            org.ytm.app.core.GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back",
                Modifier.padding(start = Dimens.gap, top = 4.dp), onClick = close)
        }
        item {
            ScreenHeading("Offline mix", all?.let { "${it.size} song${if (it.size == 1) "" else "s"} on this phone · they play with no connection" })
        }
        when {
            all == null -> item { org.ytm.app.core.SkeletonRows(6) }
            all.isEmpty() -> item {
                MessageRow("Nothing here yet. Download songs, or play them to the end, and they'll play offline.")
            }
            else -> {
                item {
                    Row(Modifier.padding(start = Dimens.gutter, end = 8.dp, top = 12.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        PlayButton(shown, 0)
                        GlassButton("Shuffle", Icons.Filled.Shuffle) { model.playShuffled(shown) }
                        Spacer(Modifier.weight(1f))
                        Box {
                            IconButton(onClick = { sorting = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort: ${sort.title}", tint = glass.ink) }
                            DropdownMenu(sorting, onDismissRequest = { sorting = false }) {
                                MixSort.entries.forEach { option ->
                                    DropdownMenuItem(text = { Text(option.title + if (option == sort) "  ✓" else "") },
                                        onClick = { sort = option; sorting = false })
                                }
                            }
                        }
                    }
                }
                if (artists.size > 1) item {
                    androidx.compose.foundation.lazy.LazyRow(
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = Dimens.gutter, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item { org.ytm.app.core.GlassChip("All artists", artist == null) { artist = null } }
                        items(artists.size) { i ->
                            val name = artists[i]
                            org.ytm.app.core.GlassChip(name, artist == name) { artist = if (artist == name) null else name }
                        }
                    }
                }
                items(shown.size, key = { "m-" + shown[it].id }) { TrackRow(shown, it) }
            }
        }
    }
}
