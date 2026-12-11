package org.ytm.app

import org.ytm.app.core.aiMessage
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.ytm.app.core.LoadState
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.PlaybackPreferences
import org.ytm.app.core.load
import uniffi.ytm_ffi.AiProvider
import uniffi.ytm_ffi.AiStatus
import uniffi.ytm_ffi.aiLyricsText
import uniffi.ytm_ffi.aiSearchText
import uniffi.ytm_ffi.aiSingText
import uniffi.ytm_ffi.aiReplayText
import uniffi.ytm_ffi.aiPlaylistText
import uniffi.ytm_ffi.aiJamText
import uniffi.ytm_ffi.aiAboutText
import uniffi.ytm_ffi.aiHelpText
import uniffi.ytm_ffi.aiDjText

internal val AiProvider.label: String
    get() = when (this) {
        AiProvider.GEMINI -> "Gemini"
        AiProvider.GROQ -> "Groq"
        AiProvider.OPEN_ROUTER -> "OpenRouter"
    }

internal suspend fun MusicRepository.aiProviders(): Set<AiProvider> {
    val client = client()
    return AiProvider.entries.filter { client.aiConfigured(it) }.toSet()
}

@Composable
internal fun AiSettings(music: MusicRepository, settings: PlaybackPreferences) {
    val scope = rememberCoroutineScope()
    SettingsGroup("AI") {
        SettingSwitch("Enable AI", settings.aiEnabled) {
            scope.launch { music.settings.aiEnabled(it) }
        }
        if (settings.aiEnabled) AiOptions(music, settings)
    }
}

@Composable
private fun AiOptions(music: MusicRepository, settings: PlaybackPreferences) {
    val scope = rememberCoroutineScope()
    var configured by remember { mutableStateOf(emptySet<AiProvider>()) }
    var editing by remember { mutableStateOf<AiProvider?>(null) }
    val messages = remember { mutableStateMapOf<AiProvider, String>() }
    var activeProvider by remember { mutableStateOf<AiProvider?>(null) }
    val busy = activeProvider != null

    LaunchedEffect(music) {
        (load { music.aiProviders() } as? LoadState.Ready)?.let { configured = it.value }
    }

    fun submit(provider: AiProvider, success: String? = null, action: suspend () -> AiStatus) {
        if (busy) return
        activeProvider = provider
        messages.remove(provider)
        scope.launch {
            try {
                when (val result = load { action() to music.aiProviders() }) {
                    is LoadState.Ready -> {
                        configured = result.value.second
                        val status = result.value.first
                        messages[provider] = if (status == AiStatus.Ready && success != null) success else status.aiMessage()
                        if (configured.isEmpty()) {
                            music.settings.aiMix(false)
                            music.settings.aiSteer(false)
                            music.settings.aiLyrics(false)
                            music.settings.aiSearch(false)
                            music.settings.aiSing(false)
                            music.settings.aiReplay(false)
                            music.settings.aiPlaylist(false)
                            music.settings.aiJam(false)
                            music.settings.aiAbout(false)
                            music.settings.aiHelp(false)
                            music.settings.aiDj(false)
                        }
                    }
                    is LoadState.Failed -> messages[provider] = result.message
                    LoadState.Loading -> Unit
                }
            } finally {
                activeProvider = null
            }
        }
    }

    var choosingVoice by remember { mutableStateOf(false) }
    AiProvider.entries.forEach { provider ->
        val keyStatus = if (provider in configured) "Key saved" else "Add your own API key"
        val detail = if (activeProvider == provider) "Working…" else messages[provider]
        SettingAction(provider.label, if (detail == null || detail == keyStatus) keyStatus else "$keyStatus · $detail") {
            if (!busy) editing = provider
        }
    }
    SettingSwitch("Make a mix", settings.aiMix && configured.isNotEmpty(), configured.isNotEmpty() && !busy) {
        scope.launch { music.settings.aiMix(it) }
    }
    SettingSwitch("Steer the radio", settings.aiSteer && configured.isNotEmpty(), configured.isNotEmpty() && !busy,
        subtitle = "Ranks YouTube Music radio candidates for the queue and editable playlists") {
        scope.launch { music.settings.aiSteer(it) }
    }
    SettingSwitch(aiLyricsText("setting"), settings.aiLyrics && configured.isNotEmpty(), configured.isNotEmpty() && !busy,
        subtitle = aiLyricsText("disclosure")) {
        scope.launch { music.settings.aiLyrics(it) }
    }
    SettingSwitch(aiSearchText("setting"), settings.aiSearch && configured.isNotEmpty(), configured.isNotEmpty() && !busy,
        subtitle = aiSearchText("disclosure")) {
        scope.launch { music.settings.aiSearch(it) }
    }
    SettingSwitch(aiSingText("setting"), settings.aiSing && configured.isNotEmpty(), configured.isNotEmpty() && !busy,
        subtitle = aiSingText("disclosure")) {
        scope.launch { music.settings.aiSing(it) }
    }
    SettingSwitch(aiReplayText("write"), settings.aiReplay && configured.isNotEmpty(), configured.isNotEmpty() && !busy,
        subtitle = aiReplayText("disclosure")) {
        scope.launch { music.settings.aiReplay(it) }
    }
    SettingSwitch(aiPlaylistText("suggest"), settings.aiPlaylist && configured.isNotEmpty(), configured.isNotEmpty() && !busy,
        subtitle = aiPlaylistText("disclosure")) {
        scope.launch { music.settings.aiPlaylist(it) }
    }
    SettingSwitch(aiJamText("blend"), settings.aiJam && configured.isNotEmpty(), configured.isNotEmpty() && !busy,
        subtitle = aiJamText("disclosure")) {
        scope.launch { music.settings.aiJam(it) }
    }
    SettingSwitch(aiAboutText("menu"), settings.aiAbout && configured.isNotEmpty(), configured.isNotEmpty() && !busy) {
        scope.launch { music.settings.aiAbout(it) }
    }
    SettingSwitch(aiHelpText("title"), settings.aiHelp && configured.isNotEmpty(), configured.isNotEmpty() && !busy,
        subtitle = aiHelpText("disclaimer")) {
        scope.launch { music.settings.aiHelp(it) }
    }
    SettingSwitch(aiDjText("setting"), settings.aiDj && configured.isNotEmpty(), configured.isNotEmpty() && !busy,
        subtitle = aiDjText("disclosure")) {
        scope.launch { music.settings.aiDj(it) }
    }
    if (settings.aiDj) {
        SettingAction("DJ voice", settings.djVoice.ifEmpty { "System default" }) { choosingVoice = true }
    }

    if (choosingVoice) DjVoiceDialog(settings.djVoice, close = { choosingVoice = false }) { name ->
        scope.launch { music.settings.djVoice(name) }
        choosingVoice = false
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
                    Text("Save a new key before testing. Testing sends a short request and may use quota.")
                    if (activeProvider == provider) Text("Testing key…")
                    else messages[provider]?.let { Text(it) }
                    if (provider in configured) Row {
                        TextButton(enabled = !busy && key.isBlank(), onClick = {
                            submit(provider, success = "Test passed") { music.client().aiTest(provider) }
                        }) { Text("Test key") }
                        TextButton(enabled = !busy, onClick = {
                            editing = null
                            submit(provider, success = "Key removed") { music.client().aiRemoveKey(provider); AiStatus.Ready }
                        }) { Text("Remove key") }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && key.isNotBlank(), onClick = {
                    val entered = key
                    editing = null
                    submit(provider, success = "Key saved") { music.client().aiSaveKey(provider, entered) }
                }) { Text("Save key") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
}
