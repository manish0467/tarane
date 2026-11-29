package org.ytm.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.ytm.app.core.LoadState
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.PlaybackPreferences
import org.ytm.app.core.SectionTitle
import org.ytm.app.core.load
import uniffi.ytm_ffi.BrowserLauncher
import uniffi.ytm_ffi.ScrobbleService
import uniffi.ytm_ffi.YtmException

private class OpenBrowser(private val context: Context) : BrowserLauncher {
    override fun open(url: String) {
        val uri = Uri.parse(url)
        if (uri.scheme != "https" || uri.host != "www.last.fm") throw YtmException.ChallengeFailed()
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: android.content.ActivityNotFoundException) {
            throw YtmException.ChallengeFailed()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScrobbleSettings(music: MusicRepository, preferences: PlaybackPreferences) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext
    val accounts by music.scrobbleAccounts.collectAsStateWithLifecycle()
    var tokenDialog by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<ScrobbleService?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var auth by remember { mutableStateOf<Job?>(null) }

    var openingBrowser by remember { mutableStateOf(false) }

    LaunchedEffect(music) {
        val result = load { music.refreshScrobbleAccounts() }
        if (result is LoadState.Failed) message = result.message
    }

    fun update(service: ScrobbleService, browser: Boolean = false, action: suspend () -> Unit) {
        if (busy != null) return
        busy = service
        openingBrowser = browser
        message = null
        auth = scope.launch {
            try {
                val result = load {
                    action()
                    music.refreshScrobbleAccounts()
                }
                if (result is LoadState.Failed) message = result.message
            } finally {
                openingBrowser = false
                busy = null
            }
        }
    }

    for (service in ScrobbleService.entries) {
        val lastFm = service == ScrobbleService.LAST_FM
        val name = if (lastFm) "Last.fm" else "ListenBrainz"
        val username = if (lastFm) accounts?.lastFm else accounts?.listenBrainz
        SectionTitle(name)
        SettingSwitch("Enable $name scrobbling", preferences.scrobbles(service), enabled = busy == null) {
            update(service) { music.settings.scrobbles(service, it) }
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            if (username != null) Text("Connected as $username")
            if (openingBrowser && busy == service) {
                Text("Approve access in your browser, then return here.")
                TextButton(onClick = { auth?.cancel() }) { Text("Cancel sign-in") }
            } else {
                TextButton(enabled = busy == null, onClick = {
                    if (username != null) update(service) { music.client().scrobbleSignOut(service) }
                    else if (lastFm) update(service, browser = true) { music.client().lastFmSignIn(OpenBrowser(context)) }
                    else tokenDialog = true
                }) { Text(if (username != null) "Disconnect" else if (lastFm) "Sign in" else "Enter token") }
            }
        }
    }
    message?.let { Text(it, Modifier.padding(horizontal = 20.dp)) }

    if (tokenDialog) {
        val token = remember { TextFieldState() }
        AlertDialog(
            onDismissRequest = { tokenDialog = false },
            title = { Text("ListenBrainz token") },
            text = { OutlinedSecureTextField(state = token, label = { Text("User token") }) },
            confirmButton = {
                TextButton(enabled = token.text.isNotBlank() && busy == null, onClick = {
                    val submitted = token.text.toString()
                    tokenDialog = false
                    update(ScrobbleService.LISTEN_BRAINZ) { music.client().listenBrainzConnect(submitted) }
                }) { Text("Connect") }
            },
            dismissButton = { TextButton(onClick = { tokenDialog = false }) { Text("Cancel") } },
        )
    }
}
