package org.ytm.app

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import kotlinx.coroutines.launch
import org.ytm.app.core.Artwork
import org.ytm.app.core.Dimens
import org.ytm.app.core.DownloadRow
import org.ytm.app.core.DownloadStatus
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LoadState
import org.ytm.app.core.LocalDownloadNotificationPermission
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.LocalNowPlayingId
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

/** How the downloaded songs are ordered. */
private enum class DownloadSort(val title: String) { RECENT("Recently added"), TITLE("Title"), ARTIST("Artist") }

/**
 * The Downloads tab: Smart Offline at the top, what's playable offline with Play and
 * Shuffle, what's still on its way, and what failed.
 */
@Composable
internal fun DownloadsScreen(music: MusicRepository, rows: List<DownloadRow>, model: PlayerModel, openSmart: () -> Unit, openOnPhone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val glass = LocalGlass.current
    val requestNotifications = LocalDownloadNotificationPermission.current
    val settings by music.settings.values.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }
    var find by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(DownloadSort.RECENT) }
    var sorting by remember { mutableStateOf(false) }
    var confirmAll by remember { mutableStateOf(false) }

    fun change(action: suspend () -> Unit) {
        scope.launch { message = (load(action) as? LoadState.Failed)?.message }
    }

    val done = rows.filter { it.status == DownloadStatus.DONE }
    val active = rows.filter { it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED }
    val failed = rows.filter { it.status == DownloadStatus.FAILED }
    val needle = find.trim()
    val shown = done.filter {
        needle.isEmpty() || it.title.contains(needle, true) || it.track().artists.any { a -> a.name.contains(needle, true) }
    }.let { list ->
        when (sort) {
            DownloadSort.RECENT -> list.sortedByDescending { it.queuedAt }
            DownloadSort.TITLE -> list.sortedBy { it.title.lowercase() }
            DownloadSort.ARTIST -> list.sortedBy { it.track().artists.firstOrNull()?.name?.lowercase().orEmpty() }
        }
    }
    val bytes = done.sumOf { it.total ?: it.completed }
    // The mix counts as kept when its songs are downloaded or held whole by the song cache.
    val cached by music.songCache.songs.collectAsStateWithLifecycle()
    var mixIds by remember { mutableStateOf<List<String>>(emptyList()) }
    androidx.compose.runtime.LaunchedEffect(settings?.smartMode, settings?.smartSize, cached.size) {
        mixIds = SmartOffline.current(music).map { it.track.id }
    }
    val downloadedIds = remember(done) { done.mapTo(HashSet()) { it.videoId } }
    val mixKept = mixIds.count { it in downloadedIds || it in cached }
    val played = cached - downloadedIds

    LazyColumn(contentPadding = chromePadding()) {
        item {
            val limit = (settings?.storageLimitMb ?: 2048) * 1048576L
            ScreenHeading("Downloads", if (done.isEmpty()) "Nothing saved yet"
                else "${done.size} song${if (done.size == 1) "" else "s"} · ${Formatter.formatShortFileSize(context, bytes)} of ${Formatter.formatShortFileSize(context, limit)}")
            if (done.isNotEmpty()) LinearProgressIndicator(
                progress = { (bytes.toFloat() / limit).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter),
                color = if (bytes > limit * 0.9) Color(0xFFFFB347) else glass.glow,
            )
        }
        item { SmartOfflineCard(settings?.smartOffline == true, mixKept, openSmart) {
            change { music.settings.smartOffline(it) }
        } }
        if (played.isNotEmpty()) item { OnPhoneCard(played.size, openOnPhone) }
        message?.let { item { MessageRow(it) } }
        if (done.isNotEmpty()) item {
            Row(Modifier.padding(horizontal = Dimens.gutter, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                GlowButton("Play all", Icons.Filled.PlayArrow) { model.play(shown.map { it.track() }, 0) }
                GlassButton("Shuffle", Icons.Filled.Shuffle) { model.playShuffled(shown.map { it.track() }) }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { confirmAll = true }) { Icon(Icons.Filled.DeleteOutline, "Delete all downloads", tint = glass.inkDim) }
            }
        }
        if (active.isNotEmpty()) {
            item { SectionHeader("Downloading · ${active.size}") }
            items(active, key = { "a-" + it.videoId }) { row ->
                DownloadRowView(row) {
                    val progress = row.total?.takeIf { it > 0 }?.let { (row.completed.toFloat() / it).coerceIn(0f, 1f) }
                    Column(Modifier.width(56.dp)) {
                        if (row.status == DownloadStatus.RUNNING) {
                            if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                            else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        } else Text("Waiting", style = MaterialTheme.typography.labelSmall, color = glass.inkFaint)
                    }
                    IconButton(onClick = { change { music.downloads.remove(row.videoId, row.attempt, activeOnly = true) } }) {
                        Icon(Icons.Filled.Close, "Cancel ${row.title}", tint = glass.inkDim)
                    }
                }
            }
        }
        if (failed.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SectionHeader("Failed · ${failed.size}") }
                    TextButton(onClick = { requestNotifications(); change { music.downloads.retryAll() } },
                        modifier = Modifier.padding(end = 8.dp, top = 14.dp)) { Text("Retry all") }
                }
            }
            items(failed, key = { "f-" + it.videoId }) { row ->
                DownloadRowView(row, subtitle = row.error) {
                    Icon(Icons.Filled.ErrorOutline, null, tint = Color(0xFFFF6B6B))
                    IconButton(onClick = { requestNotifications(); change { music.downloads.retry(row.videoId) } }) {
                        Icon(Icons.Filled.Refresh, "Retry ${row.title}", tint = glass.ink)
                    }
                }
            }
        }
        if (done.isNotEmpty()) {
            item {
                Row(Modifier.padding(start = Dimens.gutter, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextField(
                        value = find, onValueChange = { find = it },
                        placeholder = { Text("Find in downloads") },
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        singleLine = true, shape = CircleShape,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = glass.fillStrong, unfocusedContainerColor = glass.fill,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    Box {
                        IconButton(onClick = { sorting = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort: ${sort.title}", tint = glass.ink) }
                        DropdownMenu(sorting, onDismissRequest = { sorting = false }) {
                            DownloadSort.entries.forEach { option ->
                                DropdownMenuItem(text = { Text(option.title + if (option == sort) "  ✓" else "") },
                                    onClick = { sort = option; sorting = false })
                            }
                        }
                    }
                }
            }
            item { SectionHeader("Downloaded") }
            if (shown.isEmpty()) item { MessageRow("No downloads match “$needle”.") }
            items(shown, key = { "d-" + it.videoId }) { row ->
                val tracks = shown.map { it.track() }
                DownloadRowView(row, subtitle = if (row.smart) "Smart Offline" else null,
                    onClick = { model.play(tracks, shown.indexOf(row)) }) {
                    IconButton(onClick = { change { music.downloads.remove(row.videoId) } }) {
                        Icon(Icons.Filled.DeleteOutline, "Delete ${row.title}", tint = glass.inkDim)
                    }
                }
            }
        }
        if (rows.isEmpty()) item {
            MessageRow("Download songs from their ⋯ menu, a whole album or playlist from its page, or turn on Smart Offline.")
        }
    }
    if (confirmAll) AlertDialog(
        onDismissRequest = { confirmAll = false },
        title = { Text("Delete all downloads?") },
        text = { Text("${done.size} songs (${Formatter.formatShortFileSize(context, bytes)}) will be removed from this phone. Smart Offline will download its mix again on Wi-Fi if it's on.") },
        confirmButton = {
            TextButton(onClick = {
                confirmAll = false
                change { rows.forEach { music.downloads.remove(it.videoId) } }
            }) { Text("Delete all") }
        },
        dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancel") } },
    )
}

@Composable
private fun DownloadRowView(row: DownloadRow, subtitle: String? = null, onClick: (() -> Unit)? = null, end: @Composable () -> Unit) {
    val glass = LocalGlass.current
    val playing = row.videoId == LocalNowPlayingId.current
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = Dimens.gutter, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
    ) {
        Artwork(row.track().thumbs, Modifier.size(48.dp))
        Column(Modifier.weight(1f)) {
            Text(row.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
                color = if (playing) glass.glow else glass.ink)
            Text(subtitle ?: row.track().artists.joinToString { it.name }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
        }
        end()
    }
}

/** Smart Offline at the top of Downloads: what it is, whether it's on, and the way to its mix. */
@Composable
private fun SmartOfflineCard(enabled: Boolean, kept: Int, open: () -> Unit, toggle: (Boolean) -> Unit) {
    val glass = LocalGlass.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 6.dp).clip(Shapes.card)
            .background(Brush.linearGradient(listOf(glass.glow.copy(alpha = 0.35f), glass.glow.copy(alpha = 0.08f))))
            .glassFill(Shapes.card).pressable(onClick = open).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.AutoAwesome, null, Modifier.size(22.dp), tint = glass.glow)
            Spacer(Modifier.width(10.dp))
            Text("Smart Offline", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = glass.ink)
            Switch(enabled, toggle, colors = SwitchDefaults.colors(checkedTrackColor = glass.glow, checkedThumbColor = Color.White))
        }
        Text(
            if (enabled) "Keeping $kept of your most-played songs ready offline. Updates on Wi-Fi."
            else "Keep the songs you play most downloaded automatically, on Wi-Fi.",
            style = MaterialTheme.typography.bodySmall, color = glass.inkDim, modifier = Modifier.padding(top = 4.dp),
        )
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("See the mix", style = MaterialTheme.typography.labelLarge, color = glass.ink)
            Spacer(Modifier.width(4.dp))
            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(16.dp), tint = glass.ink)
        }
    }
}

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
                        Modifier.fillMaxWidth().clickable { model.play(songs.map { it.track }, i) }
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

/** Below Smart Offline: the songs the song cache holds whole, which play offline without a download. */
@Composable
private fun OnPhoneCard(count: Int, open: () -> Unit) {
    val glass = LocalGlass.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 6.dp).clip(Shapes.card)
            .glassFill(Shapes.card).pressable(onClick = open).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.OfflinePin, null, Modifier.size(22.dp), tint = glass.glow)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Played on this phone", style = MaterialTheme.typography.titleMedium, color = glass.ink)
            Text("$count song${if (count == 1) "" else "s"} you've played, ready offline without downloading",
                style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
        }
        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(18.dp), tint = glass.ink)
    }
}

/**
 * The songs the song cache holds whole and that aren't downloaded, the latest played first:
 * they play offline. A song only counts once it was played to the end.
 */
@Composable
internal fun OnPhoneScreen(music: MusicRepository, model: PlayerModel, close: () -> Unit) {
    val cached by music.songCache.songs.collectAsStateWithLifecycle()
    val downloads by music.downloads.rows.collectAsStateWithLifecycle(initialValue = emptyList())
    var songs by remember { mutableStateOf<List<uniffi.ytm_ffi.Track>?>(null) }
    androidx.compose.runtime.LaunchedEffect(cached, downloads) {
        val downloaded = downloads.filter { it.status == DownloadStatus.DONE }.mapTo(HashSet()) { it.videoId }
        songs = music.plays.since(0).sortedByDescending { it.playedAt }.distinctBy { it.videoId }
            .filter { it.videoId in cached && it.videoId !in downloaded }.map { it.track() }
    }
    LazyColumn(contentPadding = chromePadding()) {
        item {
            org.ytm.app.core.GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back",
                Modifier.padding(start = Dimens.gap, top = 4.dp), onClick = close)
        }
        item {
            ScreenHeading("Played on this phone",
                "Kept by the song cache as you listened (Settings › Song cache). They play offline; the ones played longest ago make room for new ones.")
        }
        val list = songs
        when {
            list == null -> item { org.ytm.app.core.SkeletonRows(6) }
            list.isEmpty() -> item { MessageRow("Nothing here yet. Songs you play to the end stay on the phone.") }
            else -> {
                item {
                    Row(Modifier.padding(horizontal = Dimens.gutter, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlowButton("Play", Icons.Filled.PlayArrow) { model.play(list, 0) }
                        GlassButton("Shuffle", Icons.Filled.Shuffle) { model.playShuffled(list) }
                    }
                }
                items(list.size) { i -> TrackRow(list, i) }
            }
        }
    }
}
