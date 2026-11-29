package org.ytm.app

import org.ytm.app.core.GlassIconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.ytm.app.core.LocalDownloadNotificationPermission
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.SpotifyTransferReport
import org.ytm.app.core.readableMessage
import uniffi.ytm_ffi.SignInResult
import uniffi.ytm_ffi.SignInSite
import uniffi.ytm_ffi.SpotifyPlaylist
import uniffi.ytm_ffi.YtmException

@Composable
internal fun SpotifyTransferScreen(music: MusicRepository, close: () -> Unit) {
    val transfers = music.spotifyTransfers
    val jobs by transfers.jobs.collectAsStateWithLifecycle(initialValue = emptyList())
    val job = jobs.firstOrNull { !it.state.isFinished } ?: jobs.maxByOrNull { info ->
        info.tags.firstNotNullOfOrNull { it.removePrefix("started-").toLongOrNull() } ?: 0L
    }
    val requestNotifications = LocalDownloadNotificationPermission.current
    val scope = rememberCoroutineScope()
    var playlists by remember { mutableStateOf<List<SpotifyPlaylist>?>(null) }
    var selected by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var busy by remember { mutableStateOf(false) }
    var signedOut by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var reports by remember { mutableStateOf(emptyList<SpotifyTransferReport>()) }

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

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            GlassIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", Modifier.padding(start = 12.dp, top = 4.dp), onClick = close)
            Text("Spotify transfer", style = MaterialTheme.typography.headlineSmall)
            Text("Import playlists or Liked Songs into private YouTube Music playlists. Songs without a confident match are skipped.")
            message?.let { Text(it) }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (job != null && !job.state.isFinished) {
            item {
                val progress = job.progress
                val total = progress.getLong("total", 0)
                val done = progress.getLong("done", 0)
                Text(progress.getString("name") ?: "Spotify transfer")
                Text(progress.getString("stage") ?: "Waiting to start")
                if (total > 0) LinearProgressIndicator(progress = { (done.toFloat() / total).coerceIn(0f, 1f) })
                else LinearProgressIndicator()
                TextButton({ transfers.cancel(job.id) }) { Text("Cancel transfer") }
            }
        } else {
            if (job != null) item {
                when (job.state) {
                    WorkInfo.State.SUCCEEDED -> Text("Transfer complete")
                    WorkInfo.State.CANCELLED -> Text("Transfer cancelled. Songs already imported remain in Library.")
                    WorkInfo.State.FAILED -> Text(job.outputData.getString("error")
                        ?: if (reports.none { it.error != null }) "Transfer failed." else "Transfer stopped.")
                    else -> Unit
                }
            }
            for (report in reports) {
                item {
                    Text(report.name, style = MaterialTheme.typography.titleMedium)
                    Text("${report.added} added · ${report.missing.size} without a confident match")
                    if (report.skipped > 0) Text("${report.skipped} unavailable items or episodes skipped")
                    report.error?.let { Text(it) }
                }
                items(report.missing) { Text(it) }
            }
            item {
                if (signedOut) Button({ refresh(signIn = true) }, enabled = !busy) { Text("Sign in to Spotify") }
                else if (playlists == null && !busy) TextButton({ refresh() }) { Text("Retry") }
                if (playlists != null) {
                    TextButton({
                        busy = true
                        scope.launch {
                            try {
                                music.client().signOut(SignInSite.SPOTIFY)
                                playlists = null
                                selected = arrayListOf()
                                signedOut = true
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { message = e.readableMessage() }
                            finally { busy = false }
                        }
                    }, enabled = !busy) { Text("Sign out of Spotify") }
                    Button({
                        try {
                            requestNotifications()
                            transfers.start(playlists.orEmpty().filter { it.id in selected })
                            selected = arrayListOf()
                        } catch (_: Exception) { message = "Could not queue the transfer." }
                    }, enabled = selected.isNotEmpty() && !busy) { Text("Start transfer") }
                }
            }
            items(playlists.orEmpty(), key = { it.id }) { playlist ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(playlist.id in selected, { checked ->
                        selected = ArrayList(selected.filterNot { it == playlist.id })
                        if (checked) selected = ArrayList(selected + playlist.id)
                    })
                    Text(playlist.name + (playlist.count?.let { " · $it" } ?: ""))
                }
            }
        }
    }
}
