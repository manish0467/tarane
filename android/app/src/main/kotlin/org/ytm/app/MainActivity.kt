package org.ytm.app

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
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
import androidx.compose.material3.darkColorScheme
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.ytm.app.account.AccountScreen
import org.ytm.app.collection.CollectionKind
import org.ytm.app.collection.CollectionScreen
import org.ytm.app.collection.LibraryScreen
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.YtmApplication
import org.ytm.app.core.readableMessage
import org.ytm.app.home.HomeScreen
import org.ytm.app.search.SearchScreen
import uniffi.ytm_ffi.Target
import uniffi.ytm_ffi.Track

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        val music = (application as YtmApplication).music
        setContent {
            MaterialTheme(colorScheme = YtmColors) {
                App(music)
            }
        }
    }
}

private val YtmColors = darkColorScheme(
    primary = Color(0xFFA9C9FF),
    onPrimary = Color(0xFF0C2C55),
    primaryContainer = Color(0xFF263F61),
    onPrimaryContainer = Color(0xFFD8E7FF),
    background = Color(0xFF101418),
    surface = Color(0xFF101418),
    surfaceContainer = Color(0xFF1C222A),
    surfaceVariant = Color(0xFF29313B),
    onSurface = Color(0xFFF0F2F5),
    onSurfaceVariant = Color(0xFFB7C1CE),
)

private enum class Tab(val route: String, val title: String, val icon: ImageVector) {
    HOME("home", "Home", Icons.Outlined.Home),
    SEARCH("search", "Search", Icons.Outlined.Search),
    LIBRARY("library", "Library", Icons.Outlined.FavoriteBorder),
    ACCOUNT("account", "Account", Icons.Outlined.Person),
}

private class AppViewModel(private val music: MusicRepository) : ViewModel() {
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 16)

    fun song(track: Track) {
        messages.tryEmit(track.title)
        viewModelScope.launch {
            try {
                music.resolve(track)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                messages.emit(error.readableMessage())
            }
        }
    }
}

@Composable
private fun App(music: MusicRepository) {
    val model = viewModel { AppViewModel(music) }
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
            is Target.Song -> model.song(target.track)
            is Target.Album -> detail(CollectionKind.ALBUM, target.id)
            is Target.Playlist -> detail(CollectionKind.PLAYLIST, target.id)
            is Target.Artist -> detail(CollectionKind.ARTIST, target.id)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbars) },
        bottomBar = {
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
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            NavHost(nav, startDestination = Tab.HOME.route) {
                composable(Tab.HOME.route) { HomeScreen(music, ::target, model::song) }
                composable(Tab.SEARCH.route) { SearchScreen(music, ::target, model::song) }
                composable(Tab.LIBRARY.route) { LibraryScreen(music, ::target) }
                composable(Tab.ACCOUNT.route) { AccountScreen(music) }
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
                        CollectionScreen(music, kind, id, ::target, model::song)
                    }
                }
            }
        }
    }
}
