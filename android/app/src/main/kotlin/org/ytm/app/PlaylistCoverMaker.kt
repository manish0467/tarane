package org.ytm.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.ytm.app.core.CoverIcons
import org.ytm.app.core.CoverPalettes
import org.ytm.app.core.CustomPlaylistCover
import org.ytm.app.core.CustomPlaylistCoverArt
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassTextField
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.StyledCard
import org.ytm.app.core.TaraneSheet

/**
 * In-app cover designer for saved sessions and playlists: pick a gradient palette, icon,
 * and optional title/subtitle overlay with live preview.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaylistCoverMakerDialog(
    defaultTitle: String,
    existing: CustomPlaylistCover?,
    onSave: (CustomPlaylistCover) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val glass = LocalGlass.current
    var paletteIndex by remember(existing) { mutableIntStateOf(existing?.paletteIndex ?: 0) }
    var iconKey by remember(existing) { mutableStateOf(existing?.iconKey ?: CoverIcons.first().key) }
    var title by remember(existing, defaultTitle) { mutableStateOf(existing?.title ?: defaultTitle.take(36)) }
    var subtitle by remember(existing) { mutableStateOf(existing?.subtitle ?: "") }

    val draft = CustomPlaylistCover(
        paletteIndex = paletteIndex,
        iconKey = iconKey,
        title = title.trim(),
        subtitle = subtitle.trim(),
    )

    TaraneSheet(
        title = "Customize cover",
        subtitle = "Design custom gradient artwork for your playlist",
        icon = Icons.Filled.Palette,
        onDismiss = onDismiss,
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            CustomPlaylistCoverArt(cover = draft, modifier = Modifier.size(184.dp))
        }

        StyledCard(Modifier.fillMaxWidth()) {
            Text("Palette", style = MaterialTheme.typography.labelLarge, color = glass.inkDim)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CoverPalettes.forEachIndexed { idx, palette ->
                    val selected = idx == paletteIndex
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(palette.glow, palette.start)))
                            .then(
                                if (selected) Modifier.border(2.5.dp, Color.White, CircleShape)
                                else Modifier.border(1.dp, glass.hairline, CircleShape),
                            )
                            .clickable { paletteIndex = idx },
                    )
                }
            }

            Text("Icon", style = MaterialTheme.typography.labelLarge, color = glass.inkDim)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CoverIcons.forEach { option ->
                    val selected = option.key == iconKey
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(if (selected) glass.glow.copy(alpha = 0.25f) else glass.fillStrong)
                            .border(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) glass.glow else glass.hairline,
                                shape = CircleShape,
                            )
                            .clickable { iconKey = option.key },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(option.icon, option.label, tint = if (selected) glass.glow else glass.ink, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }

        GlassTextField(
            value = title,
            onValueChange = { title = it.take(40) },
            label = "Cover title",
            placeholder = "Playlist title",
            modifier = Modifier.fillMaxWidth(),
        )
        GlassTextField(
            value = subtitle,
            onValueChange = { subtitle = it.take(40) },
            label = "Subtitle (optional)",
            placeholder = "Mood, year, or tagline",
            modifier = Modifier.fillMaxWidth(),
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (existing != null) {
                GlassButton("Reset", modifier = Modifier.weight(1f)) {
                    onReset()
                    onDismiss()
                }
            } else {
                GlassButton("Cancel", modifier = Modifier.weight(1f), onClick = onDismiss)
            }
            GlowButton("Save cover", Icons.Filled.Check, modifier = Modifier.weight(1.3f)) {
                onSave(draft)
                onDismiss()
            }
        }
    }
}
