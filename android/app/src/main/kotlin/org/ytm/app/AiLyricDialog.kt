package org.ytm.app

import org.ytm.app.core.aiMessage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.ytm.app.core.LoadState
import org.ytm.app.core.load
import uniffi.ytm_ffi.AiExplanation
import uniffi.ytm_ffi.aiLyricsText

internal data class LyricQuestion(val line: Int?)

@Composable
internal fun AiLyricDialog(question: LyricQuestion, request: suspend () -> AiExplanation, close: () -> Unit) {
    var result by remember { mutableStateOf<LoadState<AiExplanation>>(LoadState.Loading) }
    LaunchedEffect(question) { result = load { request() } }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(aiLyricsText(if (question.line == null) "song" else "line")) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (val response = result) {
                    LoadState.Loading -> Text(aiLyricsText("loading"))
                    is LoadState.Failed -> Text(response.message)
                    is LoadState.Ready -> when (val explanation = response.value) {
                        is AiExplanation.Failed -> Text(explanation.status.aiMessage())
                        is AiExplanation.Text -> {
                            Text(explanation.text)
                            Text(aiLyricsText("label"), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(aiLyricsText("close")) } },
    )
}
