package org.ytm.app

import android.content.Intent
import android.net.Uri
import uniffi.ytm_ffi.jamCode
import android.Manifest
import android.os.Build
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import org.ytm.app.core.DownloadStatus
import org.ytm.app.core.LocalDownloadedSongs
import org.ytm.app.core.LocalPlayableOffline
import org.ytm.app.core.LocalDownloadNotificationPermission
import android.os.Bundle
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import org.ytm.app.core.Motion
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import org.ytm.app.core.glassSurface
import org.ytm.app.core.pressable
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import org.ytm.app.core.LocalChromePadding
import org.ytm.app.core.LocalOpenTarget
import org.ytm.app.core.LocalAboutSong
import org.ytm.app.core.LocalOpenReel
import kotlinx.coroutines.flow.first
import uniffi.ytm_ffi.Track
import org.ytm.app.core.LocalHazeState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import org.ytm.app.core.FeedbackController
import org.ytm.app.core.FeedbackMessage
import org.ytm.app.core.LocalFeedback
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.LocalSelectionChrome
import org.ytm.app.core.SelectionChromeController
import org.ytm.app.core.LocalTabReselect
import org.ytm.app.core.Shapes
import androidx.compose.foundation.isSystemInDarkTheme
import org.ytm.app.core.ThemeMode
import org.ytm.app.core.rememberArtColors
import org.ytm.app.core.LocalNowPlayingId
import org.ytm.app.core.LocalNowPlayingActive
import org.ytm.app.core.LocalSongActions
import org.ytm.app.core.LocalHideExplicit
import org.ytm.app.core.LocalHoldToLikeMillis
import org.ytm.app.core.LocalTapToToggle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import org.ytm.app.account.AccountButton
import org.ytm.app.account.SignInOffer
import org.ytm.app.collection.CollectionKind
import org.ytm.app.collection.CollectionScreen
import org.ytm.app.collection.LibraryScreen
import org.ytm.app.collection.TrackList
import org.ytm.app.collection.TrackListScreen
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.YtmApplication
import org.ytm.app.home.HomeScreen
import org.ytm.app.search.SearchScreen
import org.ytm.app.search.BrowseScreen
import org.ytm.app.search.BrowseDestination
import uniffi.ytm_ffi.Target

class MainActivity : ComponentActivity() {
    private var invitation by mutableStateOf<String?>(null)
    private var screenTimeoutMinutes: Int? = null
    private var playbackActive: Boolean = false
    private var screenTimeoutJob: Job? = null

    /** A launcher shortcut's destination URI (ytm-app://search, library, downloads, playlist/<id>), until handled. */
    private var shortcut by mutableStateOf<Uri?>(null)

    /** Songs another app asked for with a tarane://play or tarane://queue link, until they are being played. */
    private var songRequest by mutableStateOf<SongRequest?>(null)

    /** Universal music deep link (Spotify or YouTube Music URL from VIEW or Share Sheet). */
    private var musicDeepLink by mutableStateOf<MusicDeepLink?>(null)

    private fun readInvitation(intent: Intent?) {
        val smartId = intent?.getStringExtra(org.ytm.app.playback.EXTRA_OPEN_SMART_PLAYLIST)?.takeIf { it.isNotBlank() }
        if (smartId != null) {
            shortcut = Uri.parse("ytm-app://smart-playlist/$smartId")
            return
        }
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            parseMusicLink(shared)?.let {
                musicDeepLink = it
                return
            }
            jamCode(shared)?.let { invitation = it }
            return
        }
        if (intent?.action != Intent.ACTION_VIEW) return
        val songs = intent.dataString?.let(SongLink::parse)
        val universal = intent.dataString?.let(::parseMusicLink)
        when {
            intent.data?.scheme == "ytm-app" -> shortcut = intent.data
            songs != null -> songRequest = songs
            universal != null -> musicDeepLink = universal
            else -> invitation = intent.dataString?.let(::jamCode)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readInvitation(intent)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        if (playbackActive && (screenTimeoutMinutes ?: 0) > 0) updateScreenTimeout()
    }

    private fun updateScreenTimeout() {
        screenTimeoutJob?.cancel()
        screenTimeoutJob = null
        val minutes = screenTimeoutMinutes
        if (minutes == null || !playbackActive) {
            window.clearFlags(FLAG_KEEP_SCREEN_ON)
            return
        }
        window.addFlags(FLAG_KEEP_SCREEN_ON)
        if (minutes > 0) {
            screenTimeoutJob = lifecycleScope.launch {
                delay(minutes * 60_000L)
                window.clearFlags(FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) readInvitation(intent)
        val music = (application as YtmApplication).music
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    music.settings.values.filterNotNull()
                        .map { preferences -> preferences.screenTimeoutMinutes.takeIf { preferences.keepScreenOn } }
                        .distinctUntilChanged()
                        .collect { minutes ->
                            screenTimeoutMinutes = minutes
                            updateScreenTimeout()
                        }
                } finally {
                    screenTimeoutMinutes = null
                    updateScreenTimeout()
                }
            }
        }
        setContent {
            val model: PlayerModel = viewModel()
            val state by model.state.collectAsStateWithLifecycle()
            LaunchedEffect(state.playing) {
                playbackActive = state.playing
                updateScreenTimeout()
            }
            val dismissed by model.dismissed.collectAsStateWithLifecycle()
            // Once the mini player is swiped away the app looks as it does with nothing playing:
            // no highlighted song in the lists, no colours from its cover.
            val current = state.current?.takeUnless { dismissed }
            val preferences by music.settings.values.collectAsStateWithLifecycle()
            val mode = preferences?.theme ?: ThemeMode.DARK
            val dark = mode == ThemeMode.DARK || (mode == ThemeMode.SYSTEM && isSystemInDarkTheme())
            LaunchedEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                val bars = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            val cover = rememberArtColors(current?.mediaMetadata?.artworkUri)
            val uiStyle = preferences?.uiStyle ?: org.ytm.app.core.UiStyle.MODERN
            val amoled = preferences?.amoledBlack == true
            val accentPreset = preferences?.accentPreset ?: org.ytm.app.core.AccentPreset.TARANE
            YtmTheme(
                colors = cover.takeIf { preferences?.coverColors != false },
                mode = mode,
                reduceMotion = preferences?.reduceMotion == true,
                uiStyle = uiStyle,
                amoledBlack = amoled,
                accentPreset = accentPreset,
            ) {
                CompositionLocalProvider(
                    LocalNowPlayingId provides current?.mediaId?.substringBefore('/'),
                    LocalNowPlayingActive provides (state.playing && !dismissed),
                ) {
                    val model: PlayerModel = viewModel()
                    LaunchedEffect(songRequest) {
                        songRequest?.let { model.playRequested(it); songRequest = null }
                    }
                    App(
                        music = music,
                        invitation = invitation,
                        shortcut = shortcut,
                        musicDeepLink = musicDeepLink,
                        shortcutTaken = { shortcut = null },
                        deepLinkTaken = { musicDeepLink = null },
                    ) { invitation = null }
                }
            }
        }
    }
}

private enum class Tab(val route: String, val title: String) {
    HOME("home", "Home"),
    SEARCH("search", "Search"),
    CLIPS("clips", "Clips"),
    LIBRARY("library", "Library"),
    DOWNLOADS("downloads", "Downloads"),
    AI("ai-mix", "AI"),
}

@Composable
private fun App(
    music: MusicRepository,
    invitation: String?,
    shortcut: Uri?,
    musicDeepLink: MusicDeepLink?,
    shortcutTaken: () -> Unit,
    deepLinkTaken: () -> Unit,
    consumed: () -> Unit,
) {
    val model: PlayerModel = viewModel()
    val jamSheet by model.jamSheet.collectAsStateWithLifecycle()
    val feedback = remember { FeedbackController() }
    val tabReselect = remember { MutableSharedFlow<String>(extraBufferCapacity = 1) }
    val pins by music.homeLayout.pins.collectAsStateWithLifecycle()
    val appContext = LocalContext.current
    LaunchedEffect(pins) { withContext(Dispatchers.IO) { AppShortcuts.sync(appContext, pins) } }
    LaunchedEffect(invitation) {
        invitation?.let { model.showJam(it); consumed() }
    }
    CompositionLocalProvider(LocalFeedback provides feedback) {
        jamSheet?.let { JamSheet(model, it) }
    }
    // Opening Tarane, or coming back to it, looks for an update when the last answer is a few hours old.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { org.ytm.app.update.Updater.checkIfDue(appContext) }
    val nav = rememberNavController()
    var aboutSong by remember { mutableStateOf<Track?>(null) }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val inSettings = route == "settings"
    // The tab whose stack the page on screen belongs to: the last tab root under it, so a
    // playlist or Settings opened from Home still lights Home.
    var selected by rememberSaveable { mutableStateOf(Tab.HOME.route) }
    // Each page remembers the tab it was opened in, so going back to it lights that tab again.
    val tabOf = rememberSaveable { HashMap<String, String>() }
    LaunchedEffect(entry) {
        val now = entry ?: return@LaunchedEffect
        val tab = now.destination.route?.takeIf { r -> Tab.entries.any { it.route == r } }
            ?: tabOf[now.id] ?: selected
        tabOf[now.id] = tab
        selected = tab
    }

    fun detail(kind: CollectionKind, id: String) {
        nav.navigate("collection/${kind.name}/${Uri.encode(id)}")
    }

    fun switchTab(tabRoute: String, reselectIfActive: Boolean = false) {
        val startId = nav.graph.findStartDestination().id
        when {
            // Tapping the active root tab scrolls to top (or focuses Search on second tap).
            route == tabRoute -> if (reselectIfActive) tabReselect.tryEmit(tabRoute)
            // The tab you're in: back to its first page (Home from a playlist or Settings).
            tabRoute == selected -> {
                if (!nav.popBackStack(tabRoute, inclusive = false)) {
                    nav.navigate(tabRoute) {
                        popUpTo(startId) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            }
            // Start destination: save the leaving tab's stack and return directly to Home without recreating it.
            tabRoute == Tab.HOME.route -> {
                val popped = nav.popBackStack(startId, inclusive = false, saveState = true)
                if (!popped && nav.currentDestination?.route != Tab.HOME.route) {
                    nav.navigate(Tab.HOME.route) {
                        popUpTo(startId) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            }
            // Another tab: save the current tab's stack and restore where you left off.
            else -> nav.navigate(tabRoute) {
                popUpTo(startId) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    fun openShortcutTab(tabRoute: String) {
        val startId = nav.graph.findStartDestination().id
        if (tabRoute == Tab.HOME.route) {
            val popped = nav.popBackStack(startId, inclusive = false, saveState = false)
            if (!popped && nav.currentDestination?.route != Tab.HOME.route) {
                nav.navigate(Tab.HOME.route) {
                    popUpTo(startId) { inclusive = true }
                    launchSingleTop = true
                }
            }
        } else {
            nav.navigate(tabRoute) {
                popUpTo(startId) { saveState = false }
                launchSingleTop = true
                restoreState = false
            }
        }
    }

    var pasteLinkOpen by remember { mutableStateOf(false) }
    val appScope = rememberCoroutineScope()

    fun handleDeepLink(link: MusicDeepLink) {
        when (link) {
            is MusicDeepLink.Track -> {
                feedback.show("Opening ${link.label}…")
                appScope.launch {
                    val hint = withContext(Dispatchers.IO) { resolveTrackHint(link) }
                    val resolved = if (link.isSpotify && hint != null) {
                        val query = listOfNotNull(hint.title, hint.artist).joinToString(" ").trim()
                        val matched = runCatching {
                            val hits = withContext(Dispatchers.IO) {
                                music.client().search(query, uniffi.ytm_ffi.SearchScope.EVERYWHERE).tracks
                            }
                            SongLink.best(
                                hits,
                                WantedSong(query = query, title = hint.title, artist = hint.artist),
                                { it.title },
                                { hit -> hit.artists.map { it.name } },
                            )
                        }.getOrNull()
                        matched ?: uniffi.ytm_ffi.Track(
                            id = link.id,
                            title = hint.title,
                            artists = listOfNotNull(hint.artist?.let { uniffi.ytm_ffi.Link(it, null) }),
                            album = null,
                            duration = null,
                            thumbs = listOfNotNull(hint.thumbnailUrl?.let { uniffi.ytm_ffi.Thumb(it, 0u, 0u) }),
                            trackNr = null,
                            plays = null,
                            musicVideo = false,
                            video = false,
                            explicit = false,
                            standsFor = null,
                        )
                    } else {
                        val thumbUrl = hint?.thumbnailUrl
                            ?: if (!link.isSpotify) "https://i.ytimg.com/vi/${link.id}/hqdefault.jpg" else null
                        uniffi.ytm_ffi.Track(
                            id = link.id,
                            title = hint?.title ?: if (link.isSpotify) "Spotify track" else "YouTube Music track",
                            artists = listOfNotNull(hint?.artist?.let { uniffi.ytm_ffi.Link(it, null) }),
                            album = null,
                            duration = null,
                            thumbs = listOfNotNull(thumbUrl?.let { uniffi.ytm_ffi.Thumb(it, 0u, 0u) }),
                            trackNr = null,
                            plays = null,
                            musicVideo = false,
                            video = false,
                            explicit = false,
                            standsFor = null,
                        )
                    }
                    model.play(listOf(resolved), 0)
                }
            }
            is MusicDeepLink.Playlist -> {
                val onSpotify = music.profiles.activeProfile().provider == org.ytm.app.core.ProfileProvider.SPOTIFY
                if (link.isSpotify && !onSpotify) {
                    nav.navigate("spotify-transfer")
                    feedback.show("Opened Spotify importer for that playlist.")
                } else {
                    detail(CollectionKind.PLAYLIST, link.id)
                }
            }
            is MusicDeepLink.Album -> detail(CollectionKind.ALBUM, link.id)
            is MusicDeepLink.Artist -> detail(CollectionKind.ARTIST, link.id)
        }
    }

    LaunchedEffect(musicDeepLink, entry != null) {
        if (entry == null) return@LaunchedEffect
        val link = musicDeepLink ?: return@LaunchedEffect
        handleDeepLink(link)
        deepLinkTaken()
    }

    LaunchedEffect(shortcut, entry != null) {
        if (entry == null) return@LaunchedEffect
        val uri = shortcut ?: return@LaunchedEffect
        when (uri.host) {
            "home" -> openShortcutTab(Tab.HOME.route)
            "search" -> openShortcutTab(Tab.SEARCH.route)
            "library" -> openShortcutTab(Tab.LIBRARY.route)
            "downloads" -> openShortcutTab(Tab.DOWNLOADS.route)
            "playlist" -> uri.pathSegments.firstOrNull()?.takeIf { it.isNotBlank() }?.let { detail(CollectionKind.PLAYLIST, it) }
            "smart-playlist" -> uri.pathSegments.firstOrNull()?.takeIf { it.isNotBlank() }?.let { nav.navigate("smart-playlist/$it") }
            "song" -> {
                val trackId = uri.pathSegments.firstOrNull()?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
                val pinned = music.homeLayout.pins.value
                    .mapNotNull { (it.target as? Target.Song)?.track }
                    .firstOrNull { it.id == trackId }
                if (pinned != null) {
                    model.play(listOf(pinned), 0)
                } else {
                    val title = uri.getQueryParameter("t").orEmpty().trim()
                    val artist = uri.getQueryParameter("a").orEmpty().trim()
                    val query = "$title $artist".trim()
                    if (query.isNotEmpty()) {
                        model.playRequested(
                            SongRequest(
                                label = null,
                                songs = listOf(WantedSong(query = query, title = title.ifEmpty { null }, artist = artist.ifEmpty { null })),
                            ),
                        )
                    }
                }
            }
            else -> return@LaunchedEffect
        }
        shortcutTaken()
    }

    val snackbars = remember { SnackbarHostState() }
    val accessibility = LocalAccessibilityManager.current
    val jamOpen = jamSheet != null
    LaunchedEffect(model, feedback, snackbars, jamOpen, accessibility) {
        if (jamOpen) return@LaunchedEffect
        merge(model.messages.map { FeedbackMessage(it) }, feedback.messages).collectLatest { msg ->
            snackbars.showFeedback(msg, accessibility)
        }
    }

    fun target(target: Target) {
        when (target) {
            is Target.Song -> model.tap(listOf(target.track), 0)
            is Target.Album -> detail(CollectionKind.ALBUM, target.id)
            is Target.Playlist -> detail(CollectionKind.PLAYLIST, target.id)
            is Target.Artist -> detail(CollectionKind.ARTIST, target.id)
        }
    }

    // Only the destinations the app really has, checked again here.
    fun openHelpDestination(id: String) {
        when (id) {
            "home" -> switchTab(Tab.HOME.route)
            "search" -> switchTab(Tab.SEARCH.route)
            "library", "saved-sessions" -> switchTab(Tab.LIBRARY.route)
            "downloads" -> switchTab(Tab.DOWNLOADS.route)
            "settings", "account" -> nav.navigate("settings")
            "replay" -> nav.navigate("replay")
            "history" -> nav.navigate("history")
            "jam" -> model.showJam()
            "smart-offline" -> nav.navigate("smart-offline")
            "on-phone" -> nav.navigate("on-phone")
            "offline-playlist" -> nav.navigate("offline-playlist")
        }
    }

    val edit by model.edit.collectAsStateWithLifecycle()
    val accountRevision by music.accountRevision.collectAsStateWithLifecycle()
    LaunchedEffect(accountRevision) { model.closePlaylistEdit() }
    val preferences by music.settings.values.collectAsStateWithLifecycle()
    val aiRoute = route in setOf(Tab.AI.route, "ai-search", "sing-search", "ask")
    LaunchedEffect(route, preferences?.aiEnabled) {
        if (aiRoute && preferences?.aiEnabled == false) nav.popBackStack()
    }
    val downloads by music.downloads.rows.collectAsStateWithLifecycle(initialValue = emptyList())
    val downloaded = remember(downloads) {
        downloads.filter { it.status == DownloadStatus.DONE }.mapTo(mutableSetOf()) { it.videoId }
    }
    val playableOffline by music.playableOffline.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val requestNotifications: () -> Unit = {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    val selectionChrome = remember { SelectionChromeController() }
    var inlineReelRequest by remember { mutableStateOf<Triple<String, String, String?>?>(null) }
    var resumeAfterReel by remember { mutableStateOf(false) }
    val clipsTabEnabled = preferences?.clipsFeedMode == org.ytm.app.core.ClipsFeedMode.TAB
    LaunchedEffect(route, clipsTabEnabled) {
        if (route == Tab.CLIPS.route && preferences?.clipsFeedMode == org.ytm.app.core.ClipsFeedMode.OFF) {
            nav.popBackStack()
        }
    }
    CompositionLocalProvider(
        LocalSongActions provides model,
        LocalFeedback provides feedback,
        LocalTabReselect provides tabReselect,
        LocalSelectionChrome provides selectionChrome,
        org.ytm.app.core.LocalHomeLayout provides music.homeLayout,
        LocalOpenTarget provides ::target,
        LocalOpenReel provides ({ url: String, title: String, directVideoUrl: String? ->
            if (model.state.value.playing) {
                resumeAfterReel = true
                model.toggle()
            } else {
                resumeAfterReel = false
            }
            inlineReelRequest = Triple(url, title, directVideoUrl)
        }),
        LocalAboutSong provides ({ track: Track ->
            aboutSong = track
            nav.navigate("about-song")
        }),
        LocalHideExplicit provides (preferences?.hideExplicit == true),
        LocalHoldToLikeMillis provides preferences?.takeIf { it.holdToLike }?.let { it.holdToLikeSeconds * 1000L },
        LocalTapToToggle provides (preferences?.tapToToggle == true),
        LocalDownloadedSongs provides downloaded,
        LocalPlayableOffline provides playableOffline,
        LocalDownloadNotificationPermission provides requestNotifications,
    ) {
        edit?.let { SongPlaylistDialog(music, it, model::closePlaylistEdit) }
        inlineReelRequest?.let { (url, title, directVideoUrl) ->
            InlineReelPlayerDialog(
                urlOrShortcode = url,
                title = title,
                directVideoUrl = directVideoUrl,
                onDismiss = {
                    inlineReelRequest = null
                    if (resumeAfterReel && !model.state.value.playing) {
                        model.toggle()
                    }
                    resumeAfterReel = false
                },
            )
        }
        val haze = rememberHazeState()
        val online by music.isOnline.collectAsStateWithLifecycle()
        val slow by music.isSlow.collectAsStateWithLifecycle()
        val density = LocalDensity.current
        var bars by remember { mutableStateOf(0.dp) }
        val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        // Now Playing is a sheet over the app, not a route, so it can follow a drag both ways.
        val sheetScope = rememberCoroutineScope()
        val sheet = remember { PlayerSheet(sheetScope) }
        val cover = remember { CoverLayer() }
        sheet.flingVelocity = with(density) { PlayerMotion.FLING_VELOCITY.dp.toPx() }
        val sheetShown by remember { derivedStateOf { sheet.open || sheet.progress > 0f } }
        val playerState by model.state.collectAsStateWithLifecycle()
        val playerDismissed by model.dismissed.collectAsStateWithLifecycle()
        val immersive = sheet.open
        val aiEnabled = preferences?.aiEnabled == true
        val tabs = remember(aiEnabled, clipsTabEnabled) {
            buildList {
                add(TabItem(Tab.HOME.route, Tab.HOME.title, Icons.Outlined.Home, Icons.Filled.Home))
                add(TabItem(Tab.SEARCH.route, Tab.SEARCH.title, Icons.Outlined.Search, Icons.Filled.Search))
                if (clipsTabEnabled) add(TabItem(Tab.CLIPS.route, Tab.CLIPS.title, Icons.Outlined.PlayCircle, Icons.Filled.PlayCircle))
                add(TabItem(Tab.LIBRARY.route, Tab.LIBRARY.title, Icons.Outlined.LibraryMusic, Icons.Filled.LibraryMusic))
                add(TabItem(Tab.DOWNLOADS.route, Tab.DOWNLOADS.title, Icons.Outlined.DownloadForOffline, Icons.Filled.DownloadForOffline))
                if (aiEnabled) add(TabItem(Tab.AI.route, Tab.AI.title, Icons.Filled.AutoAwesome, Icons.Filled.AutoAwesome))
            }
        }
        Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                .onSizeChanged { sheet.height = it.height.toFloat().coerceAtLeast(1f) },
        ) {
            CompositionLocalProvider(
                // Without a Scaffold nothing sets the page's text colour, so set it here.
                LocalContentColor provides MaterialTheme.colorScheme.onBackground,
                LocalHazeState provides haze,
                // Kept while the player is open, so the pages under it don't re-lay out as it moves.
                LocalChromePadding provides PaddingValues(top = top, bottom = bars),
            ) {
                // Not drawn at all while the player covers it.
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (sheet.progress >= 1f) 0f else 1f }.hazeSource(haze)) {
                    NavHost(nav, startDestination = Tab.HOME.route) {
                        composable(Tab.DOWNLOADS.route) {
                            DownloadsScreen(
                                music, downloads, model,
                                openSmart = { nav.navigate("smart-offline") },
                                openOnPhone = { nav.navigate("on-phone") },
                                openOffline = { nav.navigate("offline-playlist") },
                                headerAction = {
                                    org.ytm.app.core.GlassIconButton(Icons.Outlined.Settings, "Settings", size = 40.dp) {
                                        nav.navigate("settings")
                                    }
                                },
                            )
                        }
                        composable("offline-playlist") { OfflinePlaylistScreen(music, downloads, model) { nav.popBackStack() } }
                        composable("session/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                            SavedSessionScreen(music, model, requireNotNull(entry.arguments?.getString("id"))) { nav.popBackStack() }
                        }
                        composable("on-phone") { OnPhoneScreen(music, model) { nav.popBackStack() } }
                        composable("smart-offline") { SmartOfflineScreen(music, model) { nav.popBackStack() } }
                        composable("replay") { ReplayScreen(music, model) { nav.popBackStack() } }
                        composable("history") {
                            HistoryScreen(music, model, openAccountHistory = { nav.navigate("tracks/${TrackList.HISTORY.name}") }) { nav.popBackStack() }
                        }
                        composable("jam-stats") { JamStatsScreen(music, model) { nav.popBackStack() } }
                        composable(Tab.HOME.route) {
                            HomeScreen(music, ::target, openOfflineMix = { nav.navigate("on-phone") },
                                openHistory = { nav.navigate("history") },
                                headerAction = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        HistoryButton { nav.navigate("history") }
                                        org.ytm.app.core.GlassIconButton(Icons.Outlined.Settings, "Settings", size = 40.dp) { nav.navigate("settings") }
                                    }
                                },
                                topCard = { SignInOffer(music) })
                        }
                        composable(Tab.SEARCH.route) {
                            SearchScreen(
                                music, ::target,
                                aiSearchAction = {
                                    if (preferences?.aiSearch == true) AiSearchEntry(compact = true) { nav.navigate("ai-search") }
                                },
                                singAction = {
                                    if (preferences?.aiSing == true) SingSearchEntry(compact = true) { nav.navigate("sing-search") }
                                },
                                headerAction = {
                                    org.ytm.app.core.GlassIconButton(Icons.Outlined.Settings, "Settings", size = 40.dp) {
                                        nav.navigate("settings")
                                    }
                                },
                            ) { destination ->
                                nav.navigate(when (destination) {
                                    BrowseDestination.Charts -> "browse/charts"
                                    BrowseDestination.NewReleases -> "browse/new"
                                    is BrowseDestination.Category -> "browse/mood/${Uri.encode(destination.params)}/${Uri.encode(destination.title)}"
                                    is BrowseDestination.Curated -> "browse/curated/${destination.id}"
                                })
                            }
                        }
                        composable(Tab.AI.route) {
                            if (aiEnabled) {
                                AiChatScreen(music, model, settings = { nav.navigate("settings") },
                                    openHelp = ::openHelpDestination, openSing = { nav.navigate("sing-search") })
                            }
                        }
                        composable("ai-search") {
                            if (preferences?.aiSearch == true) {
                                AiChatScreen(music, model, settings = { nav.navigate("settings") },
                                    openHelp = ::openHelpDestination, openSing = { nav.navigate("sing-search") },
                                    initialMode = AiChatMode.SEARCH, close = { nav.popBackStack() })
                            }
                        }
                        composable("sing-search") {
                            if (preferences?.aiSing == true) SingSearchScreen(music, model, close = { nav.popBackStack() })
                        }
                        composable("about-song") {
                            aboutSong?.let {
                                AboutSongScreen(
                                    music = music,
                                    track = it,
                                    onTarget = ::target,
                                    close = { nav.popBackStack() },
                                )
                            }
                        }
                        composable("ask") {
                            if (preferences?.aiHelp == true) {
                                AiChatScreen(music, model, settings = { nav.navigate("settings") },
                                    openHelp = ::openHelpDestination, openSing = { nav.navigate("sing-search") },
                                    initialMode = AiChatMode.HELP, close = { nav.popBackStack() })
                            }
                        }
                        composable("tracks/{list}", arguments = listOf(navArgument("list") { type = NavType.StringType })) { entry ->
                            val list = TrackList.valueOf(requireNotNull(entry.arguments?.getString("list")))
                            TrackListScreen(music, list) { nav.popBackStack() }
                        }
                        composable("browse/charts") { BrowseScreen(music, BrowseDestination.Charts, ::target) { nav.popBackStack() } }
                        composable("browse/curated/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                            BrowseScreen(music, BrowseDestination.Curated(requireNotNull(entry.arguments?.getString("id"))), ::target) { nav.popBackStack() }
                        }
                        composable("browse/new") { BrowseScreen(music, BrowseDestination.NewReleases, ::target) { nav.popBackStack() } }
                        composable(
                            "browse/mood/{params}/{title}",
                            arguments = listOf(navArgument("params") { type = NavType.StringType }, navArgument("title") { type = NavType.StringType }),
                        ) { entry ->
                            val params = requireNotNull(entry.arguments?.getString("params"))
                            val title = entry.arguments?.getString("title").orEmpty()
                            BrowseScreen(music, BrowseDestination.Category(params, title), ::target) { nav.popBackStack() }
                        }
                        composable(Tab.CLIPS.route) {
                            val clipsScope = rememberCoroutineScope()
                            var seedArtists by remember { mutableStateOf<List<Pair<String, String?>>>(emptyList()) }
                            var startedSong by remember { mutableStateOf(false) }
                            androidx.compose.runtime.DisposableEffect(Unit) {
                                val wasPlaying = model.state.value.playing
                                if (wasPlaying) model.toggle()
                                onDispose {
                                    if (wasPlaying && !startedSong && !model.state.value.playing) {
                                        model.toggle()
                                    }
                                }
                            }
                            LaunchedEffect(Unit) {
                                val playRows = runCatching { music.plays.observeSince(0L).first() }.getOrDefault(emptyList())
                                val fromPlays = playRows
                                    .groupBy { it.artist.trim() }
                                    .entries
                                    .filter { it.key.isNotBlank() }
                                    .sortedByDescending { it.value.size }
                                    .take(8)
                                    .map { (name, rows) -> name to rows.firstNotNullOfOrNull { it.artistId } }
                                val fromLib = runCatching {
                                    music.client().library().artists.take(6).map { card ->
                                        val id = (card.target as? Target.Artist)?.id
                                        card.title to id
                                    }
                                }.getOrDefault(emptyList())
                                seedArtists = (fromPlays + fromLib).distinctBy { it.first.lowercase() }.take(12)
                            }
                            ArtistReelsScreen(
                                music = music,
                                artists = seedArtists,
                                onOpenArtist = { id -> detail(CollectionKind.ARTIST, id) },
                                onPlayArtist = { artistName ->
                                    startedSong = true
                                    clipsScope.launch {
                                        val results = runCatching {
                                            music.client().search(artistName, uniffi.ytm_ffi.SearchScope.EVERYWHERE)
                                        }.getOrNull()
                                        val tracks = results?.tracks.orEmpty()
                                        if (tracks.isNotEmpty()) model.play(tracks, 0)
                                    }
                                },
                                onBack = { nav.popBackStack() },
                            )
                        }
                        composable(Tab.LIBRARY.route) {
                            LibraryScreen(music, ::target, { nav.navigate("replay") }, { nav.navigate("spotify-transfer") },
                                openHistory = { nav.navigate("history") }, openJamStats = { nav.navigate("jam-stats") },
                                openOfflinePlaylist = { nav.navigate("offline-playlist") },
                                openSession = { nav.navigate("session/$it") },
                                openSmartPlaylist = { nav.navigate("smart-playlist/$it") },
                                openClips = { nav.navigate(Tab.CLIPS.route) },
                                openPasteLink = { pasteLinkOpen = true }) {
                                org.ytm.app.core.GlassIconButton(Icons.Outlined.Settings, "Settings", size = 40.dp) {
                                    nav.navigate("settings")
                                }
                            }
                        }
                        composable(
                            route = "smart-playlist/{kind}",
                            arguments = listOf(navArgument("kind") { type = NavType.StringType }),
                        ) { entry ->
                            val kindId = entry.arguments?.getString("kind").orEmpty()
                            val kind = org.ytm.app.core.SmartPlaylistKind.fromId(kindId)
                                ?: org.ytm.app.core.SmartPlaylistKind.MOST_PLAYED
                            SmartPlaylistScreen(kind, music, model) { nav.popBackStack() }
                        }
                        composable("spotify-transfer") { SpotifyTransferScreen(music) { nav.popBackStack() } }
                        composable("settings") { SettingsScreen(music, { nav.popBackStack() }, openHelp = { nav.navigate("ask") }) }
                        composable(
                            route = "collection/{kind}/{id}",
                            arguments = listOf(
                                navArgument("kind") { type = NavType.StringType },
                                navArgument("id") { type = NavType.StringType },
                            ),
                        ) { detail ->
                            val kind = CollectionKind.valueOf(requireNotNull(detail.arguments?.getString("kind")))
                            val id = requireNotNull(detail.arguments?.getString("id"))
                            CollectionScreen(music, kind, id, ::target,
                                addSimilar = (model::addSimilarToPlaylist).takeIf { preferences?.aiSteer == true && online },
                            ) { nav.popBackStack() }
                        }
                    }
                }
                // The bars stay composed under the player so the mini player's cover slot keeps its
                // place for the cover to return to; they fade as the player opens.
                  Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - fraction(sheet.progress, 0f, PlayerMotion.BARS_GONE_AT) }) {
                    TopEdgeBlur(Modifier.align(Alignment.TopCenter))
                    BottomScrim(bars + 24.dp, Modifier.align(Alignment.BottomCenter))
                    Column(
                        Modifier.align(Alignment.BottomCenter)
                            .onSizeChanged { bars = with(density) { it.height.toDp() } }
                            .navigationBarsPadding()
                            .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!immersive) SnackbarHost(snackbars) { data ->
                            Snackbar(
                                snackbarData = data,
                                shape = Shapes.small,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                actionColor = MaterialTheme.colorScheme.primary,
                            )
                        }
                        // No connection: say so, and point at what still plays.
                        if (!inSettings && !online) Row(
                            Modifier.height(40.dp).glassSurface(CircleShape, tint = Color(0xFFFFB347))
                                .pressable { switchTab(Tab.DOWNLOADS.route) }
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.CloudOff, null, Modifier.size(18.dp), tint = Color(0xFFFFB347))
                            Text("Offline · saved pages, played songs and downloads still work", style = MaterialTheme.typography.labelLarge,
                                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                        // A slow link: say why the sound may be plainer, and that saved songs are unaffected.
                        if (!inSettings && online && slow) Row(
                            Modifier.height(40.dp).glassSurface(CircleShape, tint = Color(0xFFFFB347)).padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.NetworkCheck, null, Modifier.size(18.dp), tint = Color(0xFFFFB347))
                            Text("Slow connection · streaming at standard quality", style = MaterialTheme.typography.labelLarge,
                                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                        // Offer 1-tap Mono audio when Bluetooth earbuds connect (handy when wearing a single bud).
                        val showMonoPrompt by music.singleBudMonoPrompt.collectAsStateWithLifecycle()
                        val monoNow = preferences?.monoAudio == true
                        if (!inSettings && showMonoPrompt && !monoNow) Row(
                            Modifier.fillMaxWidth().height(42.dp).glassSurface(CircleShape, tint = LocalGlass.current.glow)
                                .padding(start = 14.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.Headphones, null, Modifier.size(18.dp), tint = LocalGlass.current.glow)
                            Text(
                                "Using one earbud? Try Mono audio",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    music.singleBudMonoPrompt.value = false
                                    sheetScope.launch { music.settings.monoAudio(true) }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            ) { Text("Mono") }
                            IconButton(
                                onClick = { music.singleBudMonoPrompt.value = false },
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(Icons.Filled.Close, "Dismiss", Modifier.size(16.dp))
                            }
                        }
                        // Tip when connected Bluetooth headphones support LDAC while Android chose AAC/SBC.
                        val showLdacHint by music.ldacCodecHint.collectAsStateWithLifecycle()
                        if (!inSettings && showLdacHint) Row(
                            Modifier.fillMaxWidth().height(42.dp).glassSurface(CircleShape, tint = Color(0xFF38C9D4))
                                .padding(start = 14.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.Headphones, null, Modifier.size(18.dp), tint = Color(0xFF38C9D4))
                            Text(
                                "Headphones support LDAC · enable in Bluetooth settings",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    music.ldacCodecHint.value = false
                                    runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            ) { Text("Open") }
                            IconButton(
                                onClick = { music.ldacCodecHint.value = false },
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(Icons.Filled.Close, "Dismiss", Modifier.size(16.dp))
                            }
                        }
                        MiniPlayer(model, sheet, cover, showJamShortcut = !aiRoute && !inSettings) { sheet.open() }
                        val chromeMotion = LocalGlass.current.motion
                        AnimatedVisibility(
                            visible = !selectionChrome.active && !inSettings,
                            enter = expandVertically(Motion.defaultSpatial(chromeMotion), expandFrom = Alignment.Bottom) + fadeIn(Motion.fastEffects()),
                            exit = shrinkVertically(Motion.defaultSpatial(chromeMotion), shrinkTowards = Alignment.Bottom) + fadeOut(Motion.fastEffects()),
                        ) {
                            FloatingTabBar(tabs, selected) { tab -> switchTab(tab.route, reselectIfActive = true) }
                        }
                    }
                  }
                var carMode by remember { mutableStateOf(false) }
                var standByMode by remember { mutableStateOf(false) }
                val carTrigger by music.carModeTrigger.collectAsStateWithLifecycle()
                LaunchedEffect(carTrigger) {
                    if (carTrigger) {
                        music.carModeTrigger.value = false
                        carMode = true
                    }
                }
                // Before the player's own handlers, so lyrics and the queue go back to the cover first.
                BackHandler(sheet.open && !carMode && !standByMode) { sheet.close() }
                if (sheetShown) Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer {
                            // The sheet rides the finger: at 0 it's below the screen, at 1 it fills it.
                            translationY = (1f - sheet.progress) * size.height
                            alpha = fraction(sheet.progress, 0f, PlayerMotion.BACKDROP_IN_AT)
                        }
                        // Slots inside are measured from here, under the translation, so they stay put.
                        .onPlaced { cover.sheetContent = it }
                        // The app under the sheet takes no touches through it.
                        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
                ) {
                    PlayerScreen(
                        model = model,
                        sheet = sheet,
                        layer = cover,
                        onOpenCarMode = { carMode = true },
                        onOpenStandByMode = { standByMode = true },
                    ) { sheet.close() }
                }
                // The one cover image, above everything it moves between.
                // Not while the mini player is swiped away, unless Now Playing is open.
                playerState.current?.takeIf { (!playerDismissed || sheetShown) && !carMode && !standByMode }?.let { SharedCover(it, cover, sheet) }
                if (carMode) {
                    CarModeOverlay(model = model, onClose = { carMode = false })
                }
                if (standByMode) {
                    StandByModeOverlay(model = model, onClose = { standByMode = false })
                }
                if (pasteLinkOpen) {
                    PasteMusicLinkSheet(
                        onOpenLink = ::handleDeepLink,
                        onOpenSpotifyTransfer = { nav.navigate("spotify-transfer") },
                        onDismiss = { pasteLinkOpen = false },
                    )
                }
                if (preferences != null && !preferences!!.onboardingSeen) {
                    FirstRunOnboardingOverlay(
                        music = music,
                        settings = preferences!!,
                        onOpenImport = { pasteLinkOpen = true },
                        onMessage = { feedback.show(it) },
                        onFinish = {
                            music.scope.launch { music.settings.onboardingSeen(true) }
                        },
                    )
                }
                // Jam reactions float over everything, wherever you are in the app.
                JamReactionsOverlay(Modifier.fillMaxSize())
                // Others' Jam messages pop up at the top; their voice notes play as they come.
                JamChatBubbles({ model.showJam() }, Modifier.fillMaxSize())
                if (immersive) Box(Modifier.fillMaxSize()) {
                    SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) { data ->
                        Snackbar(
                            snackbarData = data,
                            shape = Shapes.small,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            actionColor = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                // Floats inside the Haze box so its frosted card blurs the active screen underneath.
                org.ytm.app.update.UpdateDialog()
            }
        }
    }
}

internal const val ACTIONLESS_SNACKBAR_DURATION_MS = 2_000L

/**
 * Auto-dismiss timeout for actionless confirmations (e.g. "Added to queue"); returns null when an
 * action like "Undo" is present so Material 3's [SnackbarDuration.Short] (4 s) applies instead.
 */
internal fun snackbarAutoDismissMillis(
    msg: FeedbackMessage,
    accessibility: AccessibilityManager? = null,
): Long? {
    if (msg.actionLabel != null) return null
    val recommended = accessibility?.calculateRecommendedTimeoutMillis(
        originalTimeoutMillis = ACTIONLESS_SNACKBAR_DURATION_MS,
        containsIcons = false,
        containsText = true,
        containsControls = false,
    ) ?: ACTIONLESS_SNACKBAR_DURATION_MS
    return recommended.takeIf { it < Long.MAX_VALUE }
}

internal suspend fun SnackbarHostState.showFeedback(
    msg: FeedbackMessage,
    accessibility: AccessibilityManager? = null,
) {
    currentSnackbarData?.dismiss()
    val autoDismissMs = snackbarAutoDismissMillis(msg, accessibility)
    val result = coroutineScope {
        val autoDismiss = autoDismissMs?.let { timeoutMs ->
            launch {
                delay(timeoutMs)
                currentSnackbarData?.dismiss()
            }
        }
        try {
            showSnackbar(
                message = msg.text,
                actionLabel = msg.actionLabel,
                duration = SnackbarDuration.Short,
            )
        } finally {
            autoDismiss?.cancel()
        }
    }
    if (result == SnackbarResult.ActionPerformed) msg.onAction?.invoke()
}
