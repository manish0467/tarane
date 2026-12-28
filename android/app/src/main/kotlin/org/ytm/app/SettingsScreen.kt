package org.ytm.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import org.ytm.app.update.summary
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.platform.LocalFocusManager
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
import org.ytm.app.account.AccountSection
import org.ytm.app.core.Dimens
import org.ytm.app.core.SCREEN_TIMEOUT_CHOICES
import org.ytm.app.core.SCREEN_TIMEOUT_UNLIMITED
import org.ytm.app.core.SKIP_CHOICES
import org.ytm.app.search.clearSearchHistory
import coil.imageLoader
import androidx.compose.foundation.background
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
import org.ytm.app.core.GlassChip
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
    var feedbackOpen by remember { mutableStateOf(false) }
    var feedbackPrefill by remember { mutableStateOf<Triple<FeedbackKind, String, String>?>(null) }
    var crashLogsOpen by remember { mutableStateOf(false) }
    var crashLogCount by remember { mutableStateOf(0) }
    var instaBridgeOpen by remember { mutableStateOf(false) }
    var widgetStudioOpen by remember { mutableStateOf(false) }
    var wifiQrOpen by remember { mutableStateOf(false) }
    var discordTokenOpen by remember { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var choosingScreenTimeout by rememberSaveable { mutableStateOf(false) }

    fun change(action: suspend () -> Unit) {
        scope.launch {
            message = (load(action) as? LoadState.Failed)?.message
        }
    }

    val context = LocalContext.current
    LaunchedEffect(crashLogsOpen) {
        crashLogCount = org.ytm.app.core.LocalCrashLog.list(context).size
    }
    fun launchLockWallpaper() {
        val component = android.content.ComponentName(
            context,
            org.ytm.app.playback.LockLyricsWallpaperService::class.java,
        )
        val direct = Intent(android.app.WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
            .putExtra(android.app.WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, component)
        val fallback = Intent(android.app.WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)
        try {
            context.startActivity(direct)
        } catch (_: Exception) {
            try {
                context.startActivity(fallback)
            } catch (_: Exception) {
                message = "This device does not support live wallpapers."
            }
        }
    }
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
    val idleWallpaperRev by org.ytm.app.playback.LockWallpaperDefaults.revision.collectAsStateWithLifecycle()
    val hasIdleWallpaper = remember(idleWallpaperRev) { org.ytm.app.playback.LockWallpaperDefaults.hasCustom(context) }
    val pickIdleWallpaper = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = org.ytm.app.playback.LockWallpaperDefaults.saveFromUri(context, uri)
                message = if (ok) "Default lock-screen wallpaper saved — shown whenever music is paused or stopped."
                else "Couldn't read that photo."
            }
        }
    }

    var query by rememberSaveable { mutableStateOf("") }
    val terms = remember(query) { settingSearchTerms(query) }
    val directoryScroll = rememberScrollState()
    val contentScroll = key(page, query) { rememberScrollState() }
    val focus = LocalFocusManager.current
    fun back() {
        focus.clearFocus()
        when {
            query.isNotEmpty() -> query = ""
            page != null -> page = null
            else -> close()
        }
    }
    BackHandler(enabled = page != null || query.isNotEmpty()) { back() }
    val igConnected by music.instagramConnected.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { music.refreshInstagramSessionState() }
    val igSignInLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == android.app.Activity.RESULT_OK) {
            music.refreshInstagramSessionState()
            change { music.settings.artistInstagramPosts(true) }
            message = "Signed in to Instagram — live artist posts enabled."
            instaBridgeOpen = false
        }
    }
    val hiddenHome by music.homeLayout.hidden.collectAsStateWithLifecycle()
    val remoteUrl by music.wifiRemoteUrl.collectAsStateWithLifecycle()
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
        add(SettingsSection(SettingsPage.ACCOUNT, "Account", "Google YouTube Music Spotify profiles sign in sign out switch channel") { AccountSection(music) })
        if (settings != null) {
            section(SettingsPage.APPEARANCE, "Appearance") {
                setting("Interface style", "New UI Glass UI frosted look") {
                    Text("Interface style", Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.titleSmall, color = LocalGlass.current.ink)
                    Text(
                        if (settings.uiStyle == org.ytm.app.core.UiStyle.GLASS)
                            "Translucent panels with soft blur"
                        else
                            "Solid cards with stronger contrast",
                        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalGlass.current.inkDim,
                    )
                    val styles = org.ytm.app.core.UiStyle.entries
                    PillSegmentedControl(
                        styles.map { it.label },
                        styles.indexOf(settings.uiStyle).coerceAtLeast(0),
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    ) { change { music.settings.uiStyle(styles[it]) } }
                }
                setting("Theme", "System Dark Light") {
                    Text("Theme", Modifier.padding(start = 16.dp, top = 14.dp, bottom = 10.dp),
                        style = MaterialTheme.typography.titleSmall, color = LocalGlass.current.ink)
                    val modes = listOf(ThemeMode.SYSTEM to "System", ThemeMode.DARK to "Dark", ThemeMode.LIGHT to "Light")
                    PillSegmentedControl(modes.map { it.second }, modes.indexOfFirst { it.first == settings.theme }.coerceAtLeast(0),
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) { change { music.settings.theme(modes[it].first) } }
                }
                toggle("AMOLED true black", settings.amoledBlack, subtitle = "Pure #000000 background in dark mode") {
                    change { music.settings.amoledBlack(it) }
                }
                toggle("Colours from album art", settings.coverColors, subtitle = "Tint the app with the playing song's cover") {
                    change { music.settings.coverColors(it) }
                }
                if (!settings.coverColors) {
                    setting("Accent palette", "color theme ocean emerald amber violet rose") {
                        Text("Accent palette", Modifier.padding(start = 16.dp, top = 12.dp, bottom = 8.dp),
                            style = MaterialTheme.typography.titleSmall, color = LocalGlass.current.ink)
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            org.ytm.app.core.AccentPreset.entries.forEach { preset ->
                                GlassChip(preset.label, selected = settings.accentPreset == preset) {
                                    change { music.settings.accentPreset(preset) }
                                }
                            }
                        }
                    }
                }
                setting("Now Playing layout", "Classic Cinematic Minimal full bleed") {
                    Text("Now Playing layout", Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.titleSmall, color = LocalGlass.current.ink)
                    Text(
                        settings.playerLayout.detail,
                        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalGlass.current.inkDim,
                    )
                    val layouts = org.ytm.app.core.PlayerLayout.entries
                    PillSegmentedControl(
                        layouts.map { it.label.substringBefore(' ') },
                        layouts.indexOf(settings.playerLayout).coerceAtLeast(0),
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    ) { change { music.settings.playerLayout(layouts[it]) } }
                }
                toggle("Animated album canvas", settings.animatedCanvas, subtitle = "Gently animate album covers") {
                    change { music.settings.animatedCanvas(it) }
                }
                toggle("Reduce motion", settings.reduceMotion, subtitle = "Keep the player backdrop and placeholders still") {
                    change { music.settings.reduceMotion(it) }
                }
            }
            section(SettingsPage.BROWSE, "Browsing") {
                toggle("Hide explicit songs", settings.hideExplicit) { change { music.settings.explicit(it) } }
                toggle("Show podcasts", settings.podcasts) { change { music.settings.podcasts(it) } }
                setting("Country", "Region") { CountrySetting(music, settings.country) }
            }
            section(SettingsPage.BROWSE, "Artist feeds") {
                setting("Artist Clips & Reels feed", "Shorts vertical videos instagram youtube") {
                    Text("Artist Clips & Reels feed", Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.titleSmall, color = LocalGlass.current.ink)
                    Text(
                        "Opt-in vertical feed of Reels & Shorts from artists you listen to",
                        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalGlass.current.inkDim,
                    )
                    val clipModes = org.ytm.app.core.ClipsFeedMode.entries
                    PillSegmentedControl(
                        clipModes.map { it.label },
                        clipModes.indexOf(settings.clipsFeedMode).coerceAtLeast(0),
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    ) { change { music.settings.clipsFeedMode(clipModes[it]) } }
                }
            }
            section(SettingsPage.LYRICS, "Widgets & shortcuts") {
                action(
                    "Widget Studio",
                    "Choose a widget for your home screen",
                ) { widgetStudioOpen = true }
                action(
                    "Add Quick Settings tile",
                    "Play or pause from the notification shade",
                ) { requestQuickSettingsTile(context) { message = it } }
            }
            section(SettingsPage.APPEARANCE, "Screen timeout") {
                toggle(
                    "Keep screen on",
                    settings.keepScreenOn,
                    subtitle = if (settings.keepScreenOn) "While a song is playing (turns off when paused)" else "Use your phone’s screen timeout",
                    keywords = if (settings.keepScreenOn) null else "Idle timeout",
                ) { change { music.settings.keepScreenOn(it) } }
                if (settings.keepScreenOn) {
                    action("Idle timeout", screenTimeoutLabel(settings.screenTimeoutMinutes)) {
                        choosingScreenTimeout = true
                    }
                }
            }
            section(SettingsPage.PLAYBACK, "Playback & queue") {
                toggle("Autoplay", settings.autoplay, subtitle = "Play similar songs when the queue ends") {
                    change { music.settings.autoplay(it) }
                }
                toggle("Smart shuffle", settings.smartShuffle, subtitle = "Avoid back-to-back songs by the same artist") {
                    change { music.settings.smartShuffle(it) }
                }
                toggle("Skip silence", settings.skipSilence, subtitle = "Trim quiet gaps, handy for podcasts") {
                    change { music.settings.skipSilence(it) }
                }
                toggle("Skip SponsorBlock segments", settings.sponsorBlock) { change { music.settings.sponsorBlock(it) } }
            }
            section(SettingsPage.PLAYBACK, "Transitions") {
                setting("Crossfade", "Blend songs DJ-style Smart automix") {
                    Text("Crossfade", Modifier.padding(start = 16.dp, top = 14.dp),
                        style = MaterialTheme.typography.titleSmall, color = LocalGlass.current.ink)
                    Text("Blend songs together. Off in a Jam.",
                        Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp),
                        style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.inkDim)
                    PillSegmentedControl(org.ytm.app.core.CROSSFADE_CHOICES.map { if (it == 0) "Off" else "${it}s" },
                        org.ytm.app.core.CROSSFADE_CHOICES.indexOf(settings.crossfadeSeconds).coerceAtLeast(0),
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                        change { music.settings.crossfade(org.ytm.app.core.CROSSFADE_CHOICES[it]) }
                    }
                }
                if (settings.crossfadeSeconds > 0) {
                    toggle("Smart automix", settings.smartAutomix, subtitle = "Start the blend during quiet outros") {
                        change { music.settings.smartAutomix(it) }
                    }
                }
            }
            section(SettingsPage.PLAYBACK, "Skip buttons") {
                val labels = SKIP_CHOICES.map { "${it}s" }
                setting("Skip back", "Rewind") {
                    Text("Skip back", Modifier.padding(start = 16.dp, top = 14.dp, bottom = 8.dp),
                        style = MaterialTheme.typography.titleSmall, color = LocalGlass.current.ink)
                    PillSegmentedControl(labels, SKIP_CHOICES.indexOf(settings.skipBackSeconds).coerceAtLeast(0),
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) { change { music.settings.skipBack(SKIP_CHOICES[it]) } }
                }
                setting("Skip forward", "Fast forward") {
                    Text("Skip forward", Modifier.padding(start = 16.dp, top = 10.dp, bottom = 8.dp),
                        style = MaterialTheme.typography.titleSmall, color = LocalGlass.current.ink)
                    PillSegmentedControl(labels, SKIP_CHOICES.indexOf(settings.skipForwardSeconds).coerceAtLeast(0),
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) { change { music.settings.skipForward(SKIP_CHOICES[it]) } }
                }
            }
            section(SettingsPage.PLAYBACK, "Gestures") {
                toggle("Playback haptics", settings.playbackHaptics, subtitle = "Vibrate on play, skip and like") {
                    change { music.settings.playbackHaptics(it) }
                }
                toggle("Tap the playing song to pause", settings.tapToToggle,
                    subtitle = "Tap again to resume instead of restarting") {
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
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                        change { music.settings.holdToLikeSeconds(HOLD_TO_LIKE_SECONDS[it]) }
                    }
                }
            }
            val snoozes = settings.snoozed.active()
            if (snoozes.isNotEmpty()) section(SettingsPage.BROWSE, "Snoozed") {
                setting("Snoozed", snoozes.joinToString(" ") { it.label }) {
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
            }
            section(SettingsPage.AUDIO, "Streaming quality") {
                toggle("High quality on Wi-Fi", settings.quality == StreamQuality.HIGH) { change { music.settings.quality(it) } }
                toggle("High quality on mobile data", settings.mobileQuality == StreamQuality.HIGH,
                    subtitle = "Uses more data; standard is lighter on your plan") { change { music.settings.mobileQuality(it) } }
            }
            section(SettingsPage.ACCOUNT, "History") {
                toggle(
                    "YouTube watch history",
                    settings.youtubeHistory,
                    subtitle = "Sends songs you play to your signed-in YouTube account. Turn it on to help YouTube Music personalize recommendations. Off by default.",
                ) { change { music.settings.youtubeHistory(it) } }
            }
            section(SettingsPage.AUDIO, "Audio & DSP") {
                toggle(
                    "Loudness normalization (LUFS)",
                    settings.normalize,
                    subtitle = "ReplayGain + real-time ITU-R BS.1770 LUFS leveling so shuffle never jumps between quiet and loud songs",
                    keywords = "Volume normalization ReplayGain LUFS loudness",
                ) { change { music.settings.normalize(it) } }
                if (settings.normalize) {
                    setting("Target loudness", "LUFS ReplayGain -18 -16 -14 -11") {
                        val labels = org.ytm.app.core.LOUDNESS_TARGET_CHOICES.map { "$it LUFS" }
                        Text("Target loudness", Modifier.padding(start = 16.dp, top = 10.dp),
                            style = MaterialTheme.typography.titleSmall, color = LocalGlass.current.ink)
                        Text("-14 LUFS matches streaming standards · -18 preserves dynamic range · -11 is punchier for cars",
                            Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp),
                            style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.inkDim)
                        PillSegmentedControl(
                            labels,
                            org.ytm.app.core.LOUDNESS_TARGET_CHOICES.indexOf(settings.loudnessTargetLufs).coerceAtLeast(0),
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                        ) { idx ->
                            change { music.settings.loudnessTargetLufs(org.ytm.app.core.LOUDNESS_TARGET_CHOICES[idx]) }
                        }
                    }
                }
                toggle(
                    "Play alongside other audio",
                    settings.playAlongside,
                    subtitle = "Keep playing when other apps make sound instead of pausing for audio focus. Still pauses when headphones unplug.",
                ) { change { music.settings.playAlongside(it) } }
                toggle(
                    "Mono audio",
                    settings.monoAudio,
                    subtitle = "Combine left and right channels into one signal (handy with a single earbud)",
                ) { change { music.settings.monoAudio(it) } }
                toggle(
                    "Peak limiter",
                    settings.peakLimiter,
                    subtitle = "Softly caps loud peaks after the equalizer to prevent distortion",
                ) { change { music.settings.peakLimiter(it) } }
                setting("Channel balance", "Left right stereo balance") {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        org.ytm.app.core.GlassSlider(
                            label = "Channel balance",
                            value = settings.channelBalance,
                            valueRange = -1f..1f,
                            valueLabel = { b ->
                                when {
                                    b < -0.05f -> "Left ${(-b * 100).toInt()}%"
                                    b > 0.05f -> "Right ${(b * 100).toInt()}%"
                                    else -> "Center"
                                }
                            },
                            onValueChangeFinished = { raw ->
                                val snapped = if (kotlin.math.abs(raw) < 0.06f) 0f else raw
                                change { music.settings.channelBalance(snapped) }
                            },
                        )
                    }
                }
            }
            section(SettingsPage.CONNECT, "Bluetooth, car & remote") {
                toggle(
                    "Bluetooth auto-play",
                    settings.bluetoothAutoPlay,
                    subtitle = "Automatically resume playback when Bluetooth earbuds or car audio connect",
                ) { change { music.settings.bluetoothAutoPlay(it) } }
                toggle(
                    "Auto-open Driving Mode on Bluetooth",
                    settings.carModeAutoBluetooth,
                    subtitle = "Launch full-screen oversized Driving Mode controls when Bluetooth audio connects",
                ) { change { music.settings.carModeAutoBluetooth(it) } }
                toggle(
                    "Wi-Fi Web Remote",
                    settings.wifiRemoteEnabled,
                    subtitle = if (settings.wifiRemoteEnabled && remoteUrl != null) {
                        "Use only on trusted Wi-Fi. The link gives access to playback and volume."
                    } else if (settings.wifiRemoteEnabled) {
                        "Waiting for a local address. Reconnect to Wi-Fi and toggle the remote again."
                    } else {
                        "Control playback and queue from a laptop or tablet browser on the same Wi-Fi"
                    },
                ) { change { music.settings.wifiRemoteEnabled(it) } }
                if (settings.wifiRemoteEnabled && remoteUrl != null) {
                    action(
                        "Show QR code & token",
                        "Scan from another device on the same Wi-Fi",
                    ) { wifiQrOpen = true }
                    action("Copy Wi-Fi Remote link", "Only share with people you trust") {
                        val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("Tarane Remote", remoteUrl))
                        message = "Remote link copied"
                    }
                }
            }
            section(SettingsPage.LYRICS, "Live lyrics") {
                setting("Live lyrics", "Floating island display over other apps") { LiveLyricsSetting(music, settings.liveLyrics) }
                action(
                    "Lock screen lyrics wallpaper",
                    "Set Tarane's frosted-glass live lyrics as your lock screen wallpaper",
                ) { launchLockWallpaper() }
                action(
                    "Default wallpaper (when paused)",
                    if (hasIdleWallpaper) "Custom photo set · shown automatically when music stops or pauses (tap to change)"
                    else "Pick your normal lock-screen photo so the wallpaper reverts when music isn't playing",
                ) {
                    pickIdleWallpaper.launch(
                        androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                }
                if (hasIdleWallpaper) {
                    action(
                        "Clear default wallpaper photo",
                        "Revert to minimal dark idle backdrop when music is paused",
                    ) {
                        org.ytm.app.playback.LockWallpaperDefaults.clear(context)
                        message = "Cleared default lock-screen wallpaper photo."
                    }
                }
                toggle(
                    "Lock screen player overlay",
                    settings.lockScreenPlayer,
                    subtitle = "Show an interactive frosted-glass player with live lyrics over your lock screen (requires overlay access)",
                ) { enabled ->
                    if (enabled && !android.provider.Settings.canDrawOverlays(context)) {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}"),
                                ),
                            )
                        }
                        message = "Grant 'Display over other apps' permission, then toggle Lock screen player overlay on."
                    } else {
                        change { music.settings.lockScreenPlayer(enabled) }
                    }
                }
            }
            section(SettingsPage.BROWSE, "Artist profiles") {
                toggle(
                    "Artist socials & official links",
                    settings.artistSocials,
                    subtitle = "Show official Instagram, X, and website links on Artist pages (via Wikidata · no login)",
                ) { change { music.settings.artistSocials(it) } }
                toggle(
                    "Live Instagram posts on Artist pages",
                    settings.artistInstagramPosts,
                    subtitle = when {
                        igConnected -> "Signed in on-device · shows latest artist posts & Reels"
                        settings.instagramBridgeUrl.isNotBlank() -> "Connected via custom bridge · ${settings.instagramBridgeUrl}"
                        else -> "Sign in to Instagram in-app (or connect a bridge) to show live posts"
                    },
                ) { enabled ->
                    if (enabled && !igConnected && settings.instagramBridgeUrl.isBlank()) {
                        instaBridgeOpen = true
                    } else {
                        change { music.settings.artistInstagramPosts(enabled) }
                    }
                }
                action(
                    "Instagram account & bridge",
                    when {
                        igConnected -> "Signed in on-device · tap to manage or disconnect"
                        settings.instagramBridgeUrl.isNotBlank() -> "Custom bridge · ${settings.instagramBridgeUrl}"
                        else -> "1-tap in-app Instagram sign-in · zero external server needed"
                    },
                ) { instaBridgeOpen = true }
            }
            section(SettingsPage.STORAGE, "Song cache") {
                setting("Keep played songs", "Clear song cache offline storage") { SongCacheSetting(music, settings.songCacheMb) }
            }
            section(SettingsPage.STORAGE, "Downloads") {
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
            add(SettingsSection(SettingsPage.STORAGE, "Backup & restore", "Settings backup export import zip json history bookmarks covers EQ DSP") { SettingsBackup(music) })
            if (hiddenHome.isNotEmpty()) section(SettingsPage.BROWSE, "Hidden Home sections") {
                hiddenHome.sorted().forEach { section ->
                    action(section, "Show on Home") { music.homeLayout.restore(section) }
                }
            }
            if (openHelp != null && settings.aiHelp) {
                section(SettingsPage.AI, "Help") {
                    action(aiHelpText("title"), aiHelpText("disclaimer"), action = openHelp)
                }
            }
            add(SettingsSection(SettingsPage.AI, "AI · Beta", aiKeywords) { AiSettings(music, settings) })
            section(SettingsPage.ACCOUNT, "Scrobbling") {
                setting("Enable scrobbling", "Last.fm ListenBrainz sign in token") { ScrobbleSettings(music, settings) }
            }
            section(SettingsPage.ACCOUNT, "Discord") {
                toggle(
                    "Discord Rich Presence",
                    settings.discordRpc,
                    subtitle = if (music.getDiscordToken() != null) "Shows your live playing track on Discord" else "Save a Discord token below to broadcast live playback",
                ) { enabled ->
                    if (enabled && music.getDiscordToken() == null) {
                        discordTokenOpen = true
                    } else {
                        change { music.settings.discordRpc(enabled) }
                    }
                }
                action(
                    "Discord token",
                    if (music.getDiscordToken() != null) "Saved in encrypted keystore · tap to update or clear" else "Not set · tap to configure",
                ) { discordTokenOpen = true }
            }
            section(SettingsPage.CONNECT, "Network & proxy") {
                setting("Proxy", "HTTP SOCKS5 network route") {
                    ProxySettingsBlock(music, settings) { message = it }
                }
            }
            section(SettingsPage.STORAGE, "Storage") {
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
            section(SettingsPage.ABOUT, "About") {
                action("Tarane ${BuildConfig.VERSION_NAME}", "By Manish · GPL-3.0-only") { openLink(TARANE_WEBSITE) }
                setting("Build verification", "Version signing certificate unofficial build official release") {
                    val fingerprint = remember(context) { context.signingCertificateSha256() }
                    val provenance = remember(context) { context.buildProvenance() }
                    SettingAction("Build verification", provenance.summary(fingerprint)) {
                        openLink("https://github.com/manish0467/tarane/blob/main/CODE_SIGNING.md")
                    }
                }
                action("Website") { openLink(TARANE_WEBSITE) }
                action("Share app") { share(context, "Tarane", TARANE_WEBSITE) }
            }
            section(SettingsPage.ABOUT, "Feedback & requests") {
                action("Replay welcome tour", "Set up appearance, audio and widgets") {
                    change { music.settings.onboardingSeen(false); close() }
                }
                action(
                    "Suggest a feature or report a bug",
                    "Share ideas, request improvements, or report an issue",
                ) {
                    feedbackPrefill = null
                    feedbackOpen = true
                }
                action(
                    "Local crash logs",
                    if (crashLogCount == 0) "No crashes recorded on this phone"
                    else "$crashLogCount local crash log${if (crashLogCount == 1) "" else "s"} · tap to view & copy sanitized trace",
                ) { crashLogsOpen = true }
            }
            if (BuildConfig.SELF_UPDATE) {
                section(SettingsPage.ABOUT, "Updates") {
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
            }
            section(SettingsPage.ABOUT, "Privacy & licences") {
                action("Privacy policy", "Playback automatically contributes to the website listener count using a temporary random ID.") {
                    openLink("${TARANE_WEBSITE}privacy/")
                }
                action("Licences", "Tarane, Inter and third-party components") { licences = true }
                action("Third-party notices", "Components, sources and licence details") {
                    openLink("https://github.com/manish0467/tarane/blob/main/THIRD_PARTY.md")
                }
            }
        }
    }
    val directory = page == null && terms.isEmpty()
    val visibleSections = when {
        terms.isNotEmpty() -> sections.mapNotNull { it.matching(terms) }
        page != null -> sections.filter { it.page == page }
        else -> emptyList()
    }
    val chrome = org.ytm.app.core.LocalChromePadding.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); message = null }
    }
    Column(Modifier.fillMaxSize().padding(top = chrome.calculateTopPadding())) {
        Row(
            Modifier.fillMaxWidth().padding(start = Dimens.gap, end = Dimens.gutter, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = ::back)
            Text(page?.label ?: "Settings", style = MaterialTheme.typography.headlineMedium, color = LocalGlass.current.ink)
        }
        if (page == null) SettingsSearchField(query) { query = it }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(if (directory) directoryScroll else contentScroll)
                    .padding(bottom = chrome.calculateBottomPadding() + 24.dp),
            ) {
                if (directory) SettingsDirectory {
                    focus.clearFocus()
                    query = ""
                    page = it
                }
                visibleSections.forEach { section ->
                    key(section.title) {
                        if (section.grouped) SettingsGroup(section.title) {
                            section.rows.forEach { row -> key(row.title) { row.content() } }
                        } else {
                            section.rows.forEach { it.content() }
                        }
                    }
                }
                if (!directory && settings == null) LoadingRow()
                else if (!directory && visibleSections.isEmpty()) org.ytm.app.core.MessageRow("No settings match your search.")
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = chrome.calculateBottomPadding()))
        }
    }
    if (settings?.keepScreenOn == true && choosingScreenTimeout) {
        ScreenTimeoutPicker(settings.screenTimeoutMinutes, dismiss = { choosingScreenTimeout = false }) { minutes ->
            choosingScreenTimeout = false
            change { music.settings.screenTimeoutMinutes(minutes) }
        }
    }
    if (widgetStudioOpen) {
        WidgetStudioSheet(
            onMessage = { message = it },
            onDismiss = { widgetStudioOpen = false },
        )
    }
    if (wifiQrOpen && remoteUrl != null) {
        WifiRemoteQrSheet(
            url = remoteUrl!!,
            onCopied = { message = it },
            onDismiss = { wifiQrOpen = false },
        )
    }
    if (instaBridgeOpen) {
        var showAdvancedBridge by remember(instaBridgeOpen) { mutableStateOf(settings?.instagramBridgeUrl?.isNotBlank() == true) }
        var urlInput by remember(instaBridgeOpen) { mutableStateOf(settings?.instagramBridgeUrl.orEmpty()) }
        var tokenInput by remember(instaBridgeOpen) { mutableStateOf(music.getInstagramBridgeToken().orEmpty()) }
        var testing by remember(instaBridgeOpen) { mutableStateOf(false) }
        var statusNote by remember(instaBridgeOpen) { mutableStateOf<String?>(null) }
        org.ytm.app.core.TaraneSheet(
            title = "Artist Instagram posts",
            subtitle = "Sign in once on this phone for live posts & Reels on Artist pages. Your session stays encrypted in Android Keystore.",
            onDismiss = { instaBridgeOpen = false },
        ) {
            if (igConnected) {
                Text(
                    "Signed in to Instagram on this phone.",
                    style = MaterialTheme.typography.titleSmall,
                    color = LocalGlass.current.glow,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    org.ytm.app.core.GlassButton("Disconnect", modifier = Modifier.weight(1f)) {
                        music.clearInstagramSession()
                        if (settings?.instagramBridgeUrl.isNullOrBlank()) {
                            change { music.settings.artistInstagramPosts(false) }
                        }
                        message = "Disconnected Instagram account."
                        instaBridgeOpen = false
                    }
                    org.ytm.app.core.GlowButton("Done", modifier = Modifier.weight(1f)) {
                        change { music.settings.artistInstagramPosts(true) }
                        instaBridgeOpen = false
                    }
                }
            } else {
                org.ytm.app.core.GlowButton(
                    text = "Sign in to Instagram",
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    igSignInLauncher.launch(
                        Intent(context, org.ytm.app.core.InstagramSignInActivity::class.java),
                    )
                }
            }
            TextButton(
                onClick = { showAdvancedBridge = !showAdvancedBridge },
                modifier = Modifier.align(Alignment.Start),
            ) {
                Text(if (showAdvancedBridge) "Hide advanced self-hosted bridge" else "Advanced: Self-hosted instagrapi bridge")
            }
            if (showAdvancedBridge) {
                org.ytm.app.core.GlassTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it.trim(); statusNote = null },
                    label = "Bridge URL",
                    placeholder = "https://insta.example.com or http://192.168.1.10:8088",
                    modifier = Modifier.fillMaxWidth(),
                )
                org.ytm.app.core.GlassTextField(
                    value = tokenInput,
                    onValueChange = { tokenInput = it.trim() },
                    label = "Bearer token (optional)",
                    placeholder = "Leave blank if bridge is open on LAN",
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                statusNote?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = LocalGlass.current.inkDim)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (settings?.instagramBridgeUrl?.isNotBlank() == true) {
                        org.ytm.app.core.GlassButton("Clear bridge", modifier = Modifier.weight(1f)) {
                            music.setInstagramBridgeToken(null)
                            music.artistInstagram.clearCache()
                            change { music.settings.instagramBridgeUrl("") }
                            message = "Custom Instagram bridge cleared."
                            instaBridgeOpen = false
                        }
                    } else {
                        org.ytm.app.core.GlassButton("Cancel", modifier = Modifier.weight(1f)) {
                            instaBridgeOpen = false
                        }
                    }
                    org.ytm.app.core.GlowButton(
                        text = if (testing) "Testing…" else "Test & Save",
                        enabled = !testing && org.ytm.app.core.buildInstagramBridgeHealthUrl(urlInput) != null,
                        modifier = Modifier.weight(1.2f),
                    ) {
                        scope.launch {
                            testing = true
                            val ok = music.artistInstagram.checkHealth(urlInput, tokenInput.takeIf { it.isNotBlank() })
                            testing = false
                            music.setInstagramBridgeToken(tokenInput.takeIf { it.isNotBlank() })
                            music.artistInstagram.clearCache()
                            music.settings.instagramBridgeUrl(urlInput)
                            music.settings.artistInstagramPosts(true)
                            if (ok) {
                                message = "Custom Instagram bridge connected."
                                instaBridgeOpen = false
                            } else {
                                statusNote = "Saved URL, but /health didn't respond yet. Check that your instagrapi server is running."
                            }
                        }
                    }
                }
            }
        }
    }
    if (discordTokenOpen) {
        var tokenInput by remember { mutableStateOf("") }
        val hasSaved = remember(discordTokenOpen) { music.getDiscordToken() != null }
        org.ytm.app.core.TaraneSheet(
            title = "Discord Rich Presence",
            subtitle = "Stored encrypted in Android Keystore · never exported in backups",
            onDismiss = { discordTokenOpen = false },
        ) {
            org.ytm.app.core.GlassTextField(
                value = tokenInput,
                onValueChange = { tokenInput = it.trim() },
                label = "Discord token",
                placeholder = "Paste token here…",
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hasSaved) {
                    org.ytm.app.core.GlassButton("Remove", modifier = Modifier.weight(1f)) {
                        music.setDiscordToken(null)
                        change { music.settings.discordRpc(false) }
                        message = "Discord token removed."
                        discordTokenOpen = false
                    }
                } else {
                    org.ytm.app.core.GlassButton("Cancel", modifier = Modifier.weight(1f)) {
                        discordTokenOpen = false
                    }
                }
                org.ytm.app.core.GlowButton("Save", enabled = tokenInput.isNotBlank(), modifier = Modifier.weight(1.2f)) {
                    music.setDiscordToken(tokenInput)
                    change { music.settings.discordRpc(true) }
                    message = "Discord Rich Presence enabled."
                    discordTokenOpen = false
                }
            }
        }
    }
    if (feedbackOpen) {
        val prefill = feedbackPrefill
        FeedbackRequestDialog(
            websiteUrl = TARANE_WEBSITE,
            initialKind = prefill?.first ?: FeedbackKind.FEATURE,
            initialSubject = prefill?.second.orEmpty(),
            initialDetails = prefill?.third.orEmpty(),
            onMessage = { message = it },
            onDismiss = {
                feedbackOpen = false
                feedbackPrefill = null
            },
        )
    }
    if (crashLogsOpen) {
        CrashLogViewerSheet(
            onAttachToBugReport = { subject, details ->
                crashLogsOpen = false
                feedbackPrefill = Triple(FeedbackKind.BUG, subject, details)
                feedbackOpen = true
            },
            onMessage = { message = it },
            onDismiss = { crashLogsOpen = false },
        )
    }
    if (licences) {
        val text = remember { runCatching { context.assets.open("licenses/Inter-OFL.txt").bufferedReader().readText() }.getOrDefault("") }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { licences = false },
            title = { Text("Licences") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("Tarane is free software under the GNU General Public License v3.0. " +
                        "It is built on ytm-rs by grapedjuice (GPL-3.0). " +
                        "Parts of the player's design follow BitChord (GPL-3.0).\n\nInter", style = MaterialTheme.typography.bodyMedium)
                    Text(text, style = MaterialTheme.typography.bodySmall)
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
    val glass = LocalGlass.current
    org.ytm.app.core.TaraneSheet(
        title = "Idle timeout",
        subtitle = "After this much time without interaction, your phone’s screen timeout takes over",
        onDismiss = dismiss,
    ) {
        org.ytm.app.core.StyledCard(Modifier.fillMaxWidth()) {
            Column(Modifier.selectableGroup()) {
                SCREEN_TIMEOUT_CHOICES.forEach { minutes ->
                    val selected = minutes == selectedMinutes
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected, role = Role.RadioButton) { select(minutes) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Text(screenTimeoutLabel(minutes), color = glass.ink)
                    }
                }
            }
        }
        org.ytm.app.core.GlassButton("Cancel", modifier = Modifier.fillMaxWidth(), onClick = dismiss)
    }
}

/** A titled glass card holding related settings, with a tinted section icon badge. */
@Composable
internal fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    val (icon, tint) = settingsSectionVisual(title)
    Row(
        Modifier.padding(start = Dimens.gutter + 2.dp, top = 22.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(22.dp)
                .background(tint.copy(alpha = 0.20f), androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(13.dp), tint = tint)
        }
        Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, color = LocalGlass.current.inkDim)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.gutter)
            .glassFill(Shapes.card)
            .padding(vertical = 4.dp),
        content = content,
    )
}

@Composable
internal fun SettingSwitch(title: String, checked: Boolean, enabled: Boolean = true, subtitle: String? = null, change: (Boolean) -> Unit) {
    val glass = LocalGlass.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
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
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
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
