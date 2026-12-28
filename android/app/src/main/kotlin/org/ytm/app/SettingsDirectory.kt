package org.ytm.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.ytm.app.core.Dimens
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.Shapes
import org.ytm.app.core.glassFill

internal enum class SettingsPage(val label: String, val summary: String) {
    ACCOUNT("Account", "Profiles, history and scrobbling"),
    PLAYBACK("Playback", "Queue, crossfade and controls"),
    AUDIO("Audio", "Quality, loudness and balance"),
    APPEARANCE("Appearance", "Theme, player and motion"),
    LYRICS("Lyrics & widgets", "Live lyrics, lock screen and shortcuts"),
    BROWSE("Browsing", "Home, region and artist feeds"),
    CONNECT("Connections", "Bluetooth, Wi-Fi remote and proxy"),
    STORAGE("Storage & backup", "Downloads, cache and restore"),
    AI("AI features", "Providers, API keys and tools"),
    ABOUT("About", "Version, privacy and feedback"),
}

private val groups = listOf(
    listOf(SettingsPage.ACCOUNT, SettingsPage.PLAYBACK, SettingsPage.AUDIO),
    listOf(SettingsPage.APPEARANCE, SettingsPage.LYRICS, SettingsPage.BROWSE),
    listOf(SettingsPage.CONNECT, SettingsPage.STORAGE, SettingsPage.AI, SettingsPage.ABOUT),
)

@Composable
internal fun SettingsDirectory(open: (SettingsPage) -> Unit) {
    val glass = LocalGlass.current
    Column(
        Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        groups.forEach { group ->
            Column(Modifier.fillMaxWidth().glassFill(Shapes.card)) {
                group.forEachIndexed { index, page ->
                    if (index > 0) HorizontalDivider(
                        Modifier.padding(start = 64.dp, end = 16.dp), color = glass.hairlineStrong.copy(alpha = 0.12f),
                    )
                    val (icon, tint) = settingsSectionVisual(page.label)
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { open(page) }
                            .padding(horizontal = 16.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.size(36.dp).background(tint.copy(alpha = .15f), CircleShape), Alignment.Center) {
                            Icon(icon, null, Modifier.size(20.dp), tint = tint)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(page.label, style = MaterialTheme.typography.titleMedium, color = glass.ink)
                            Text(page.summary, style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = glass.inkDim)
                    }
                }
            }
        }
    }
}
