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
import kotlinx.coroutines.launch
import org.ytm.app.core.*

@Composable
internal fun DownloadsScreen(music: MusicRepository, rows: List<DownloadRow>, model: PlayerModel, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val requestNotifications = LocalDownloadNotificationPermission.current
    var message by remember { mutableStateOf<String?>(null) }

    fun change(action: suspend () -> Unit) {
        scope.launch {
            message = (load(action) as? LoadState.Failed)?.message
        }
    }

    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            GlassIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", Modifier.padding(start = 12.dp, top = 4.dp), onClick = close)
            ScreenHeading("Downloads")
            message?.let { MessageRow(it) }
            if (rows.isEmpty()) MessageRow("Download songs from their More menu to listen offline.")
        }
        val groups = listOf(
            "In progress" to rows.filter { it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED },
            "Done" to rows.filter { it.status == DownloadStatus.DONE },
            "Failed" to rows.filter { it.status == DownloadStatus.FAILED },
        )
        for ((title, group) in groups) {
            if (group.isEmpty()) continue
            item { SectionTitle(title) }
            items(group, key = { it.videoId }) { row ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
                    Text(row.title)
                    val artist = row.track().artists.joinToString { it.name }
                    if (artist.isNotEmpty()) Text(artist, style = MaterialTheme.typography.bodySmall)
                    if (row.status == DownloadStatus.RUNNING) {
                        val progress = row.total?.takeIf { it > 0 }?.let { (row.completed.toFloat() / it).coerceIn(0f, 1f) }
                        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    }
                    if (row.status == DownloadStatus.QUEUED) Text(row.error ?: "Waiting")
                    if (row.status == DownloadStatus.FAILED) Text(row.error.orEmpty())
                    Row {
                        when (row.status) {
                            DownloadStatus.DONE -> {
                                TextButton(onClick = {
                                    model.play(group.map { it.track() }, group.indexOf(row))
                                }) { Text("Play") }
                                TextButton(onClick = { change { music.downloads.remove(row.videoId) } }) { Text("Delete") }
                            }
                            DownloadStatus.FAILED -> TextButton(onClick = {
                                requestNotifications()
                                change { music.downloads.retry(row.videoId) }
                            }) { Text("Retry") }
                            else -> TextButton(onClick = {
                                change { music.downloads.remove(row.videoId, row.attempt, activeOnly = true) }
                            }) { Text("Cancel") }
                        }
                    }
                }
            }
        }
    }
}
