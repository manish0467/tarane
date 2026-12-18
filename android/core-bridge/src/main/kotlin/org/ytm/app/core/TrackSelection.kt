package org.ytm.app.core

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.draw.shadow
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
    val selectionChrome = LocalSelectionChrome.current
    DisposableEffect(selectionChrome) {
        selectionChrome?.acquire()
        onDispose { selectionChrome?.release() }
    }
    val feedback = LocalFeedback.current
    val glass = LocalGlass.current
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

    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.gutter, vertical = 6.dp)
            .shadow(16.dp, Shapes.card)
            .clip(Shapes.card)
            .background(glass.raised.copy(alpha = 0.96f))
            .border(1.dp, glass.hairlineStrong, Shapes.card)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "$count selected",
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                color = glass.ink,
            )
            TextButton(onClick = clear, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Clear")
            }
        }
        if (remove != null || downloads.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val destructiveColors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
            if (remove != null) TextButton(
                onClick = {
                    confirmedAction = BulkTrackAction("Remove $count selected songs?", "The selected entries will be removed from this playlist.", "Remove") {
                        remove()
                        null
                    }
                },
                enabled = !busy,
                colors = destructiveColors,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Icon(Icons.Filled.RemoveCircleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Remove")
            }
            if (downloads.isNotEmpty()) TextButton(
                onClick = {
                    confirmedAction = BulkTrackAction(
                        "Delete downloaded copies?",
                        "${downloads.size} downloaded copies will be deleted from this phone. Playlist entries will be kept.",
                        "Delete",
                    ) {
                        val failures = downloads.count { id -> load { music.downloads.remove(id) } is LoadState.Failed }
                        if (failures == 0) null else "Couldn't delete $failures of ${downloads.size} downloads."
                    }
                },
                enabled = !busy,
                colors = destructiveColors,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Delete downloads")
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
