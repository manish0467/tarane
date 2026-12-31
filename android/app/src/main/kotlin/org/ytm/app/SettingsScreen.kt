package org.ytm.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import org.ytm.app.update.summary
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.active
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ScreenHeading
import org.ytm.app.account.AccountSection
import org.ytm.app.core.Dimens
import org.ytm.app.core.SCREEN_TIMEOUT_CHOICES
import org.ytm.app.core.SCREEN_TIMEOUT_UNLIMITED
import org.ytm.app.core.SKIP_CHOICES
import org.ytm.app.search.clearSearchHistory
import coil.imageLoader
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.SwitchDefaults
import androidx.compose.ui.graphics.Color
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.HOLD_TO_LIKE_SECONDS
import org.ytm.app.core.PillSegmentedControl
import org.ytm.app.core.Shapes
import org.ytm.app.core.glassFill
import org.ytm.app.core.ThemeMode
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.MaterialTheme
import org.ytm.app.core.load
import org.ytm.app.core.share
import uniffi.ytm_ffi.aiHelpText
import uniffi.ytm_ffi.AiProvider
import uniffi.ytm_ffi.StreamQuality

private const val TARANE_WEBSITE = "https://tarane.gettarane.workers.dev/"

@Composable
internal fun SettingsScreen(music: MusicRepository, close: () -> Unit, openHelp: (() -> Unit)? = null) {
    val values by music.settings.values.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var licences by remember { mutableStateOf(false) }
    var choosingScreenTimeout by rememberSaveable { mutableStateOf(false) }

    fun change(action: suspend () -> Unit) {
        scope.launch {
            message = (load(action) as? LoadState.Failed)?.message
        }
    }

    val context = LocalContext.current
    fun openLink(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            message = "No browser is available to open the link."
        }
    }

    val sharedAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) change { music.settings.sharedDownloads(true) }
        else message = "Storage access is required to share downloads on this Android version."
    }

    var query by rememberSaveable { mutableStateOf("") }
    val terms = remember(query) { settingSearchTerms(query) }
    val scroll = rememberScrollState()
    val hiddenHome by music.homeLayout.hidden.collectAsStateWithLifecycle()
    val aiKeywords = remember {
        (listOf(
            "Enable AI", "API key", "Make a mix", "Steer the radio", "DJ voice",
            uniffi.ytm_ffi.aiLyricsText("setting"), uniffi.ytm_ffi.aiSearchText("setting"),
            uniffi.ytm_ffi.aiSingText("setting"), uniffi.ytm_ffi.aiReplayText("write"),
            uniffi.ytm_ffi.aiPlaylistText("suggest"), uniffi.ytm_ffi.aiJamText("blend"),
            uniffi.ytm_ffi.aiAboutText("menu"), aiHelpText("title"), uniffi.ytm_ffi.aiDjText("setting"),
        ) + AiProvider.entries.map { it.label }).joinToString(" ")
    }
    val settings = values
    val sections = buildList {
        add(SettingsSection("Account", "Google YouTube Music sign in sign out switch channel") { AccountSection(music) })
        if (settings != null) {
            section("Appearance") {
                setting("Theme", "System Dark Light") {
                    Text("Theme", Modifier.padding(start = 16.dp, top = 14.dp, bottom = 10.dp),
                        style = MaterialTheme.typography.titleSmall, color = LocalGlass.current.ink)
                    val modes = listOf(ThemeMode.SYSTEM to "System", ThemeMode.DARK to "Dark", ThemeMode.LIGHT to "Light")
                    PillSegmentedControl(modes.map { it.second }, modes.indexOfFirst { it.first == settings.theme }.coerceAtLeast(0),
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp)) { change { music.settings.theme(modes[it].first) } }
                }
                toggle("Colours from album art", settings.coverColors, subtitle = "Tint the app with the playing song's cover") {
                    change { music.settings.coverColors(it) }
                }
                toggle("Reduce motion", settings.reduceMotion, subtitle = "Keep the player backdrop and placeholders still") {
                    change { music.settings.reduceMotion(it) }
                }
            }
            section("Screen timeout") {
                toggle(
                    "Keep screen on",
                    settings.keepScreenOn,
                    subtitle = if (settings.keepScreenOn) "While Tarane is open" else "Use your phone’s screen timeout",
                    keywords = if (settings.keepScreenOn) null else "Idle timeout",
                ) { change { music.settings.keepScreenOn(it) } }
                if (settings.keepScreenOn) {
                    action("Idle timeout", screenTimeoutLabel(settings.screenTimeoutMinutes)) {
                        choosingScreenTimeout = true
                    }
                }
            }
            section("Skip buttons") {
                val labels = SKIP_CHOICES.map { "${it}s" }
                setting("Skip back", "Rewind") {
                    Text("Skip back", Modifier.padding(start = 16.dp, top = 14.dp, bottom = 8.dp),
                        style = MaterialTheme.typography.titleSmall, color = LocalGlass.current.ink)
                    PillSegmentedControl(labels, SKIP_CHOICES.indexOf(settings.skipBackSeconds).coerceAtLeast(0),
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp)) { change { music.settings.skipBack(SKIP_CHOICES[it]) } }
                }
                setting("Skip forward", "Fast forward") {
                    Text("Skip forward", Modifier.padding(start = 16.dp, top = 14.dp, bottom = 8.dp),
                        style = MaterialTheme.typography.titleSmall, color = LocalGlass.current.ink)
                    PillSegmentedControl(labels, SKIP_CHOICES.indexOf(settings.skipForwardSeconds).coerceAtLeast(0),
                        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) { change { music.settings.skipForward(SKIP_CHOICES[it]) } }
                }
            }
            section("Playback") {
                toggle("Autoplay", settings.autoplay, subtitle = "When the queue ends, keep playing similar songs") {
                    change { music.settings.autoplay(it) }
                }
                setting("Crossfade", "Blend songs DJ-style") {
                    Text("Crossfade", Modifier.padding(start = 16.dp, top = 14.dp),
                        style = MaterialTheme.typography.titleSmall, color = LocalGlass.current.ink)
                    Text("Songs blend into the next, DJ-style, each at its own matched loudness. Off in a Jam.",
                        Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp),
                        style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.inkDim)
                    PillSegmentedControl(org.ytm.app.core.CROSSFADE_CHOICES.map { if (it == 0) "Off" else "${it}s" },
                        org.ytm.app.core.CROSSFADE_CHOICES.indexOf(settings.crossfadeSeconds).coerceAtLeast(0),
                        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                        change { music.settings.crossfade(org.ytm.app.core.CROSSFADE_CHOICES[it]) }
                    }
                }
                toggle("Tap the playing song to pause", settings.tapToToggle,
                    subtitle = "Tapping the song that's playing (in a list, on its cover, or Play on a one-song album or playlist) pauses or resumes it instead of starting it over") {
                    change { music.settings.tapToToggle(it) }
                }
                toggle("Hold to like songs", settings.holdToLike,
                    subtitle = "Hold a song row to add it to Liked songs. Release sooner to start playlist selection.",
                    keywords = if (settings.holdToLike) null else "Hold duration") {
                    change { music.settings.holdToLike(it) }
                }
                if (settings.holdToLike) setting("Hold duration") {
                    Text("Hold duration", Modifier.padding(start = 16.dp, top = 8.dp, bottom = 6.dp),
                        style = MaterialTheme.typography.titleSmall, color = LocalGlass.current.ink)
                    PillSegmentedControl(HOLD_TO_LIKE_SECONDS.map { "${it}s" },
                        HOLD_TO_LIKE_SECONDS.indexOf(settings.holdToLikeSeconds),
                        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                        change { music.settings.holdToLikeSeconds(HOLD_TO_LIKE_SECONDS[it]) }
                    }
                }
                // What's snoozed (from a song's menu, Snooze…), each with when it ends and a way to end it now.
                val snoozes = settings.snoozed.active()
                if (snoozes.isNotEmpty()) setting("Snoozed", snoozes.joinToString(" ") { it.label }) {
                    androidx.compose.material3.Text("Snoozed", Modifier.padding(start = 16.dp, top = 12.dp),
                        style = androidx.compose.material3.MaterialTheme.typography.titleSmall)
                    val context = androidx.compose.ui.platform.LocalContext.current
                    snoozes.forEach { snooze ->
                        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                                androidx.compose.material3.Text(snooze.label, maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                androidx.compose.material3.Text(
                                    (if (snooze.kind == org.ytm.app.core.Snooze.Kind.SONG) "Song" else "Artist") + " · until " +
                                        android.text.format.DateUtils.formatDateTime(context, snooze.until,
                                            android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_ABBREV_MONTH),
                                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                                    color = org.ytm.app.core.LocalGlass.current.inkDim)
                            }
                            androidx.compose.material3.TextButton(onClick = { change { music.settings.wake(snooze.kind, snooze.id) } }) {
                                androidx.compose.material3.Text("Wake")
                            }
                        }
                    }
                }
                toggle("High quality on Wi-Fi", settings.quality == StreamQuality.HIGH) { change { music.settings.quality(it) } }
                toggle("High quality on mobile data", settings.mobileQuality == StreamQuality.HIGH,
                    subtitle = "Uses more data; standard is lighter on your plan") { change { music.settings.mobileQuality(it) } }
                toggle("Skip silence", settings.skipSilence, subtitle = "Trim quiet gaps, handy for podcasts") {
                    change { music.settings.skipSilence(it) }
                }
                toggle("Volume normalization", settings.normalize) { change { music.settings.normalize(it) } }
                toggle("Skip SponsorBlock segments", settings.sponsorBlock) { change { music.settings.sponsorBlock(it) } }
                toggle(
                    "YouTube watch history",
                    settings.youtubeHistory,
                    subtitle = "Sends songs you play to your signed-in YouTube account. Turn it on to help YouTube Music personalize recommendations. Off by default.",
                ) { change { music.settings.youtubeHistory(it) } }
            }
            section("Live lyrics") {
                setting("Live lyrics", "Floating island display over other apps") { LiveLyricsSetting(music, settings.liveLyrics) }
            }
            section("Browsing") {
                toggle("Hide explicit songs", settings.hideExplicit) { change { music.settings.explicit(it) } }
                toggle("Show podcasts", settings.podcasts) { change { music.settings.podcasts(it) } }
                setting("Country", "Region") { CountrySetting(music, settings.country) }
            }
            section("Song cache") {
                setting("Keep played songs", "Clear song cache offline storage") { SongCacheSetting(music, settings.songCacheMb) }
            }
            section("Downloads") {
                setting("Download limit", "Storage space") { StorageLimitSetting(music, settings.storageLimitMb) }
                toggle("Wi-Fi only downloads", settings.wifiDownloads) { change { music.settings.wifiDownloads(it) } }
                toggle("Save downloads to shared music", settings.sharedDownloads, subtitle = "Visible to other music apps") { enabled ->
                    val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
                    if (enabled && Build.VERSION.SDK_INT < 29 &&
                        ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED) {
                        sharedAccess.launch(permission)
                    } else change { music.settings.sharedDownloads(enabled) }
                }
            }
            add(SettingsSection("Sync", "Sync with Google Drive sync now disconnect") { DriveSyncSettings(music) })
            add(SettingsSection("Settings backup", "Export settings import settings") { SettingsBackup(music.settings) })
            if (hiddenHome.isNotEmpty()) section("Hidden Home sections") {
                hiddenHome.sorted().forEach { section ->
                    action(section, "Show on Home") { music.homeLayout.restore(section) }
                }
            }
            if (openHelp != null && settings.aiHelp) {
                section("Help") {
                    action(aiHelpText("title"), aiHelpText("disclaimer"), action = openHelp)
                }
            }
            add(SettingsSection("AI · Beta", aiKeywords) { AiSettings(music, settings) })
            section("Scrobbling") {
                setting("Enable scrobbling", "Last.fm ListenBrainz sign in token") { ScrobbleSettings(music, settings) }
            }
            section("Storage") {
                action("Clear search history", "Forget the searches kept on this phone") {
                    change { clearSearchHistory(context); message = "Search history cleared." }
                }
                action("Clear image cache", "Covers download again as you browse") {
                    change {
                        @OptIn(coil.annotation.ExperimentalCoilApi::class)
                        context.imageLoader.let { loader -> loader.memoryCache?.clear(); loader.diskCache?.clear() }
                        message = "Image cache cleared."
                    }
                }
            }
            section("About") {
                setting("Tarane", "Version GPL-3.0 Manish") {
                    val version = remember(context) {
                        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
                    }
                    SettingAction("Tarane", "Version $version · by Manish · GPL-3.0") {}
                }
                setting("Build verification", "Signing certificate unofficial build official release") {
                    val fingerprint = remember(context) { context.signingCertificateSha256() }
                    val provenance = remember(context) { context.buildProvenance() }
                    SettingAction("Build verification", provenance.summary(fingerprint)) {
                        if (provenance == BuildProvenance.UNOFFICIAL) openLink(TARANE_WEBSITE)
                    }
                }
                action("Website") { openLink(TARANE_WEBSITE) }
                action("Share app") { share(context, "Tarane", TARANE_WEBSITE) }
                action("Privacy policy") { openLink("${TARANE_WEBSITE}privacy/") }
                // F-Droid's build has no updater of its own: F-Droid updates it.
                if (org.ytm.app.BuildConfig.SELF_UPDATE) {
                    setting("Check for updates") {
                        val update by org.ytm.app.update.Updater.state.collectAsStateWithLifecycle()
                        SettingAction("Check for updates", update.summary()) {
                            if (update.update != null) org.ytm.app.update.Updater.showDialog()
                            else org.ytm.app.update.Updater.check(context, manual = true)
                        }
                    }
                    setting("Check for updates automatically") {
                        var automatic by remember { mutableStateOf(org.ytm.app.update.Updater.automatic(context)) }
                        SettingSwitch("Check for updates automatically", automatic) {
                            automatic = it
                            org.ytm.app.update.Updater.setAutomatic(context, it)
                        }
                    }
                }
                action("Licences", "Inter typeface: SIL Open Font License 1.1") { licences = true }
            }
        }
    }
    val visibleSections = if (terms.isEmpty()) sections else sections.mapNotNull { it.matching(terms) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = Dimens.gap, end = Dimens.gutter, top = 4.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = close)
            Text("Settings", style = MaterialTheme.typography.headlineMedium, color = LocalGlass.current.ink)
        }
        SettingsSearchField(query) {
            query = it
            scope.launch { scroll.scrollTo(0) }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(bottom = 24.dp)) {
            visibleSections.forEach { section ->
                key(section.title) {
                    if (section.grouped) SettingsGroup(section.title) {
                        section.rows.forEach { row -> key(row.title) { row.content() } }
                    } else {
                        section.rows.forEach { it.content() }
                    }
                }
            }
            if (settings == null) LoadingRow()
            else if (visibleSections.isEmpty()) org.ytm.app.core.MessageRow("No settings match your search.")
            message?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = LocalGlass.current.inkDim) }
        }
    }
    if (settings?.keepScreenOn == true && choosingScreenTimeout) {
        ScreenTimeoutPicker(settings.screenTimeoutMinutes, dismiss = { choosingScreenTimeout = false }) { minutes ->
            choosingScreenTimeout = false
            change { music.settings.screenTimeoutMinutes(minutes) }
        }
    }
    if (licences) {
        val context = LocalContext.current
        val interLicense = remember { runCatching { context.assets.open("licenses/Inter-OFL.txt").bufferedReader().use { it.readText() } }.getOrDefault("") }
        val gasoekLicense = remember { runCatching { context.assets.open("licenses/GasoekOne-OFL.txt").bufferedReader().use { it.readText() } }.getOrDefault("") }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { licences = false },
            title = { Text("Licences") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("Tarane is free software under the GNU General Public License v3.0. " +
                        "It is built on ytm-rs by grapedjuice (GPL-3.0). " +
                        "Parts of the player's design follow BitChord (GPL-3.0).\n\nInter", style = MaterialTheme.typography.bodyMedium)
                    Text(interLicense, style = MaterialTheme.typography.bodySmall)
                    Text("\nGasoek One", style = MaterialTheme.typography.bodyMedium)
                    Text(gasoekLicense, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { licences = false }) { Text("Close") } },
        )
    }
}

private fun screenTimeoutLabel(minutes: Int): String = when (minutes) {
    SCREEN_TIMEOUT_UNLIMITED -> "No limit"
    1 -> "1 minute"
    else -> "$minutes minutes"
}

@Composable
private fun ScreenTimeoutPicker(selectedMinutes: Int, dismiss: () -> Unit, select: (Int) -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Idle timeout") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                Text("After this much time without interaction, your phone’s screen timeout takes over.")
                SCREEN_TIMEOUT_CHOICES.forEach { minutes ->
                    val selected = minutes == selectedMinutes
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected, role = Role.RadioButton) { select(minutes) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Text(screenTimeoutLabel(minutes))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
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

/** A settings row that does something when tapped. */
@Composable
internal fun SettingAction(title: String, subtitle: String? = null, action: () -> Unit) {
    val glass = LocalGlass.current
    Column(Modifier.fillMaxWidth().clickable(onClick = action).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = glass.ink)
        subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = glass.inkDim) }
    }
}

/**
 * The download limit: how much the downloads use, and the most they may take, which can
 * be anything up to what the phone has room for while keeping its safety reserve free.
 */
@Composable
private fun StorageLimitSetting(music: org.ytm.app.core.MusicRepository, limitMb: Int) {
    val glass = LocalGlass.current
    val scope = rememberCoroutineScope()
    val rows by music.downloads.rows.collectAsStateWithLifecycle(initialValue = emptyList())
    val used = rows.filter { it.status == org.ytm.app.core.DownloadStatus.DONE }.sumOf { it.total ?: it.completed }
    val free = remember(rows) { music.downloads.freeBytes() }
    // The most it can be: what's downloaded plus what's free, less the 500 MB the phone keeps.
    val maxMb = ((used + free - 500L * 1024 * 1024) / (1024L * 1024)).coerceAtLeast(100).toInt()
    var text by remember(limitMb) { mutableStateOf("%.1f".format(limitMb / 1024.0)) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text("Download limit", style = MaterialTheme.typography.bodyLarge, color = glass.ink)
        Text("%.2f GB used of %.1f GB · %.1f GB free on the phone".format(used / 1073741824.0, limitMb / 1024.0, free / 1073741824.0),
            style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
        androidx.compose.material3.LinearProgressIndicator(
            progress = { (used.toFloat() / (limitMb * 1048576f)).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            color = if (used > limitMb * 1048576L * 0.9) Color(0xFFFFB347) else glass.glow,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.OutlinedTextField(
                value = text,
                onValueChange = { text = it.filter { c -> c.isDigit() || c == '.' }.take(6); error = null },
                label = { Text("GB") },
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = {
                val mb = text.toDoubleOrNull()?.times(1024)?.toInt()
                error = when {
                    mb == null || mb < 100 -> "Enter at least 0.1 GB"
                    mb > maxMb -> "This phone has room for up to %.1f GB".format(maxMb / 1024.0)
                    else -> { scope.launch { music.settings.storageLimitMb(mb) }; null }
                }
            }) { Text("Set") }
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFF6B6B)) }
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(1, 2, 5, 10).filter { it * 1024 <= maxMb }.forEach { gb ->
                org.ytm.app.core.GlassChip("$gb GB", limitMb == gb * 1024) { scope.launch { music.settings.storageLimitMb(gb * 1024) } }
            }
        }
        Text("Downloads stop at the limit, and always leave 500 MB free on the phone. Smart Offline fits its mix inside it.",
            style = MaterialTheme.typography.bodySmall, color = glass.inkFaint, modifier = Modifier.padding(top = 8.dp))
    }
}

/** Settings › Song cache: how much the songs you play may keep on the phone, and emptying it. */
@Composable
private fun SongCacheSetting(music: org.ytm.app.core.MusicRepository, sizeMb: Int) {
    val glass = LocalGlass.current
    val scope = rememberCoroutineScope()
    val kept by music.songCache.songs.collectAsStateWithLifecycle()
    var used by remember { mutableStateOf(0L) }
    LaunchedEffect(kept, sizeMb) { used = music.songCache.usedBytes() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text("Keep played songs", style = MaterialTheme.typography.bodyLarge, color = glass.ink)
        Text(
            if (sizeMb == 0) "Off: songs stream every time and don't play offline"
            else "%d songs ready offline · %.2f GB used of %s".format(kept.size, used / 1073741824.0, size(sizeMb)),
            style = MaterialTheme.typography.bodySmall, color = glass.inkDim,
        )
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            org.ytm.app.core.SONG_CACHE_SIZES.forEach { mb ->
                org.ytm.app.core.GlassChip(if (mb == 0) "Off" else size(mb), sizeMb == mb) {
                    scope.launch { music.settings.songCacheMb(mb) }
                }
            }
        }
        Text("Songs you play stay on the phone and play again from it, offline too. When it's full, the ones " +
            "played longest ago make room. Downloads are kept apart.",
            style = MaterialTheme.typography.bodySmall, color = glass.inkFaint, modifier = Modifier.padding(top = 8.dp))
        if (used > 0) TextButton(onClick = { scope.launch { music.songCache.clear(); used = music.songCache.usedBytes() } }) {
            Text("Clear song cache")
        }
    }
}

private fun size(mb: Int) = if (mb < 1024) "$mb MB" else "${mb / 1024} GB"
