package org.ytm.app

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.launch
import org.ytm.app.core.LiveLyricsMode
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.PillSegmentedControl

/**
 * Where live lyrics show while you're in other apps: in the phone's island and media
 * controls (the notification and lock screen too), or in a floating pill for phones
 * without an island, which needs "Display over other apps".
 */
@Composable
internal fun LiveLyricsSetting(music: MusicRepository, mode: LiveLyricsMode) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var overlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    // Back from the system's permission screen.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { overlay = Settings.canDrawOverlays(context) }
    fun openOverlaySettings() {
        context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
    }
    // Auto, from before, is the island.
    val shown = if (mode == LiveLyricsMode.AUTO) LiveLyricsMode.ISLAND else mode
    val glass = LocalGlass.current
    Text(
        when (shown) {
            LiveLyricsMode.FLOATING -> "A pill at the top of the screen shows the line being sung. Tap it for controls."
            LiveLyricsMode.ISLAND -> "The line being sung replaces the title in your phone's island, notification and lock screen while you're in other apps."
            else -> "Show the line being sung while you're in other apps."
        },
        Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
        style = MaterialTheme.typography.bodySmall, color = glass.inkDim,
    )
    val modes = listOf(LiveLyricsMode.OFF to "Off", LiveLyricsMode.ISLAND to "Island", LiveLyricsMode.FLOATING to "Floating")
    PillSegmentedControl(modes.map { it.second }, modes.indexOfFirst { it.first == shown }.coerceAtLeast(0),
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) { index ->
        val picked = modes[index].first
        scope.launch { music.settings.liveLyrics(picked) }
        if (picked == LiveLyricsMode.FLOATING && !Settings.canDrawOverlays(context)) openOverlaySettings()
    }
    if (shown == LiveLyricsMode.FLOATING && !overlay) {
        SettingAction("Allow display over other apps", "The floating pill needs this to show over other apps") { openOverlaySettings() }
    }
}
