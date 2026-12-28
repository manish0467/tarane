package org.ytm.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.ytm.app.core.Dimens
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LocalDownloadNotificationPermission
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.PillSegmentedControl
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.Shapes
import org.ytm.app.core.SkeletonRows
import org.ytm.app.core.SpotifyTransferReport
import org.ytm.app.core.chromePadding
import org.ytm.app.core.glassFill
import org.ytm.app.core.pressable
import org.ytm.app.core.readableMessage
import uniffi.ytm_ffi.SignInResult
import uniffi.ytm_ffi.SignInSite
import uniffi.ytm_ffi.SpotifyPlaylist
import uniffi.ytm_ffi.YtmException

/** Spotify's green, for the brand's own tile and progress. */
private val SpotifyGreen = Color(0xFF1ED760)

/**
 * Spotify transfer, in two parts: Import (pick playlists, tap anywhere on a row) and
 * Results (one card per playlist imported, with the songs that didn't match folded away).
 */
@Composable
internal fun SpotifyTransferScreen(music: MusicRepository, close: () -> Unit) {
    val glass = LocalGlass.current
    val transfers = music.spotifyTransfers
    val linked by transfers.linked.collectAsStateWithLifecycle()
    val jobs by transfers.jobs.collectAsStateWithLifecycle(initialValue = emptyList())
    val job = jobs.firstOrNull { !it.state.isFinished } ?: jobs.maxByOrNull { info ->
        info.tags.firstNotNullOfOrNull { it.removePrefix("started-").toLongOrNull() } ?: 0L
    }
    val running = job != null && !job.state.isFinished
    val requestNotifications = LocalDownloadNotificationPermission.current
    val scope = rememberCoroutineScope()
    var playlists by remember { mutableStateOf<List<SpotifyPlaylist>?>(null) }
    var selected by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var linkNew by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var signedOut by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var reports by remember { mutableStateOf(emptyList<SpotifyTransferReport>()) }
    // Import first; Results once there's a transfer to show.
    var tab by rememberSaveable { mutableIntStateOf(-1) }
    if (tab == -1 && job != null) tab = 1
    val shown = tab.coerceAtLeast(0)

    fun refresh(signIn: Boolean = false) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                val client = music.client()
                if (signIn && client.signIn(SignInSite.SPOTIFY) != SignInResult.SIGNED_IN) return@launch
                playlists = client.spotifyPlaylists()
                signedOut = false
            } catch (e: CancellationException) { throw e }
            catch (_: YtmException.SignInRequired) { playlists = null; signedOut = true }
            catch (e: Exception) { message = e.readableMessage() }
            finally { busy = false }
        }
    }

    LaunchedEffect(Unit) { refresh() }
    LaunchedEffect(job?.id, job?.state) {
        reports = emptyList()
        if (job != null && job.state.isFinished) {
            try { reports = transfers.results(job.id) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "Could not read the transfer results." }
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding(extraBottom = 104.dp)) {
            item { GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.padding(start = Dimens.gap, top = 4.dp), onClick = close) }
            item { ScreenHeading("Spotify", "Bring your playlists and Liked Songs to YouTube Music, as private playlists") }
            item {
                PillSegmentedControl(listOf("Import", "Results" + if (running) " · running" else ""), shown,
                    Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 6.dp)) { tab = it }
            }
            message?.let { item { MessageRow(it) } }
            if (shown == 0) {
                // ----- Import
                item { AccountCard(signedOut, playlists != null, busy, onSignIn = { refresh(signIn = true) }, onSignOut = {
                    busy = true
                    scope.launch {
                        try {
                            music.client().signOut(SignInSite.SPOTIFY)
                            playlists = null; selected = arrayListOf(); signedOut = true
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { message = e.readableMessage() }
                        finally { busy = false }
                    }
                }) }
                val list = playlists
                when {
                    list == null && busy -> item { SkeletonRows(6) }
                    list == null && !signedOut -> item { MessageRow("Couldn't load your Spotify playlists.") { refresh() } }
                    list != null -> {
                        item {
                            SettingSwitch("Link new imports", linkNew, enabled = !running,
                                subtitle = "Sync adds new Spotify songs and keeps your edits in YouTube Music") { linkNew = it }
                        }
                        item {
                            Row(Modifier.padding(start = Dimens.gutter, end = 8.dp, top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Your playlists · ${list.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = glass.ink)
                                TextButton(onClick = {
                                    selected = if (selected.size == list.size) arrayListOf() else ArrayList(list.map { it.id })
                                }) { Text(if (selected.size == list.size) "Clear" else "Select all") }
                            }
                        }
                        items(list, key = { it.id }) { playlist ->
                            val on = playlist.id in selected
                            val liked = playlist.name.equals("Liked Songs", ignoreCase = true)
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 4.dp)
                                    .clip(Shapes.card).background(if (on) SpotifyGreen.copy(alpha = 0.14f) else Color.Transparent)
                                    .clickable {
                                        selected = if (on) ArrayList(selected - playlist.id) else ArrayList(selected + playlist.id)
                                    }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
                            ) {
                                Box(
                                    Modifier.size(48.dp).clip(Shapes.art).background(
                                        if (liked) Brush.linearGradient(listOf(Color(0xFF4F38E8), Color(0xFFA6E4D8)))
                                        else Brush.linearGradient(listOf(glass.fillStrong, glass.fill)),
                                    ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(if (liked) Icons.Filled.Favorite else Icons.AutoMirrored.Filled.QueueMusic, null,
                                        Modifier.size(22.dp), tint = if (liked) Color.White else glass.inkDim)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(playlist.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.titleSmall, color = glass.ink)
                                    playlist.count?.let {
                                        Text("$it song${if (it == 1uL) "" else "s"}", style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                                    }
                                    if (playlist.id in linked) {
                                        Text("Linked for updates", style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                                    }
                                }
                                if (playlist.id in linked) TextButton(onClick = { transfers.unlink(playlist.id) }, enabled = !running) {
                                    Text("Unlink")
                                }
                                Icon(if (on) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                                    if (on) "Selected" else "Not selected", tint = if (on) SpotifyGreen else glass.inkFaint)
                            }
                        }
                    }
                }
            } else {
                // ----- Results
                if (job == null) item { MessageRow("Nothing imported yet. Pick playlists under Import.") }
                val active = job?.takeIf { !it.state.isFinished }
                if (active != null) item {
                    val progress = active.progress
                    val total = progress.getLong("total", 0)
                    val done = progress.getLong("done", 0)
                    Column(Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp).glassFill(Shapes.card).padding(16.dp)) {
                        Text(progress.getString("name") ?: "Spotify transfer", style = MaterialTheme.typography.titleMedium, color = glass.ink)
                        Text(progress.getString("stage") ?: "Waiting to start", style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                        Spacer(Modifier.height(10.dp))
                        if (total > 0) LinearProgressIndicator(progress = { (done.toFloat() / total).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(), color = SpotifyGreen)
                        else LinearProgressIndicator(Modifier.fillMaxWidth(), color = SpotifyGreen)
                        TextButton({ transfers.cancel(active.id) }) { Text("Cancel transfer") }
                    }
                }
                if (job != null && job.state.isFinished) item {
                    val status = when (job.state) {
                        WorkInfo.State.SUCCEEDED -> "Transfer complete. The playlists are in your Library."
                        WorkInfo.State.CANCELLED -> "Transfer cancelled. Songs already imported stay in your Library."
                        WorkInfo.State.FAILED -> job.outputData.getString("error")
                            ?: if (reports.none { it.error != null }) "Transfer failed." else "Transfer stopped partway."
                        else -> null
                    }
                    status?.let { Text(it, Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp), color = glass.inkDim) }
                }
                items(reports, key = { it.name }) { report -> ReportCard(report) }
            }
        }
        // The import button stays in reach while picking.
        if (shown == 0 && playlists != null) {
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 12.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                GlowButton(
                    when {
                        running -> "A transfer is running"
                        selected.isEmpty() -> "Pick playlists to import"
                        selected.all { it in linked } -> "Sync selected"
                        selected.any { it in linked } -> "Import or sync selected"
                        else -> "Import ${selected.size} playlist${if (selected.size == 1) "" else "s"}"
                    },
                    Icons.Filled.SwapHoriz, enabled = selected.isNotEmpty() && !busy && !running,
                ) {
                    try {
                        requestNotifications()
                        transfers.start(playlists.orEmpty().filter { it.id in selected }, linkNew)
                        selected = arrayListOf()
                        tab = 1
                    } catch (_: Exception) { message = "Could not queue the transfer." }
                }
            }
        }
    }
}

@Composable
private fun AccountCard(signedOut: Boolean, signedIn: Boolean, busy: Boolean, onSignIn: () -> Unit, onSignOut: () -> Unit) {
    val glass = LocalGlass.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 8.dp).glassFill(Shapes.card).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(SpotifyGreen), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.SwapHoriz, null, tint = Color.Black)
        }
        Column(Modifier.weight(1f)) {
            Text(if (signedIn) "Connected to Spotify" else "Spotify", style = MaterialTheme.typography.titleSmall, color = glass.ink)
            Text(if (signedIn) "Pick what to bring over below" else "Sign in to see your playlists",
                style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
        }
        if (signedOut || !signedIn) GlassButton("Sign in", enabled = !busy, onClick = onSignIn)
        else TextButton(onClick = onSignOut, enabled = !busy) { Text("Sign out") }
    }
}

/** One imported playlist: how many came across, and the songs without a confident match, folded. */
@Composable
private fun ReportCard(report: SpotifyTransferReport) {
    val glass = LocalGlass.current
    var open by rememberSaveable(report.name) { mutableStateOf(false) }
    val total = report.added + report.missing.size
    Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 6.dp).glassFill(Shapes.card)) {
        Row(
            Modifier.fillMaxWidth().then(if (report.missing.isNotEmpty()) Modifier.pressable { open = !open } else Modifier).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(report.name, style = MaterialTheme.typography.titleMedium, color = glass.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("${report.added} added", SpotifyGreen)
                    if (report.missing.isNotEmpty()) Pill("${report.missing.size} not matched", Color(0xFFFFB347))
                    if (report.skipped > 0) Pill("${report.skipped} skipped", glass.inkFaint)
                }
                if (total > 0) LinearProgressIndicator(progress = { report.added.toFloat() / total },
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp), color = SpotifyGreen)
                report.error?.let { Text(it, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = Color(0xFFFF6B6B)) }
            }
            if (report.missing.isNotEmpty()) Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                if (open) "Hide songs without a match" else "Show songs without a match", tint = glass.inkDim)
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
                Text("Without a confident match", style = MaterialTheme.typography.labelMedium, color = glass.inkDim,
                    modifier = Modifier.padding(bottom = 6.dp))
                report.missing.forEach { song ->
                    Text(song, style = MaterialTheme.typography.bodySmall, color = glass.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(vertical = 3.dp))
                }
            }
        }
    }
}

@Composable
private fun Pill(text: String, color: Color) {
    Text(text, Modifier.clip(CircleShape).background(color.copy(alpha = 0.16f)).padding(horizontal = 9.dp, vertical = 3.dp),
        style = MaterialTheme.typography.labelSmall, color = color)
}
