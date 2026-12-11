package org.ytm.app.core

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

fun <T> Set<T>.toggleSelection(item: T): Set<T> = if (item in this) this - item else this + item

@Composable
fun TrackSelectionBar(
    count: Int,
    downloads: Set<String>,
    music: MusicRepository,
    clear: () -> Unit,
    modifier: Modifier = Modifier,
    remove: (suspend () -> Unit)? = null,
) {
    if (count == 0) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmedAction by remember { mutableStateOf<BulkTrackAction?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun submit(action: suspend () -> String?) {
        busy = true
        scope.launch {
            try {
                when (val result = load { action() }) {
                    is LoadState.Ready -> {
                        val message = result.value
                        if (message == null) clear()
                        else Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }
                    is LoadState.Failed -> Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                    LoadState.Loading -> Unit
                }
            } finally {
                busy = false
            }
        }
    }

    Surface(modifier.fillMaxWidth(), tonalElevation = 6.dp) {
        Column(Modifier.padding(horizontal = Dimens.gutter)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$count selected", Modifier.weight(1f))
                TextButton(onClick = clear, enabled = !busy) { Text("Clear") }
            }
            if (remove != null || downloads.isNotEmpty()) Row {
                if (remove != null) TextButton(onClick = {
                    confirmedAction = BulkTrackAction("Remove $count selected songs?", "The selected entries will be removed from this playlist.", "Remove") {
                        remove()
                        null
                    }
                }, enabled = !busy,
                    modifier = Modifier.weight(1f)) { Text("Remove from playlist") }
                if (downloads.isNotEmpty()) TextButton(onClick = {
                    confirmedAction = BulkTrackAction(
                        "Delete downloaded copies?",
                        "${downloads.size} downloaded copies will be deleted from this phone. Playlist entries will be kept.",
                        "Delete",
                    ) {
                        val failures = downloads.count { id -> load { music.downloads.remove(id) } is LoadState.Failed }
                        if (failures == 0) null else "Couldn't delete $failures of ${downloads.size} downloads."
                    }
                }, enabled = !busy,
                    modifier = Modifier.weight(1f)) { Text("Delete downloads") }
            }
        }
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

private data class BulkTrackAction(
    val title: String,
    val message: String,
    val button: String,
    val run: suspend () -> String?,
)
