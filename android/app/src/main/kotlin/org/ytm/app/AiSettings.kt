package org.ytm.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.ytm.app.core.LoadState
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.load
import uniffi.ytm_ffi.AiProvider
import uniffi.ytm_ffi.AiStatus
import uniffi.ytm_ffi.aiLyricsText
import uniffi.ytm_ffi.aiSearchText
import uniffi.ytm_ffi.aiSingText

internal val AiProvider.label: String
    get() = when (this) {
        AiProvider.GEMINI -> "Gemini"
        AiProvider.GROQ -> "Groq"
        AiProvider.OPEN_ROUTER -> "OpenRouter"
    }

internal fun AiStatus.message(): String = when (this) {
    AiStatus.Ready -> "Ready"
    AiStatus.NoKey -> "Add an API key in AI settings."
    AiStatus.InvalidKey -> "Check the API key and its permissions."
    AiStatus.Storage -> "Couldn't save the API key."
    AiStatus.Offline -> "Couldn't reach the AI provider."
    AiStatus.Busy -> "The AI provider is busy. Try again shortly."
    is AiStatus.Limited -> retryAfterSeconds?.let { "Rate limit reached. Try again in $it seconds." }
        ?: "Rate limit reached. Try again later."
    AiStatus.Refused -> "The AI provider declined this request."
    AiStatus.NoModel -> "No supported model was found in this provider’s catalog."
    is AiStatus.Http -> "The AI provider returned HTTP $status."
    AiStatus.InvalidResponse -> "The AI provider couldn't return a usable answer."
}

internal suspend fun MusicRepository.aiProviders(): Set<AiProvider> {
    val client = client()
    return AiProvider.entries.filter { client.aiConfigured(it) }.toSet()
}

@Composable
internal fun AiSettings(music: MusicRepository, mix: Boolean, steer: Boolean, lyrics: Boolean, search: Boolean, sing: Boolean) {
    val scope = rememberCoroutineScope()
    var configured by remember { mutableStateOf(emptySet<AiProvider>()) }
    var editing by remember { mutableStateOf<AiProvider?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(music) {
        (load { music.aiProviders() } as? LoadState.Ready)?.let { configured = it.value }
    }

    fun submit(provider: AiProvider, action: suspend () -> AiStatus) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                when (val result = load { action() to music.aiProviders() }) {
                    is LoadState.Ready -> {
                        configured = result.value.second
                        message = "${provider.label} · ${result.value.first.message()}"
                        if (configured.isEmpty()) {
                            music.settings.aiMix(false)
                            music.settings.aiSteer(false)
                            music.settings.aiLyrics(false)
                            music.settings.aiSearch(false)
                            music.settings.aiSing(false)
                        }
                    }
                    is LoadState.Failed -> message = result.message
                    LoadState.Loading -> Unit
                }
            } finally {
                busy = false
            }
        }
    }

    SettingsGroup("AI") {
        AiProvider.entries.forEach { provider ->
            SettingAction(provider.label, if (provider in configured) "Key saved" else "Add your own API key") {
                if (!busy) editing = provider
            }
        }
        SettingSwitch("Make a mix", mix && configured.isNotEmpty(), configured.isNotEmpty() && !busy) {
            scope.launch { music.settings.aiMix(it) }
        }
        SettingSwitch("Steer the radio", steer && configured.isNotEmpty(), configured.isNotEmpty() && !busy,
            subtitle = "Ranks YouTube Music radio candidates for the queue and editable playlists") {
            scope.launch { music.settings.aiSteer(it) }
        }
        SettingSwitch(aiLyricsText("setting"), lyrics && configured.isNotEmpty(), configured.isNotEmpty() && !busy,
            subtitle = aiLyricsText("disclosure")) {
            scope.launch { music.settings.aiLyrics(it) }
        }
        SettingSwitch(aiSearchText("setting"), search && configured.isNotEmpty(), configured.isNotEmpty() && !busy,
            subtitle = aiSearchText("disclosure")) {
            scope.launch { music.settings.aiSearch(it) }
        }
        SettingSwitch(aiSingText("setting"), sing && configured.isNotEmpty(), configured.isNotEmpty() && !busy,
            subtitle = aiSingText("disclosure")) {
            scope.launch { music.settings.aiSing(it) }
        }
        message?.let { Text(it) }
    }

    editing?.let { provider ->
        var key by remember(provider) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(provider.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(key, { key = it }, label = { Text("API key") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation())
                    Text("Testing sends a short request to ${provider.label} and may use quota.")
                    if (provider in configured) Row {
                        TextButton(onClick = {
                            editing = null
                            submit(provider) { music.client().aiTest(provider) }
                        }) { Text("Test") }
                        TextButton(onClick = {
                            editing = null
                            submit(provider) { music.client().aiRemoveKey(provider); AiStatus.Ready }
                        }) { Text("Remove key") }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = key.isNotBlank(), onClick = {
                    val entered = key
                    editing = null
                    submit(provider) { music.client().aiSaveKey(provider, entered) }
                }) { Text("Save key") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
}
