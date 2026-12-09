package org.ytm.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.ytm.app.core.Dimens
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.Shapes
import org.ytm.app.core.aiMessage
import org.ytm.app.core.chromePadding
import org.ytm.app.core.glassFill
import org.ytm.app.core.load
import uniffi.ytm_ffi.AiHelpAnswer
import uniffi.ytm_ffi.AiHelpResult
import uniffi.ytm_ffi.AiStatus
import uniffi.ytm_ffi.aiHelpText

/**
 * The screens an answer may open, by the allowlisted ids the core returns. Anything not in
 * this map is ignored here even if it came back from the model.
 */
internal val helpDestinations: Map<String, String> = mapOf(
    "home" to "Home", "search" to "Search", "library" to "Library", "downloads" to "Downloads",
    "settings" to "Settings", "replay" to "Replay", "history" to "History", "jam" to "Jam",
    "smart-offline" to "Smart Offline", "on-phone" to "On this phone",
    "offline-playlist" to "Offline playlist", "saved-sessions" to "Saved sessions",
    "account" to "Account",
)

@Composable
internal fun AskTaraneScreen(music: MusicRepository, open: (String) -> Unit, close: () -> Unit) {
    val glass = LocalGlass.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    var question by rememberSaveable { mutableStateOf("") }
    var asked by remember { mutableStateOf<String?>(null) }
    var reply by remember { mutableStateOf<AiHelpAnswer?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun ask() {
        val text = question.trim()
        if (text.isEmpty() || busy) return
        keyboard?.hide()
        busy = true
        message = null
        scope.launch {
            try {
                when (val result = load { music.client().aiAsk(text) }) {
                    is LoadState.Ready -> when (val answer = result.value) {
                        is AiHelpResult.Answer -> {
                            asked = text
                            reply = answer.reply
                            question = ""
                        }
                        is AiHelpResult.Failed -> message =
                            if (answer.status == AiStatus.NoKey) aiHelpText("no-key") else answer.status.aiMessage()
                    }
                    is LoadState.Failed -> message = result.message
                    LoadState.Loading -> Unit
                }
            } finally {
                busy = false
            }
        }
    }

    LazyColumn(contentPadding = chromePadding()) {
        item {
            ScreenHeading(aiHelpText("title")) {
                IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            }
            Column(Modifier.padding(horizontal = Dimens.gutter), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(question, { question = it.take(500) }, label = { Text(aiHelpText("placeholder")) },
                    enabled = !busy, modifier = Modifier.fillMaxWidth())
                Button(onClick = ::ask, enabled = !busy && question.isNotBlank()) { Text(aiHelpText("send")) }
                Text(aiHelpText("disclaimer"), style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                if (busy) LoadingRow()
            }
            message?.let { MessageRow(it) }
        }
        reply?.let { answer ->
            item {
                Column(Modifier.padding(Dimens.gutter).fillMaxWidth().glassFill(Shapes.card).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    asked?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = glass.inkDim) }
                    Text(answer.answer, style = MaterialTheme.typography.bodyLarge, color = glass.ink)
                    if (answer.actions.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        answer.actions.forEach { id ->
                            val label = helpDestinations[id] ?: return@forEach
                            TextButton(onClick = { open(id) }) { Text("${aiHelpText("open")} $label") }
                        }
                    }
                }
            }
        }
    }
}
