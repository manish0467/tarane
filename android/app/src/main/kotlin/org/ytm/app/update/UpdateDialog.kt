package org.ytm.app.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** The update offer, and its download and install, over whatever screen is open. */
@Composable
internal fun UpdateDialog() {
    val context = LocalContext.current
    val state by Updater.state.collectAsStateWithLifecycle()
    val shown by Updater.dialog.collectAsStateWithLifecycle()
    val update = state.update
    if (!shown || update == null) return
    val busy = state is UpdateState.Downloading || state is UpdateState.Installing
    AlertDialog(
        // Tapping outside only closes it: the next check offers it again. "Later" puts it off for a day.
        onDismissRequest = { if (!busy) Updater.hide() },
        title = { Text("Tarane ${update.version} is out") },
        text = {
            Column {
                when (val now = state) {
                    is UpdateState.Downloading -> {
                        val fraction = if (now.total > 0) (now.done.toFloat() / now.total).coerceIn(0f, 1f) else null
                        if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                        Spacer(Modifier.height(10.dp))
                        Text("Downloading: %.1f of %.1f MB".format(now.done / 1048576.0, now.total / 1048576.0))
                    }
                    is UpdateState.Installing -> Text("Confirm the update in the window Android shows. Tarane restarts when it's done.")
                    is UpdateState.NeedsPermission -> Text("Android needs your permission first: turn on \"Allow from this source\" " +
                        "for Tarane on the page that opened, come back, and tap Update again.")
                    is UpdateState.Failed -> Text(now.message)
                    else -> {
                        if (update.apk.size > 0) {
                            Text(
                                "%.1f MB download".format(update.apk.size / 1048576.0),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                        ReleaseNotes(update.notes)
                    }
                }
            }
        },
        confirmButton = {
            if (!busy) TextButton(onClick = { Updater.install(context, update) }) {
                Text(if (state is UpdateState.Failed) "Try again" else "Update")
            }
        },
        dismissButton = {
            if (!busy) Row {
                if (state !is UpdateState.Failed) TextButton(onClick = { Updater.skip(context) }) { Text("Skip this version") }
                TextButton(onClick = { Updater.later(context) }) { Text("Later") }
            }
        },
    )
}

/** What's new in the update, from its release on GitHub, or a plain line when it says nothing. */
@Composable
private fun ReleaseNotes(notes: String) {
    val blocks = parseNotes(notes)
    Column(
        Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (blocks.isEmpty()) {
            Text(
                "A newer version of Tarane is ready to install. Your library and downloads stay as they are.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        blocks.forEachIndexed { i, block ->
            when (block) {
                is NoteBlock.Heading -> Text(
                    block.text,
                    Modifier.padding(top = if (i == 0) 0.dp else 6.dp),
                    style = MaterialTheme.typography.titleSmall,
                )
                is NoteBlock.Bullet -> Row {
                    Text("•  ", style = MaterialTheme.typography.bodyMedium)
                    Text(block.runs.annotated(), style = MaterialTheme.typography.bodyMedium)
                }
                is NoteBlock.Paragraph -> Text(block.runs.annotated(), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private fun List<NoteRun>.annotated(): AnnotatedString = buildAnnotatedString {
    for (run in this@annotated) {
        if (run.bold) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(run.text) } else append(run.text)
    }
}

/** What the Settings row says about updates. */
internal fun UpdateState.summary(): String = when (this) {
    UpdateState.Idle -> "Looks for a newer release of Tarane on GitHub"
    UpdateState.Checking -> "Checking…"
    UpdateState.UpToDate -> "Tarane is up to date"
    is UpdateState.Available -> "Tarane ${update.version} is out. Tap to update"
    is UpdateState.NeedsPermission -> "Allow Tarane to install apps, then tap to update"
    is UpdateState.Downloading -> "Downloading Tarane ${update.version}…"
    is UpdateState.Installing -> "Installing Tarane ${update.version}…"
    is UpdateState.Failed -> message
}
