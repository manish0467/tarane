package org.ytm.app

import org.ytm.app.core.aiMessage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.ytm.app.core.Dimens
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.Shapes
import org.ytm.app.core.glassFill
import org.ytm.app.core.load
import uniffi.ytm_ffi.AiExplanation
import uniffi.ytm_ffi.aiLyricsText

internal data class LyricQuestion(val line: Int?)

@Composable
internal fun AiLyricDialog(question: LyricQuestion, request: suspend () -> AiExplanation, close: () -> Unit) {
    val result = rememberExplanation(question, request)
    AlertDialog(
        onDismissRequest = close,
        title = { Text(aiLyricsText(if (question.line == null) "song" else "line")) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ExplanationBody(result)
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(aiLyricsText("close")) } },
    )
}

@Composable
internal fun SongMeaningPanel(request: suspend () -> AiExplanation, close: () -> Unit) {
    val glass = LocalGlass.current
    val result = rememberExplanation(Unit, request)
    Column(Modifier.fillMaxSize().padding(vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Song meaning", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = glass.ink)
            GlassIconButton(Icons.Filled.Close, "Close song meaning", size = 40.dp, onClick = close)
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Column(Modifier.fillMaxWidth().glassFill(Shapes.card).padding(Dimens.gutter),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ExplanationBody(result)
            }
        }
    }
}

@Composable
private fun rememberExplanation(key: Any, request: suspend () -> AiExplanation): LoadState<AiExplanation> {
    var result by remember(key) { mutableStateOf<LoadState<AiExplanation>>(LoadState.Loading) }
    LaunchedEffect(key) { result = load { request() } }
    return result
}

@Composable
private fun ExplanationBody(result: LoadState<AiExplanation>) {
    when (result) {
        LoadState.Loading -> LoadingRow()
        is LoadState.Failed -> Text(result.message)
        is LoadState.Ready -> when (val explanation = result.value) {
            is AiExplanation.Failed -> Text(explanation.status.aiMessage())
            is AiExplanation.Text -> {
                Text(explanation.text, style = MaterialTheme.typography.bodyLarge)
                Text(aiLyricsText("label"), style = MaterialTheme.typography.labelMedium, color = LocalGlass.current.inkDim)
            }
        }
    }
}
