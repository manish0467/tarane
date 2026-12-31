package org.ytm.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.Shapes
import uniffi.ytm_ffi.aiLyricsText

/** A word held in the lyrics, and the line it's from. */
internal data class HeldWord(val word: LyricWord, val line: String, val index: Int)

/**
 * The small box with a held word's meaning. Tapping outside it (or Back) closes it; the lyrics
 * keep the song paused while it's open and play it again when it closes.
 */
@Composable
internal fun WordMeaningBox(
    held: HeldWord,
    shareLine: () -> Unit,
    explainLine: (() -> Unit)?,
    shareStory: (() -> Unit)? = null,
    close: () -> Unit,
) {
    val glass = LocalGlass.current
    var result by remember(held) { mutableStateOf<WordLookupResult?>(null) }
    LaunchedEffect(held) { result = WordLookup.lookUp(held.word) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(horizontal = 28.dp).widthIn(max = 420.dp).fillMaxWidth().heightIn(max = 460.dp)
                .clip(Shapes.card).background(glass.page).background(glass.fillStrong).border(1.dp, glass.hairline, Shapes.card)
                .verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val entry = (result as? WordLookupResult.Found)?.entry
            Text(entry?.word ?: held.word.text, style = MaterialTheme.typography.headlineSmall, color = glass.ink)
            entry?.phonetic?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = glass.inkDim) }
            when (val r = result) {
                null -> Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = glass.glow)
                    Text("Looking it up…", style = MaterialTheme.typography.bodyMedium, color = glass.inkDim)
                }
                is WordLookupResult.Found -> r.entry.meanings.forEach { meaning ->
                    if (meaning.partOfSpeech.isNotBlank()) Text(meaning.partOfSpeech, style = MaterialTheme.typography.labelLarge,
                        fontStyle = FontStyle.Italic, color = glass.glow, modifier = Modifier.padding(top = 8.dp))
                    meaning.definitions.forEachIndexed { i, definition ->
                        Text("${i + 1}. $definition", style = MaterialTheme.typography.bodyMedium, color = glass.ink)
                    }
                }
                WordLookupResult.NotFound -> Note("No meaning found for “${held.word.text}”.")
                WordLookupResult.Offline -> Note("You're offline. Meanings need a connection.")
                WordLookupResult.Failed -> Note("Couldn't reach the dictionary. Try again in a moment.")
            }
            if (explainLine != null) {
                TextButton(onClick = explainLine) { Text(aiLyricsText("line")) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Wiktionary, via Free Dictionary API", style = MaterialTheme.typography.labelSmall,
                    color = glass.inkFaint, modifier = Modifier.weight(1f))
                if (shareStory != null) TextButton(onClick = { close(); shareStory() }) {
                    Icon(Icons.Filled.AutoAwesome, null, Modifier.size(16.dp))
                    Text("Story", Modifier.padding(start = 4.dp))
                }
                TextButton(onClick = shareLine) {
                    Icon(Icons.Filled.Share, null, Modifier.size(16.dp))
                    Text("Share line", Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = LocalGlass.current.inkDim, modifier = Modifier.padding(vertical = 6.dp))
}
