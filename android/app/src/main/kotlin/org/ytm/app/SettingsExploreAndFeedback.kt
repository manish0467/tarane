package org.ytm.app

import android.app.StatusBarManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Feedback
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Send
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassChip
import org.ytm.app.core.GlassTextField
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.PlaybackPreferences
import org.ytm.app.core.Shapes
import org.ytm.app.core.TaraneSheet
import org.ytm.app.playback.PlaybackTileService

/** Requests Android 13+ to pin Tarane's Quick Settings tile in one tap, with a friendly fallback. */
internal fun requestQuickSettingsTile(context: Context, onMessage: (String) -> Unit) {
    if (Build.VERSION.SDK_INT >= 33) {
        val statusBar = context.getSystemService(StatusBarManager::class.java)
        if (statusBar != null) {
            val component = ComponentName(context, PlaybackTileService::class.java)
            val icon = Icon.createWithResource(context, org.ytm.app.playback.R.drawable.ic_tile_music)
            statusBar.requestAddTileService(
                component,
                "Tarane",
                icon,
                context.mainExecutor,
            ) { result ->
                when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                        onMessage("Tarane tile added to Quick Settings.")
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                        onMessage("Tarane is already in your Quick Settings tiles.")
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> Unit
                    else -> onMessage("Pull down Quick Settings, tap Edit, and drag Tarane into your tiles.")
                }
            }
            return
        }
    }
    onMessage("Pull down Quick Settings, tap Edit (pencil icon), and drag Tarane into your tiles.")
}

internal enum class FeedbackKind(val label: String, val icon: ImageVector) {
    FEATURE("Feature idea", Icons.Filled.Lightbulb),
    BUG("Bug report", Icons.Filled.BugReport),
    REQUEST("General request", Icons.Filled.Feedback),
}

/**
 * In-app dialog for suggesting features, reporting bugs, or sending requests without
 * exposing personal repository handles.
 */
@Composable
internal fun FeedbackRequestDialog(
    websiteUrl: String,
    initialKind: FeedbackKind = FeedbackKind.FEATURE,
    initialSubject: String = "",
    initialDetails: String = "",
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val glass = LocalGlass.current
    var kind by remember(initialKind) { mutableStateOf(initialKind) }
    var subject by remember(initialSubject) { mutableStateOf(initialSubject.take(80)) }
    var details by remember(initialDetails) { mutableStateOf(initialDetails.take(4000)) }
    val appVersion = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    val deviceLine = remember {
        "Tarane $appVersion · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}"
    }

    fun buildReportBody(): String = buildString {
        appendLine("[${kind.label}] ${subject.trim().ifBlank { "Tarane feedback" }}")
        appendLine()
        appendLine(details.trim())
        appendLine()
        appendLine("---")
        appendLine(deviceLine)
    }

    TaraneSheet(
        title = "Feedback & requests",
        subtitle = "Report a bug, suggest a feature, or share feedback",
        icon = Icons.Filled.Feedback,
        onDismiss = onDismiss,
    ) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FeedbackKind.entries.forEach { option ->
                GlassChip(option.label, kind == option) { kind = option }
            }
        }
        GlassTextField(
            value = subject,
            onValueChange = { subject = it.take(80) },
            label = "Short summary",
            placeholder = "One-line summary",
            modifier = Modifier.fillMaxWidth(),
        )
        GlassTextField(
            value = details,
            onValueChange = { details = it.take(4000) },
            label = if (kind == FeedbackKind.BUG) "What happened & steps to reproduce" else "Describe your idea or request",
            placeholder = if (kind == FeedbackKind.BUG) "Steps to reproduce…" else "Tell us what you'd love to see…",
            singleLine = false,
            minLines = 3,
            maxLines = 6,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "Includes device info only: $deviceLine",
            style = MaterialTheme.typography.bodySmall,
            color = glass.inkFaint,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassButton(
                text = "Copy",
                icon = Icons.Filled.ContentCopy,
                enabled = details.isNotBlank() || subject.isNotBlank(),
                modifier = Modifier.weight(1f),
            ) {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText("Tarane feedback", buildReportBody()))
                onMessage("Copied feedback to clipboard.")
                onDismiss()
            }
            GlowButton(
                text = "Send",
                icon = Icons.Filled.Send,
                enabled = details.isNotBlank() || subject.isNotBlank(),
                modifier = Modifier.weight(1.2f),
            ) {
                val fullSubject = "[Tarane ${kind.label}] ${subject.trim().ifBlank { "Feedback" }}"
                val body = buildReportBody()
                val emailIntent = Intent(Intent.ACTION_SENDTO).apply {
                    data = Uri.parse("mailto:feedback@tarane.app")
                    putExtra(Intent.EXTRA_SUBJECT, fullSubject)
                    putExtra(Intent.EXTRA_TEXT, body)
                }
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, fullSubject)
                    putExtra(Intent.EXTRA_TEXT, body)
                }
                try {
                    context.startActivity(emailIntent)
                    onDismiss()
                } catch (_: Exception) {
                    try {
                        context.startActivity(Intent.createChooser(shareIntent, "Send Tarane feedback"))
                        onDismiss()
                    } catch (_: Exception) {
                        onMessage("No email or share app found. Use Copy or visit $websiteUrl")
                    }
                }
            }
        }
    }
}

internal fun settingsSectionVisual(title: String): Pair<ImageVector, Color> = when (title.lowercase()) {
    "appearance" -> Icons.Filled.Palette to Color(0xFFF0657D)
    "screen timeout" -> Icons.Filled.Schedule to Color(0xFF6B9CF5)
    "skip buttons" -> Icons.Filled.Tune to Color(0xFF38C9D4)
    "playback", "playback & queue" -> Icons.Filled.GraphicEq to Color(0xFFF5A142)
    "audio", "audio & dsp", "streaming quality" -> Icons.Filled.Headphones to Color(0xFFA86CF5)
    "connections", "bluetooth, car & remote" -> Icons.Filled.Bluetooth to Color(0xFF38C9D4)
    "lyrics & widgets", "live lyrics" -> Icons.Filled.Lyrics to Color(0xFFD96BF5)
    "widgets & shortcuts" -> Icons.Filled.Widgets to Color(0xFF38C9D4)
    "ai features" -> Icons.Filled.AutoAwesome to Color(0xFFD96BF5)
    "browsing" -> Icons.Filled.Public to Color(0xFF4CD48B)
    "song cache" -> Icons.Filled.SaveAlt to Color(0xFF5FA8F5)
    "backup & restore", "settings backup" -> Icons.Filled.SaveAlt to Color(0xFF5FA8F5)
    "downloads" -> Icons.Filled.Download to Color(0xFF4CD48B)
    "scrobbling" -> Icons.Filled.Equalizer to Color(0xFFE86A92)
    "network & proxy" -> Icons.Filled.Public to Color(0xFF38C9D4)
    "storage & backup", "storage" -> Icons.Filled.Storage to Color(0xFF9AA7B8)
    "feedback & requests" -> Icons.Filled.Feedback to Color(0xFF6B9CF5)
    "about" -> Icons.Filled.Info to Color(0xFF9AA7B8)
    else -> Icons.Filled.Person to Color(0xFFA86CF5)
}

@Composable
internal fun ProxySettingsBlock(
    music: org.ytm.app.core.MusicRepository,
    settings: PlaybackPreferences,
    onMessage: (String) -> Unit,
) {
    val glass = LocalGlass.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var mode by remember(settings.proxyMode) { mutableStateOf(settings.proxyMode) }
    var url by remember(settings.proxyUrl) { mutableStateOf(settings.proxyUrl) }

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Proxy route", style = MaterialTheme.typography.titleSmall, color = glass.ink)
        org.ytm.app.core.PillSegmentedControl(
            options = org.ytm.app.core.ProxyMode.entries.map { it.label },
            selected = org.ytm.app.core.ProxyMode.entries.indexOf(mode).coerceAtLeast(0),
            modifier = Modifier.fillMaxWidth(),
        ) { idx ->
            val picked = org.ytm.app.core.ProxyMode.entries[idx]
            mode = picked
            if (picked != org.ytm.app.core.ProxyMode.CUSTOM) {
                scope.launch {
                    music.settings.proxy(picked, url)
                    music.reloadClientForProxy()
                    onMessage("Proxy set to ${picked.label}.")
                }
            }
        }
        if (mode == org.ytm.app.core.ProxyMode.CUSTOM) {
            GlassTextField(
                value = url,
                onValueChange = { url = it.trim() },
                label = "Proxy URL (HTTP or SOCKS5)",
                placeholder = "socks5://127.0.0.1:1080",
                modifier = Modifier.fillMaxWidth(),
            )
            GlassButton(
                text = "Apply proxy",
                enabled = url.startsWith("http://") || url.startsWith("https://") || url.startsWith("socks5://") || url.startsWith("socks5h://"),
                modifier = Modifier.fillMaxWidth(),
            ) {
                scope.launch {
                    music.settings.proxy(org.ytm.app.core.ProxyMode.CUSTOM, url)
                    music.reloadClientForProxy()
                    onMessage("Custom proxy applied.")
                }
            }
        }
    }
}

/**
 * Local-only crash log inspector (zero telemetry). Lets users inspect recent crashes recorded on
 * this device, copy a scrubbed trace to clipboard, or pre-fill a bug report with it.
 */
@Composable
internal fun CrashLogViewerSheet(
    onAttachToBugReport: (subject: String, details: String) -> Unit,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val glass = LocalGlass.current
    var entries by remember { mutableStateOf(org.ytm.app.core.LocalCrashLog.list(context)) }
    var expandedId by remember { mutableStateOf(entries.firstOrNull()?.id) }

    TaraneSheet(
        title = "Local crash logs",
        subtitle = "Zero telemetry · stored only on this phone with secrets scrubbed",
        icon = Icons.Filled.BugReport,
        onDismiss = onDismiss,
    ) {
        if (entries.isEmpty()) {
            org.ytm.app.core.StyledCard(Modifier.fillMaxWidth()) {
                Text(
                    "No crashes recorded on this device.",
                    style = MaterialTheme.typography.titleSmall,
                    color = glass.ink,
                )
                Text(
                    "If Tarane ever crashes unexpectedly, a sanitized stack trace will be saved here so you can copy it into a bug report. Nothing is ever uploaded automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.inkDim,
                )
            }
            GlassButton("Close", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
        } else {
            entries.forEach { entry ->
                val expanded = expandedId == entry.id
                org.ytm.app.core.StyledCard(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { expandedId = if (expanded) null else entry.id },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                entry.exceptionType.substringAfterLast('.'),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = glass.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${entry.formatTimestamp()} · ${entry.threadName}${if (entry.message.isNotBlank()) " · ${entry.message}" else ""}",
                                style = MaterialTheme.typography.bodySmall,
                                color = glass.inkDim,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = if (expanded) "Collapse" else "Expand",
                            tint = glass.inkDim,
                        )
                    }
                    if (expanded) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(Shapes.card)
                                .background(glass.fillStrong)
                                .horizontalScroll(rememberScrollState())
                                .padding(10.dp),
                        ) {
                            Text(
                                text = entry.stackTrace.lines().take(28).joinToString("\n"),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = glass.inkDim,
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassButton(
                                text = "Copy trace",
                                icon = Icons.Filled.ContentCopy,
                                modifier = Modifier.weight(1f),
                            ) {
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("Tarane crash log", entry.formatSanitizedReport()))
                                onMessage("Copied sanitized crash trace to clipboard.")
                            }
                            GlowButton(
                                text = "Report bug",
                                icon = Icons.Filled.BugReport,
                                modifier = Modifier.weight(1f),
                            ) {
                                val shortName = entry.exceptionType.substringAfterLast('.')
                                onAttachToBugReport(
                                    "Crash: $shortName",
                                    "What I was doing before the crash:\n\n\n${entry.formatSanitizedReport()}",
                                )
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassButton(
                    text = "Clear all",
                    icon = Icons.Filled.DeleteOutline,
                    modifier = Modifier.weight(1f),
                ) {
                    org.ytm.app.core.LocalCrashLog.clear(context)
                    entries = emptyList()
                    onMessage("Cleared local crash logs.")
                }
                GlassButton("Close", modifier = Modifier.weight(1f), onClick = onDismiss)
            }
        }
    }
}
