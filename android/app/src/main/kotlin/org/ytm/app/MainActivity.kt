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
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import org.ytm.app.core.glassSurface
import org.ytm.app.core.pressable
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import org.ytm.app.core.LocalChromePadding
import org.ytm.app.core.LocalOpenTarget
import org.ytm.app.core.LocalAboutSong
import uniffi.ytm_ffi.Track
import org.ytm.app.core.LocalHazeState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import kotlinx.coroutines.flow.collectLatest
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

    /** A launcher shortcut's destination (search, library), until the app has gone there. */
    private var shortcut by mutableStateOf<String?>(null)

    /** Songs another app asked for with a tarane://play or tarane://queue link, until they are being played. */
    private var songRequest by mutableStateOf<SongRequest?>(null)

    private fun readInvitation(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val songs = intent.dataString?.let(SongLink::parse)
        when {
            intent.data?.scheme == "ytm-app" -> shortcut = intent.data?.host
            songs != null -> songRequest = songs
            else -> invitation = intent.dataString?.let(::jamCode)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readInvitation(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A music app: the screen stays awake for as long as Tarane is on it (only while visible).
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (savedInstanceState == null) readInvitation(intent)
        val music = (application as YtmApplication).music
        setContent {
            val model: PlayerModel = viewModel()
            val state by model.state.collectAsStateWithLifecycle()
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
            YtmTheme(cover.takeIf { preferences?.coverColors != false }, mode, preferences?.reduceMotion == true) {
                CompositionLocalProvider(
                    LocalNowPlayingId provides current?.mediaId?.substringBefore('/'),
                    LocalNowPlayingActive provides (state.playing && !dismissed),
                ) {
                    val model: PlayerModel = viewModel()
                    LaunchedEffect(songRequest) {
                        songRequest?.let { model.playRequested(it); songRequest = null }
                    }
                    App(music, invitation, shortcut, { shortcut = null }) { invitation = null }
                }
            }
        }
    }
}

private enum class Tab(val route: String, val title: String) {
    HOME("home", "Home"),
    SEARCH("search", "Search"),
    LIBRARY("library", "Library"),
    DOWNLOADS("downloads", "Downloads"),
    AI("ai-mix", "AI"),
}

@Composable
private fun App(
    music: MusicRepository,
    invitation: String?,
    shortcut: String?,
    shortcutTaken: () -> Unit,
    consumed: () -> Unit,
) {
    val model: PlayerModel = viewModel()
    val jamSheet by model.jamSheet.collectAsStateWithLifecycle()
    LaunchedEffect(invitation) {
        invitation?.let { model.showJam(it); consumed() }
    }
    jamSheet?.let { JamSheet(model, it) }
    val appContext = LocalContext.current
    // Opening Tarane, or coming back to it, looks for an update when the last answer is a few hours old.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { org.ytm.app.update.Updater.checkIfDue(appContext) }
    org.ytm.app.update.UpdateDialog()
    val nav = rememberNavController()
    var aboutSong by remember { mutableStateOf<Track?>(null) }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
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

    LaunchedEffect(shortcut) {
        when (shortcut) {
            "search" -> nav.navigate(Tab.SEARCH.route) { launchSingleTop = true }
            "library" -> nav.navigate(Tab.LIBRARY.route) { launchSingleTop = true }
            else -> return@LaunchedEffect
        }
        shortcutTaken()
    }

    val snackbars = remember { SnackbarHostState() }
    LaunchedEffect(model, snackbars) {
        model.messages.collectLatest { message -> snackbars.showSnackbar(message) }
    }

    fun detail(kind: CollectionKind, id: String) {
        nav.navigate("collection/${kind.name}/${Uri.encode(id)}")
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
            "home" -> nav.navigate(Tab.HOME.route)
            "search" -> nav.navigate(Tab.SEARCH.route)
            "library", "saved-sessions" -> nav.navigate(Tab.LIBRARY.route)
            "downloads" -> nav.navigate(Tab.DOWNLOADS.route)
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
    edit?.let { SongPlaylistDialog(music, it, model::closePlaylistEdit) }
    val preferences by music.settings.values.collectAsStateWithLifecycle()
    val aiRoute = route in setOf(Tab.AI.route, "ai-search", "sing-search", "about-song", "ask")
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
    CompositionLocalProvider(
        LocalSongActions provides model,
        LocalOpenTarget provides ::target,
        LocalAboutSong provides if (preferences?.aiAbout == true) ({ track: Track ->
            aboutSong = track
            nav.navigate("about-song")
        }) else null,
        LocalHideExplicit provides (preferences?.hideExplicit == true),
        LocalHoldToLikeMillis provides preferences?.takeIf { it.holdToLike }?.let { it.holdToLikeSeconds * 1000L },
        LocalTapToToggle provides (preferences?.tapToToggle == true),
        LocalDownloadedSongs provides downloaded,
        LocalPlayableOffline provides playableOffline,
        LocalDownloadNotificationPermission provides requestNotifications,
    ) {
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
        val tabs = remember(aiEnabled) {
            buildList {
                add(TabItem(Tab.HOME.route, Tab.HOME.title, Icons.Outlined.Home, Icons.Filled.Home))
                add(TabItem(Tab.SEARCH.route, Tab.SEARCH.title, Icons.Outlined.Search, Icons.Filled.Search))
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
                // Screens that scroll edge to edge pad their own lists; the rest sit inside the chrome.
                @Composable fun Inset(content: @Composable () -> Unit) =
                    Box(Modifier.fillMaxSize().padding(LocalChromePadding.current)) { content() }
                // Not drawn at all while the player covers it.
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (sheet.progress >= 1f) 0f else 1f }.hazeSource(haze)) {
                    NavHost(nav, startDestination = Tab.HOME.route) {
                        composable(Tab.DOWNLOADS.route) {
                            DownloadsScreen(music, downloads, model, openSmart = { nav.navigate("smart-offline") },
                                openOnPhone = { nav.navigate("on-phone") }, openOffline = { nav.navigate("offline-playlist") })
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
                                headerAction = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        HistoryButton { nav.navigate("history") }
                                        AccountButton(music) { nav.navigate("settings") }
                                    }
                                },
                                topCard = { SignInOffer(music) })
                        }
                        composable(Tab.SEARCH.route) {
                            SearchScreen(music, ::target, aiSearchAction = {
                                if (preferences?.aiSearch == true) AiSearchEntry(compact = true) { nav.navigate("ai-search") }
                            }, singAction = {
                                if (preferences?.aiSing == true) SingSearchEntry(compact = true) { nav.navigate("sing-search") }
                            }) { destination ->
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
                            if (preferences?.aiAbout == true) {
                                aboutSong?.let { AboutSongScreen(music, it, close = { nav.popBackStack() }) }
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
                        composable(Tab.LIBRARY.route) {
                            LibraryScreen(music, ::target, { nav.navigate("replay") }, { nav.navigate("spotify-transfer") },
                                openHistory = { nav.navigate("history") }, openJamStats = { nav.navigate("jam-stats") },
                                openOfflinePlaylist = { nav.navigate("offline-playlist") },
                                openSession = { nav.navigate("session/$it") }) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    HistoryButton { nav.navigate("history") }
                                    AccountButton(music) { nav.navigate("settings") }
                                }
                            }
                        }
                        composable("spotify-transfer") { Inset { SpotifyTransferScreen(music) { nav.popBackStack() } } }
                        composable("settings") { Inset { SettingsScreen(music, { nav.popBackStack() }, openHelp = { nav.navigate("ask") }) } }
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
                        if (!immersive) SnackbarHost(snackbars)
                        // No connection: say so, and point at what still plays.
                        if (!online) Row(
                            Modifier.height(40.dp).glassSurface(CircleShape, tint = Color(0xFFFFB347))
                                .pressable { nav.navigate(Tab.DOWNLOADS.route) { launchSingleTop = true } }
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.CloudOff, null, Modifier.size(18.dp), tint = Color(0xFFFFB347))
                            Text("Offline · saved pages, played songs and downloads still work", style = MaterialTheme.typography.labelLarge,
                                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                        // A slow link: say why the sound may be plainer, and that saved songs are unaffected.
                        if (online && slow) Row(
                            Modifier.height(40.dp).glassSurface(CircleShape, tint = Color(0xFFFFB347)).padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.NetworkCheck, null, Modifier.size(18.dp), tint = Color(0xFFFFB347))
                            Text("Slow connection · streaming at standard quality", style = MaterialTheme.typography.labelLarge,
                                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                        MiniPlayer(model, sheet, cover, showJamShortcut = !aiRoute) { sheet.open() }
                        FloatingTabBar(tabs, selected) { tab ->
                            when {
                                route == tab.route -> {}
                                // The tab you're in: back to its first page (Home from a playlist or Settings).
                                tab.route == selected -> if (!nav.popBackStack(tab.route, inclusive = false)) nav.navigate(tab.route)
                                // Another tab: where you left it.
                                else -> nav.navigate(tab.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        }
                    }
                  }
                // Before the player's own handlers, so lyrics and the queue go back to the cover first.
                BackHandler(sheet.open) { sheet.close() }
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
                    PlayerScreen(model, sheet, cover) { sheet.close() }
                }
                // The one cover image, above everything it moves between.
                // Not while the mini player is swiped away, unless Now Playing is open.
                playerState.current?.takeIf { !playerDismissed || sheetShown }?.let { SharedCover(it, cover, sheet) }
                // Jam reactions float over everything, wherever you are in the app.
                JamReactionsOverlay(Modifier.fillMaxSize())
                // Others' Jam messages pop up at the top; their voice notes play as they come.
                JamChatBubbles({ model.showJam() }, Modifier.fillMaxSize())
                if (immersive) Box(Modifier.fillMaxSize()) {
                    SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
                }
            }
        }
    }
}
