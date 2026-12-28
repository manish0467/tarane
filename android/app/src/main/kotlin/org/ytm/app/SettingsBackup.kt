package org.ytm.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LoadState
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.TaraneBackup
import org.ytm.app.core.load
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun backupDateStamp(): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

@Composable
internal fun SettingsBackup(music: MusicRepository) {
    val context = LocalContext.current
    val glass = LocalGlass.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    val exportZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val result = load {
                val (bytes, summary) = TaraneBackup.exportZip(music)
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                }
                summary.describe("Backed up")
            }
            busy = false
            message = when (result) {
                is LoadState.Ready -> result.value
                is LoadState.Failed -> result.message
                LoadState.Loading -> null
            }
        }
    }

    val exportJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val result = load {
                val (json, summary) = TaraneBackup.exportJson(music)
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(json) }
                }
                summary.describe("Exported JSON with")
            }
            busy = false
            message = when (result) {
                is LoadState.Ready -> result.value
                is LoadState.Failed -> result.message
                LoadState.Loading -> null
            }
        }
    }

    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val result = load {
                val raw = withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                        val out = ByteArrayOutputStream()
                        val chunk = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val read = input.read(chunk)
                            if (read <= 0) break
                            total += read
                            require(total <= TaraneBackup.MAX_UNCOMPRESSED_BYTES) { "This backup file is too large." }
                            out.write(chunk, 0, read)
                        }
                        out.toByteArray()
                    }
                }
                val summary = TaraneBackup.restore(music, raw)
                summary.describe("Restored")
            }
            busy = false
            message = when (result) {
                is LoadState.Ready -> result.value
                is LoadState.Failed -> result.message
                LoadState.Loading -> null
            }
        }
    }

    SettingsGroup("Backup & restore") {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "Saves play history, Smart Playlists stats, A–B bookmarks, custom playlist covers, lyrics timing nudges, saved sessions, and all EQ/DSP presets. Account logins and API keys are never exported.",
                style = MaterialTheme.typography.bodySmall,
                color = glass.inkDim,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlowButton(
                    text = if (busy) "Working…" else "Backup (.zip)",
                    icon = Icons.Filled.SaveAlt,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    exportZip.launch("tarane-backup-${backupDateStamp()}.zip")
                }
                GlassButton(
                    text = "Restore",
                    icon = Icons.Filled.Restore,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    restore.launch(arrayOf("application/zip", "application/json", "text/plain", "application/octet-stream"))
                }
            }
        }
        SettingAction(
            "Export as plain JSON",
            "Human-readable backup file compatible with Tarane restore",
        ) {
            if (!busy) exportJson.launch("tarane-backup-${backupDateStamp()}.json")
        }
        message?.let { org.ytm.app.core.MessageRow(it) }
    }
}
