package org.ytm.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.Dimens
import org.ytm.app.core.ThemeMode
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import org.ytm.app.core.load
import uniffi.ytm_ffi.StreamQuality

@Composable
internal fun SettingsScreen(music: MusicRepository, close: () -> Unit) {
    val values by music.settings.values.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var signingOut by remember { mutableStateOf(false) }

    fun change(action: suspend () -> Unit) {
        scope.launch {
            message = (load(action) as? LoadState.Failed)?.message
        }
    }

    val context = LocalContext.current
    val sharedAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) change { music.settings.sharedDownloads(true) }
        else message = "Storage access is required to share downloads on this Android version."
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        IconButton(onClick = close) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back") }
        ScreenHeading("Settings")
        val settings = values
        if (settings == null) {
            LoadingRow()
        } else {
            Text("Theme", Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp), style = MaterialTheme.typography.titleSmall)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter)) {
                val modes = listOf(ThemeMode.SYSTEM to "System", ThemeMode.DARK to "Dark", ThemeMode.LIGHT to "Light")
                modes.forEachIndexed { index, (mode, label) ->
                    SegmentedButton(
                        selected = settings.theme == mode,
                        onClick = { change { music.settings.theme(mode) } },
                        shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                    ) { Text(label) }
                }
            }
            SettingSwitch("Wi-Fi only downloads", settings.wifiDownloads) { change { music.settings.wifiDownloads(it) } }
            SettingSwitch("Save downloads to shared music", settings.sharedDownloads) { enabled ->
                val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
                if (enabled && Build.VERSION.SDK_INT < 29 &&
                    ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED) {
                    sharedAccess.launch(permission)
                } else change { music.settings.sharedDownloads(enabled) }
            }
            SettingSwitch("High stream quality", settings.quality == StreamQuality.HIGH) { change { music.settings.quality(it) } }
            SettingSwitch("Hide explicit songs", settings.hideExplicit) { change { music.settings.explicit(it) } }
            SettingSwitch("Show podcasts", settings.podcasts) { change { music.settings.podcasts(it) } }
            SettingSwitch("Volume normalization", settings.normalize) { change { music.settings.normalize(it) } }
            SettingSwitch("Skip SponsorBlock segments", settings.sponsorBlock) { change { music.settings.sponsorBlock(it) } }
            ScrobbleSettings(music, settings)
        }
        TextButton(enabled = !signingOut, onClick = {
            signingOut = true
            scope.launch {
                try {
                    message = when (val result = load { music.signOut() }) {
                        is LoadState.Ready -> "Signed out."
                        is LoadState.Failed -> result.message
                        LoadState.Loading -> null
                    }
                } finally { signingOut = false }
            }
        }, modifier = Modifier.padding(horizontal = 20.dp)) { Text("Sign out") }
        message?.let { Text(it, Modifier.padding(horizontal = 20.dp)) }
    }
}

@Composable
internal fun SettingSwitch(title: String, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Switch(checked, change, enabled = enabled, modifier = Modifier.semantics { contentDescription = title })
    }
}
