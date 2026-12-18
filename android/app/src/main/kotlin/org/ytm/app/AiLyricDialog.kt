package org.ytm.app

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.ytm.app.core.Motion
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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.style.TextOverflow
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
internal fun SongMeaningPanel(song: String, request: suspend () -> AiExplanation, close: () -> Unit) {
    val glass = LocalGlass.current
    var attempt by remember { mutableStateOf(0) }
    val result = rememberExplanation(attempt, request)
    val backProgress = remember { Animatable(0f) }
    PredictiveBackHandler { backEvents ->
        try {
            backEvents.collect { event -> backProgress.snapTo(event.progress.coerceIn(0f, 1f)) }
            close()
        } catch (_: CancellationException) {
            withContext(NonCancellable) { backProgress.animateTo(0f, Motion.defaultSpatial(glass.motion)) }
        }
    }
    Column(
        Modifier.fillMaxSize().padding(vertical = 8.dp).graphicsLayer {
            val p = backProgress.value
            val s = 1f - p * 0.05f
            scaleX = s
            scaleY = s
            alpha = 1f - p * 0.35f
        },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(aiLyricsText("song"), style = MaterialTheme.typography.titleLarge, color = glass.ink)
                if (song.isNotBlank()) Text(song, style = MaterialTheme.typography.bodyMedium,
                    color = glass.inkDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            GlassIconButton(Icons.Filled.Close, "Close song meaning", size = 48.dp, onClick = close)
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Column(Modifier.fillMaxWidth().glassFill(Shapes.card).padding(Dimens.gutter),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (result == LoadState.Loading) {
                    Text(aiLyricsText("loading"), style = MaterialTheme.typography.bodyMedium, color = glass.ink)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    ExplanationBody(result)
                    if (result is LoadState.Failed || (result as? LoadState.Ready)?.value is AiExplanation.Failed) {
                        TextButton(onClick = { attempt++ }) { Text("Try again") }
                    }
                }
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
