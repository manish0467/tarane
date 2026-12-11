package org.ytm.app

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MusicRepository

/** Settings › Sync: the play log in the user's own Google Drive (DriveSync). Nothing in a build without a Google client. */
@Composable
internal fun DriveSyncSettings(music: MusicRepository) {
    val drive = music.drive
    val state by drive.state.collectAsStateWithLifecycle()
    if (!state.available) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val glass = LocalGlass.current
    var leaving by remember { mutableStateOf(false) }
    SettingsGroup("Sync") {
        val account = state.account
        if (account == null) {
            SettingAction("Sync with Google Drive",
                "Keep your play history and Jams in your own Google Drive, and have them on every phone you connect. " +
                    "Tarane sees only its own folder there.") { drive.connect(context) }
        } else {
            // "Synced 5 minutes ago" keeps up while Settings is open.
            val now by produceState(System.currentTimeMillis()) { while (true) { delay(30_000); value = System.currentTimeMillis() } }
            val last = state.lastSync?.let { DateUtils.getRelativeTimeSpanString(it, now, DateUtils.MINUTE_IN_MILLIS) }
            SettingAction("Google Drive · $account", when {
                state.syncing -> "Syncing…"
                last != null -> "Synced $last. Syncs when Tarane opens and twice a day."
                else -> "Not synced yet"
            }) {}
            SettingAction("Sync now", "Send this phone's plays and fetch the other phones'") {
                if (!state.syncing) scope.launch { drive.sync() }
            }
            SettingAction("Disconnect", "Stop syncing this phone") { leaving = true }
        }
        state.error?.let {
            Text(it, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text("Disconnect Google Drive?") },
        text = {
            Column {
                Text("This phone stops syncing and keeps its history. What's in your Drive stays for your other phones, " +
                    "unless you delete it.", color = glass.inkDim)
            }
        },
        confirmButton = {
            TextButton({ leaving = false; scope.launch { drive.disconnect(deleteFromDrive = false) } }) { Text("Disconnect") }
        },
        dismissButton = {
            Column {
                TextButton({ leaving = false; scope.launch { drive.disconnect(deleteFromDrive = true) } }) { Text("Disconnect and delete from Drive") }
                TextButton({ leaving = false }) { Text("Cancel") }
            }
        },
    )
}
