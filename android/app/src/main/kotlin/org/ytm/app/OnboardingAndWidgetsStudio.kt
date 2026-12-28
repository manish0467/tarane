package org.ytm.app

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.ytm.app.core.Dimens
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassSwitchRow
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.PillSegmentedControl
import org.ytm.app.core.PlaybackPreferences
import org.ytm.app.core.Shapes
import org.ytm.app.core.StyledCard
import org.ytm.app.core.TaraneSheet
import org.ytm.app.core.UiStyle
import org.ytm.app.core.glassFill
import org.ytm.app.playback.ArtworkPosterWidget
import org.ytm.app.playback.GlassCapsuleWidget
import org.ytm.app.playback.LiveLyricsWidget
import org.ytm.app.playback.NowPlayingWidget
import org.ytm.app.playback.SmartMixesWidget

internal data class TaraneWidgetCatalogItem(
    val title: String,
    val sizeBadge: String,
    val subtitle: String,
    val accent: Color,
    val icon: ImageVector,
    val providerClass: Class<*>,
)

internal val TARANE_WIDGET_CATALOG: List<TaraneWidgetCatalogItem> = listOf(
    TaraneWidgetCatalogItem(
        title = "Artwork poster",
        sizeBadge = "3×3",
        subtitle = "Full-bleed album cover dissolving into blurred glass controls",
        accent = Color(0xFFF0657D),
        icon = Icons.Filled.Photo,
        providerClass = ArtworkPosterWidget::class.java,
    ),
    TaraneWidgetCatalogItem(
        title = "Glass capsule",
        sizeBadge = "4×1",
        subtitle = "Translucent blurred-art pill with circular cover disc & like",
        accent = Color(0xFF38C9D4),
        icon = Icons.Filled.SmartDisplay,
        providerClass = GlassCapsuleWidget::class.java,
    ),
    TaraneWidgetCatalogItem(
        title = "Live lyrics",
        sizeBadge = "4×2",
        subtitle = "3-line synced karaoke lyrics over a dreamy blurred glass card",
        accent = Color(0xFFD96BF5),
        icon = Icons.Filled.Lyrics,
        providerClass = LiveLyricsWidget::class.java,
    ),
    TaraneWidgetCatalogItem(
        title = "For you & Smart mixes",
        sizeBadge = "4×2",
        subtitle = "Time-of-day greeting + 1-tap Most Played, Forgotten & Offline mixes",
        accent = Color(0xFF4CD48B),
        icon = Icons.Filled.AutoAwesome,
        providerClass = SmartMixesWidget::class.java,
    ),
    TaraneWidgetCatalogItem(
        title = "Now playing",
        sizeBadge = "Responsive",
        subtitle = "Adapts cleanly across 2×1, 4×1, 4×2, and vertical poster spans",
        accent = Color(0xFFF5A142),
        icon = Icons.Filled.Widgets,
        providerClass = NowPlayingWidget::class.java,
    ),
)

/** Requests Android's launcher to pin [providerClass] to the home screen in one tap. */
internal fun pinTaraneWidget(context: Context, providerClass: Class<*>, title: String, onMessage: (String) -> Unit) {
    val manager = AppWidgetManager.getInstance(context)
    if (manager.isRequestPinAppWidgetSupported) {
        val ok = runCatching {
            manager.requestPinAppWidget(ComponentName(context, providerClass), null, null)
        }.getOrDefault(false)
        if (ok) {
            onMessage("Launcher prompted to add $title widget.")
            return
        }
    }
    onMessage("Long-press your home screen → Widgets → Tarane to place $title.")
}

/**
 * Widget Studio sheet: preview descriptions and pin any of Tarane's 5 home-screen widgets in one tap.
 */
@Composable
internal fun WidgetStudioSheet(
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val glass = LocalGlass.current
    TaraneSheet(
        title = "Widget Studio",
        subtitle = "Pin Tarane's frosted-glass & blurred-art widgets to your home screen",
        icon = Icons.Filled.Widgets,
        onDismiss = onDismiss,
    ) {
        TARANE_WIDGET_CATALOG.forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Shapes.card)
                    .background(
                        Brush.linearGradient(
                            listOf(item.accent.copy(alpha = 0.20f), item.accent.copy(alpha = 0.04f)),
                        ),
                    )
                    .glassFill(Shapes.card)
                    .border(1.dp, item.accent.copy(alpha = 0.30f), Shapes.card)
                    .clickable { pinTaraneWidget(context, item.providerClass, item.title, onMessage) }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(item.accent.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(item.icon, null, Modifier.size(20.dp), tint = item.accent)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            item.title,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = glass.ink,
                        )
                        Text(
                            item.sizeBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = item.accent,
                        )
                    }
                    Text(
                        item.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.inkDim,
                    )
                }
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(item.accent.copy(alpha = 0.24f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        "Pin",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = item.accent,
                    )
                }
            }
        }
        GlassButton("Done", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
    }
}

/**
 * 3-step visual welcome shown once on first launch (and replayable from Settings) so new listeners
 * immediately discover Glass UI, LUFS audio, Spotify/YTM link import, and home-screen widgets.
 */
@Composable
internal fun FirstRunOnboardingOverlay(
    music: MusicRepository,
    settings: PlaybackPreferences,
    onOpenImport: () -> Unit,
    onMessage: (String) -> Unit,
    onFinish: () -> Unit,
) {
    val context = LocalContext.current
    val glass = LocalGlass.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableIntStateOf(0) }

    Box(
        Modifier
            .fillMaxSize()
            .background(glass.page)
            .drawBehind {
                drawRect(
                    Brush.radialGradient(
                        listOf(glass.glow.copy(alpha = 0.28f), Color.Transparent),
                        center = Offset(size.width * 0.25f, size.height * 0.16f),
                        radius = size.maxDimension * 0.72f,
                    ),
                )
            }
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = Dimens.gutter, vertical = 12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(3) { idx ->
                        Box(
                            Modifier
                                .height(5.dp)
                                .size(width = if (idx == step) 28.dp else 10.dp, height = 5.dp)
                                .clip(CircleShape)
                                .background(if (idx == step) glass.glow else glass.fillStrong),
                        )
                    }
                }
                TextButton(onClick = onFinish) {
                    Text("Skip", color = glass.inkDim)
                }
            }

            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (step) {
                    0 -> {
                        Box(
                            Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(glass.glow.copy(alpha = 0.20f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Palette, null, Modifier.size(28.dp), tint = glass.glow)
                        }
                        Text(
                            "Welcome to Tarane",
                            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                            color = glass.ink,
                        )
                        Text(
                            "Choose your look. You can change it anytime in Settings.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = glass.inkDim,
                        )
                        Text(
                            "Playback automatically counts toward the live total on Tarane’s website. A temporary ID is sent without song or account details.",
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.inkDim,
                        )
                        StyledCard(Modifier.fillMaxWidth()) {
                            Text("Interface style", style = MaterialTheme.typography.titleSmall, color = glass.ink)
                            PillSegmentedControl(
                                options = UiStyle.entries.map { it.label },
                                selected = UiStyle.entries.indexOf(settings.uiStyle).coerceAtLeast(0),
                                modifier = Modifier.fillMaxWidth(),
                            ) { idx ->
                                scope.launch { music.settings.uiStyle(UiStyle.entries[idx]) }
                            }
                            GlassSwitchRow(
                                title = "Dynamic album art colors",
                                subtitle = "Tint the app softly from whatever cover is playing",
                                checked = settings.coverColors,
                            ) { scope.launch { music.settings.coverColors(it) } }
                        }
                    }

                    1 -> {
                        Box(
                            Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFA86CF5).copy(alpha = 0.20f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Equalizer, null, Modifier.size(28.dp), tint = Color(0xFFA86CF5))
                        }
                        Text(
                            "Studio sound & your playlists",
                            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                            color = glass.ink,
                        )
                        Text(
                            "Tarane ships with ReplayGain / LUFS loudness leveling, Slowed + Reverb, 10-band per-device EQ, and instant playlist import.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = glass.inkDim,
                        )
                        StyledCard(Modifier.fillMaxWidth()) {
                            GlassSwitchRow(
                                title = "Loudness normalization (LUFS)",
                                subtitle = "Prevents loud/quiet volume jumps when shuffling",
                                checked = settings.normalize,
                            ) { scope.launch { music.settings.normalize(it) } }
                            GlassSwitchRow(
                                title = "Keep screen on while playing",
                                subtitle = "Handy for karaoke lyrics & StandBy clock mode",
                                checked = settings.keepScreenOn,
                            ) { scope.launch { music.settings.keepScreenOn(it) } }
                        }
                        GlassButton(
                            text = "Paste a Spotify or YouTube link now",
                            icon = Icons.Filled.SwapHoriz,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            onFinish()
                            onOpenImport()
                        }
                    }

                    else -> {
                        Box(
                            Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF38C9D4).copy(alpha = 0.20f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Widgets, null, Modifier.size(28.dp), tint = Color(0xFF38C9D4))
                        }
                        Text(
                            "Pin a home-screen widget",
                            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                            color = glass.ink,
                        )
                        Text(
                            "Add blurred album posters, a 4×1 glass capsule, or live 3-line karaoke lyrics straight to your home screen.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = glass.inkDim,
                        )
                        TARANE_WIDGET_CATALOG.take(3).forEach { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(Shapes.card)
                                    .glassFill(Shapes.card)
                                    .border(1.dp, item.accent.copy(alpha = 0.28f), Shapes.card)
                                    .clickable { pinTaraneWidget(context, item.providerClass, item.title, onMessage) }
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(item.icon, null, Modifier.size(22.dp), tint = item.accent)
                                Column(Modifier.weight(1f)) {
                                    Text(item.title, style = MaterialTheme.typography.titleSmall, color = glass.ink)
                                    Text(item.subtitle, style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                                }
                                Icon(Icons.Filled.Add, "Pin", Modifier.size(20.dp), tint = item.accent)
                            }
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (step > 0) {
                    GlassButton("Back", modifier = Modifier.weight(1f)) { step-- }
                }
                GlowButton(
                    text = if (step < 2) "Next" else "Start listening",
                    modifier = Modifier.weight(1.4f),
                ) {
                    if (step < 2) step++ else onFinish()
                }
            }
        }
    }
}
