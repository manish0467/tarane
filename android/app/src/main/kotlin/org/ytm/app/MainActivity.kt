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
import org.ytm.app.core.LocalDownloadNotificationPermission
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.foundation.isSystemInDarkTheme
import org.ytm.app.core.ThemeMode
import org.ytm.app.core.rememberArtColors
import org.ytm.app.core.LocalNowPlayingId
import org.ytm.app.core.LocalSongActions
import org.ytm.app.core.LocalHideExplicit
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
import androidx.compose.ui.graphics.vector.ImageVector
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
import org.ytm.app.collection.CollectionKind
import org.ytm.app.collection.CollectionScreen
import org.ytm.app.collection.LibraryScreen
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.YtmApplication
import org.ytm.app.home.HomeScreen
import org.ytm.app.search.SearchScreen
import uniffi.ytm_ffi.Target

class MainActivity : ComponentActivity() {
    private var invitation by mutableStateOf<String?>(null)

    private fun readInvitation(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) invitation = intent.dataString?.let(::jamCode)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readInvitation(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) readInvitation(intent)
        val music = (application as YtmApplication).music
        setContent {
            val model: PlayerModel = viewModel()
            val state by model.state.collectAsStateWithLifecycle()
            val preferences by music.settings.values.collectAsStateWithLifecycle()
            val mode = preferences?.theme ?: ThemeMode.DARK
            val dark = mode == ThemeMode.DARK || (mode == ThemeMode.SYSTEM && isSystemInDarkTheme())
            LaunchedEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                val bars = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            YtmTheme(rememberArtColors(state.current?.mediaMetadata?.artworkUri), mode, preferences?.reduceMotion == true) {
                CompositionLocalProvider(LocalNowPlayingId provides state.current?.mediaId?.substringBefore('/')) {
                    App(music, invitation) { invitation = null }
                }
            }
        }
    }
}

private enum class Tab(val route: String, val title: String, val icon: ImageVector) {
    HOME("home", "Home", Icons.Outlined.Home),
    SEARCH("search", "Search", Icons.Outlined.Search),
    LIBRARY("library", "Library", Icons.Outlined.FavoriteBorder),
}

@Composable
private fun App(music: MusicRepository, invitation: String?, consumed: () -> Unit) {
    val model: PlayerModel = viewModel()
    val jamSheet by model.jamSheet.collectAsStateWithLifecycle()
    LaunchedEffect(invitation) {
        invitation?.let { model.showJam(it); consumed() }
    }
    jamSheet?.let { JamSheet(model, it) }
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    var selected by rememberSaveable { mutableStateOf(Tab.HOME.route) }
    LaunchedEffect(route) {
        if (Tab.entries.any { it.route == route }) selected = route.orEmpty()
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
            is Target.Song -> model.play(listOf(target.track), 0)
            is Target.Album -> detail(CollectionKind.ALBUM, target.id)
            is Target.Playlist -> detail(CollectionKind.PLAYLIST, target.id)
            is Target.Artist -> detail(CollectionKind.ARTIST, target.id)
        }
    }

    val edit by model.edit.collectAsStateWithLifecycle()
    val accountRevision by music.accountRevision.collectAsStateWithLifecycle()
    LaunchedEffect(accountRevision) { model.closePlaylistEdit() }
    edit?.let { SongPlaylistDialog(music, it, model::closePlaylistEdit) }
    val preferences by music.settings.values.collectAsStateWithLifecycle()
    val downloads by music.downloads.rows.collectAsStateWithLifecycle(initialValue = emptyList())
    val downloaded = remember(downloads) {
        downloads.filter { it.status == DownloadStatus.DONE }.mapTo(mutableSetOf()) { it.videoId }
    }
    val context = LocalContext.current
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val requestNotifications: () -> Unit = {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    CompositionLocalProvider(
        LocalSongActions provides model,
        LocalHideExplicit provides (preferences?.hideExplicit == true),
        LocalDownloadedSongs provides downloaded,
        LocalDownloadNotificationPermission provides requestNotifications,
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbars) },
            bottomBar = {
                if (route != "playing") Column {
                    MiniPlayer(model) { nav.navigate("playing") { launchSingleTop = true } }
                    NavigationBar {
                        Tab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = selected == tab.route,
                                onClick = {
                                    if (route != tab.route) nav.navigate(tab.route) {
                                        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(tab.icon, contentDescription = null) },
                                label = { Text(tab.title) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            // Now Playing draws under the status bar, over its own backdrop, and pads itself.
            Box(Modifier.fillMaxSize().padding(if (route == "playing") PaddingValues() else padding)) {
                NavHost(nav, startDestination = Tab.HOME.route) {
                    composable("downloads") { DownloadsScreen(music, downloads, model) { nav.popBackStack() } }
                    composable("playing") { PlayerScreen(model) { nav.popBackStack() } }
                    composable(Tab.HOME.route) { HomeScreen(music, ::target) { AccountButton(music) { nav.navigate("settings") } } }
                    composable(Tab.SEARCH.route) { SearchScreen(music, ::target) { nav.navigate("recognize") } }
                    composable(Tab.LIBRARY.route) {
                        LibraryScreen(music, ::target, { nav.navigate("downloads") }, { nav.navigate("spotify-transfer") }) {
                            AccountButton(music) { nav.navigate("settings") }
                        }
                    }
                    composable("recognize") { RecognizeScreen(music, model) { nav.popBackStack() } }
                    composable("spotify-transfer") { SpotifyTransferScreen(music) { nav.popBackStack() } }
                    composable("settings") { SettingsScreen(music) { nav.popBackStack() } }
                    composable(
                        route = "collection/{kind}/{id}",
                        arguments = listOf(
                            navArgument("kind") { type = NavType.StringType },
                            navArgument("id") { type = NavType.StringType },
                        ),
                    ) { detail ->
                        val kind = CollectionKind.valueOf(requireNotNull(detail.arguments?.getString("kind")))
                        val id = requireNotNull(detail.arguments?.getString("id"))
                        Column {
                            IconButton(onClick = { nav.popBackStack() }) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                            }
                            CollectionScreen(music, kind, id, ::target)
                        }
                    }
                }
            }
        }
    }
}
