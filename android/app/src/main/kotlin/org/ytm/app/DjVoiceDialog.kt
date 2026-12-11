package org.ytm.app

import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import org.ytm.app.playback.availableForDj
import java.util.Locale

@Composable
internal fun DjVoiceDialog(selected: String, close: () -> Unit, choose: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    var voices by remember { mutableStateOf<List<Voice>?>(null) }
    DisposableEffect(context) {
        val main = Handler(Looper.getMainLooper())
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context) { status ->
            main.post {
                voices = if (status == TextToSpeech.SUCCESS) {
                    engine?.voices.orEmpty().filter { it.availableForDj() }.sortedWith(
                        compareBy<Voice> { it.locale.language != Locale.getDefault().language }
                            .thenBy { it.locale.displayName }.thenBy { it.name }
                    )
                } else emptyList()
            }
        }
        onDispose {
            engine?.shutdown()
            engine = null
            main.removeCallbacksAndMessages(null)
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text("DJ voice") }, text = {
        LazyColumn {
            item {
                TextButton(onClick = { choose("") }) {
                    Text(if (selected.isEmpty()) "✓ System default" else "System default")
                }
            }
            val available = voices
            when {
                available == null -> item { Text("Loading voices…") }
                available.isEmpty() -> item { Text("No installed offline voices found.") }
                else -> items(available, key = { it.name }) { voice ->
                    TextButton(onClick = { choose(voice.name) }) {
                        val mark = if (voice.name == selected) "✓ " else ""
                        Text("$mark${voice.locale.displayName} · ${voice.name}")
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("Close") } })
}
