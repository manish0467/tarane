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
import org.ytm.app.account.AccountSection
import org.ytm.app.core.Dimens
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.SwitchDefaults
import androidx.compose.ui.graphics.Color
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.PillSegmentedControl
import org.ytm.app.core.Shapes
import org.ytm.app.core.glassFill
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

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        GlassIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", Modifier.padding(start = Dimens.gap, top = 4.dp), onClick = close)
        ScreenHeading("Settings")
        AccountSection(music)
        val settings = values
        if (settings == null) {
            LoadingRow()
        } else {
            SettingsGroup("Appearance") {
                Text("Theme", Modifier.padding(start = 16.dp, top = 14.dp, bottom = 10.dp),
                    style = MaterialTheme.typography.titleSmall, color = LocalGlass.current.ink)
                val modes = listOf(ThemeMode.SYSTEM to "System", ThemeMode.DARK to "Dark", ThemeMode.LIGHT to "Light")
                PillSegmentedControl(modes.map { it.second }, modes.indexOfFirst { it.first == settings.theme }.coerceAtLeast(0),
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp)) { change { music.settings.theme(modes[it].first) } }
                SettingSwitch("Reduce motion", settings.reduceMotion, subtitle = "Keep the player backdrop and placeholders still") {
                    change { music.settings.reduceMotion(it) }
                }
            }
            SettingsGroup("Playback") {
                SettingSwitch("High stream quality", settings.quality == StreamQuality.HIGH) { change { music.settings.quality(it) } }
                SettingSwitch("Volume normalization", settings.normalize) { change { music.settings.normalize(it) } }
                SettingSwitch("Skip SponsorBlock segments", settings.sponsorBlock) { change { music.settings.sponsorBlock(it) } }
            }
            SettingsGroup("Browsing") {
                SettingSwitch("Hide explicit songs", settings.hideExplicit) { change { music.settings.explicit(it) } }
                SettingSwitch("Show podcasts", settings.podcasts) { change { music.settings.podcasts(it) } }
            }
            SettingsGroup("Downloads") {
                SettingSwitch("Wi-Fi only downloads", settings.wifiDownloads) { change { music.settings.wifiDownloads(it) } }
                SettingSwitch("Save downloads to shared music", settings.sharedDownloads, subtitle = "Visible to other music apps") { enabled ->
                    val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
                    if (enabled && Build.VERSION.SDK_INT < 29 &&
                        ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED) {
                        sharedAccess.launch(permission)
                    } else change { music.settings.sharedDownloads(enabled) }
                }
            }
            SettingsGroup("Scrobbling") { ScrobbleSettings(music, settings) }
        }
        message?.let { Text(it, Modifier.padding(horizontal = 20.dp)) }
    }
}

/** A titled glass card holding related settings. */
@Composable
internal fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title.uppercase(), Modifier.padding(start = Dimens.gutter + 4.dp, top = 22.dp, bottom = 8.dp),
        style = MaterialTheme.typography.labelMedium, color = LocalGlass.current.inkFaint)
    Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter).glassFill(Shapes.card).padding(vertical = 4.dp), content = content)
}

@Composable
internal fun SettingSwitch(title: String, checked: Boolean, enabled: Boolean = true, subtitle: String? = null, change: (Boolean) -> Unit) {
    val glass = LocalGlass.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = glass.ink)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = glass.inkDim) }
        }
        Switch(checked, change, enabled = enabled, modifier = Modifier.semantics { contentDescription = title },
            colors = SwitchDefaults.colors(
                checkedTrackColor = glass.glow, checkedThumbColor = Color.White, checkedBorderColor = Color.Transparent,
                uncheckedTrackColor = glass.fillStrong, uncheckedThumbColor = glass.inkDim, uncheckedBorderColor = glass.hairlineStrong,
            ))
    }
}
