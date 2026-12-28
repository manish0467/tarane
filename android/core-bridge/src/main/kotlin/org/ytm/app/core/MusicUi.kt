package org.ytm.app.core

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Explicit
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.Target
import uniffi.ytm_ffi.Thumb
import uniffi.ytm_ffi.Track
import uniffi.ytm_ffi.YtmException

sealed interface LoadState<out T> {
    data object Loading : LoadState<Nothing>
    data class Ready<T>(val value: T) : LoadState<T>
    data class Failed(val message: String) : LoadState<Nothing>
}

suspend fun <T> load(block: suspend () -> T): LoadState<T> = try {
    LoadState.Ready(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    LoadState.Failed(error.readableMessage())
}

/** What to tell the listener about an AI provider's answer, in every screen that shows one. */
fun uniffi.ytm_ffi.AiStatus.aiMessage(): String = when (this) {
    uniffi.ytm_ffi.AiStatus.Ready -> "Ready"
    uniffi.ytm_ffi.AiStatus.NoKey -> "Add an API key in AI settings."
    uniffi.ytm_ffi.AiStatus.InvalidKey -> "Check the API key and its permissions."
    uniffi.ytm_ffi.AiStatus.Storage -> "Couldn't save the API key."
    uniffi.ytm_ffi.AiStatus.Offline -> "Couldn't reach the AI provider."
    uniffi.ytm_ffi.AiStatus.Busy -> "The AI provider is busy. Try again shortly."
    is uniffi.ytm_ffi.AiStatus.Limited -> retryAfterSeconds?.let { "Rate limit reached. Try again in $it seconds." }
        ?: "Rate limit reached. Try again later."
    uniffi.ytm_ffi.AiStatus.Refused -> "The AI provider declined this request."
    uniffi.ytm_ffi.AiStatus.NoModel -> "No supported model was found in this provider’s catalog."
    is uniffi.ytm_ffi.AiStatus.Http -> "The AI provider returned HTTP $status."
    uniffi.ytm_ffi.AiStatus.InvalidResponse -> "The AI provider couldn't return a usable answer."
}

fun Throwable.readableMessage(): String = when (this) {
    is YtmException.InvalidArgument -> "This item or request is no longer valid."
    is YtmException.SignInRequired -> "Sign in from Account to continue."
    is YtmException.PermissionDenied -> "YouTube Music denied access."
    is YtmException.Unavailable -> "This item is unavailable."
    is YtmException.Offline -> "Could not connect. Check your network and try again."
    is YtmException.Timeout -> "YouTube Music took too long to respond."
    is YtmException.RateLimited -> "Too many requests. Try again in a moment."
    is YtmException.Storage -> "Could not access saved credentials."
    is YtmException.ChallengeFailed -> "Sign-in could not be completed. Try again."
    is YtmException.AccountChanged -> "Your account changed. Refresh and try again."
    is YtmException.Service -> status?.let { "YouTube Music returned HTTP $it." }
        ?: "YouTube Music could not complete this request."
    else -> "Something went wrong. Try again."
}

/**
 * A detail screen's top bar: floats a glass Back button over the header at scroll 0,
 * and collapses into a solid tinted bar with the screen's title once scrolled or in a contextual mode.
 */
@Composable
fun DetailTopBar(
    title: String,
    collapsed: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = LocalGlass.current.page,
    backIcon: ImageVector = Icons.AutoMirrored.Filled.ArrowBack,
    backDescription: String = "Back",
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val glass = LocalGlass.current
    val barAlpha = animateFloatAsState(if (collapsed) 0.96f else 0f, Motion.defaultEffects(), label = "detailBar")
    val titleAlpha = animateFloatAsState(if (collapsed) 1f else 0f, Motion.defaultEffects(), label = "detailTitle")
    Row(
        modifier
            .fillMaxWidth()
            .drawBehind {
                val a = barAlpha.value
                if (a > 0.001f) {
                    drawRect(containerColor.copy(alpha = a))
                    if (a > 0.05f) {
                        val stroke = 1.dp.toPx()
                        val y = size.height - stroke / 2f
                        drawLine(
                            color = glass.hairline.copy(alpha = glass.hairline.alpha * a),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = stroke,
                        )
                    }
                }
            }
            .statusBarsPadding()
            .height(56.dp)
            .padding(horizontal = Dimens.gap),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GlassIconButton(backIcon, backDescription, size = 40.dp, onClick = onBack)
        Text(
            title,
            Modifier.weight(1f).graphicsLayer { alpha = titleAlpha.value },
            style = MaterialTheme.typography.titleMedium,
            color = glass.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        trailing?.invoke(this)
    }
}

@Composable
fun ScreenHeading(title: String, subtitle: String? = null, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = Dimens.gutter - 4.dp, top = 14.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val titleStyle = if (title.length > 12) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge
            Text(title, style = titleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        action?.invoke()
    }
}

/**
 * Calls [load] when the list is within [ahead] items of its end, so the next page
 * arrives before the user reaches the bottom. [enabled] is false while a page is
 * loading, after an error (so a failure isn't retried in a loop) or with nothing more.
 */
@Composable
fun LoadMoreWhenNearEnd(list: LazyListState, enabled: Boolean, ahead: Int = 4, load: () -> Unit) {
    val near by remember(list) {
        derivedStateOf {
            val info = list.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            last >= info.totalItemsCount - 1 - ahead
        }
    }
    LaunchedEffect(near, enabled) { if (near && enabled) load() }
}

@Composable
fun LoadingRow() {
    Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
    }
}

@Composable
fun MessageRow(message: String, retry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (retry != null) TextButton(onClick = retry) { Text("Try again") }
    }
}

@Composable
fun SectionTitle(title: String) {
    if (title.isNotBlank()) SectionHeader(title)
}

/** A cover, with smooth corners (or round, for artists), fading in over a glass placeholder. */
@Composable
fun Artwork(
    thumbs: List<Thumb>,
    modifier: Modifier,
    round: Boolean = false,
    shape: androidx.compose.ui.graphics.Shape? = null,
    px: Int = Covers.LARGE,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val sized = remember(thumbs, px) { Covers.url(thumbs, px) }
    // If the resized image fails, fall back to the thumbnail as YouTube Music gave it.
    var url by remember(sized) { mutableStateOf(sized) }
    val original = remember(thumbs) { thumbs.maxByOrNull { it.width }?.url }
    val request = remember(url) {
        coil.request.ImageRequest.Builder(context).data(url).crossfade(250).transformations(SquareCrop).build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onError = { if (url != original && original != null) url = original },
        modifier = modifier
            .clip(shape ?: if (round) CircleShape else Shapes.art)
            .background(LocalGlass.current.fillStrong),
    )
}

/** A small tick for songs saved on the phone. */
@Composable
fun DownloadedBadge(videoId: String) {
    if (videoId in LocalDownloadedSongs.current) {
        Icon(Icons.Filled.DownloadDone, contentDescription = "Downloaded", Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun ExplicitBadge() {
    Icon(Icons.Filled.Explicit, contentDescription = "Explicit", Modifier.size(16.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

interface SongActions {
    fun play(songs: List<Track>, index: Int, playlist: String? = null)
    /**
     * A tap on a song in a list: plays [songs] from it, or, with "Tap the playing song to pause"
     * on and that song the one playing, pauses or resumes it. Play buttons call [play].
     */
    fun tap(songs: List<Track>, index: Int, playlist: String? = null) = play(songs, index, playlist)
    fun playPlaylist(songs: List<Track>, index: Int, key: String, continuation: String?, toggle: Boolean = false, ordered: Boolean = false) {
        if (toggle) tap(songs, index, continuation) else play(songs, index, continuation)
    }
    /** Play [songs] from a random one with shuffle on. */
    fun playShuffled(songs: List<Track>, playlist: String? = null) {
        if (songs.isNotEmpty()) play(songs, songs.indices.random(), playlist)
    }
    fun enqueue(track: Track, next: Boolean)
    fun enqueueMany(tracks: List<Track>, next: Boolean) {
        val ordered = if (next) tracks.asReversed() else tracks
        ordered.forEach { enqueue(it, next) }
    }
    fun radio(track: Track)
    fun tapRadio(track: Track) = radio(track)
    fun download(tracks: List<Track>, playlist: String? = null)
    /** Takes a downloaded song off the phone. */
    fun removeDownload(track: Track) {}
    fun likeSong(track: Track) {}
    fun likeSongs(tracks: List<Track>) {
        tracks.distinctBy { it.id }.forEach(::likeSong)
    }
    fun addToPlaylist(track: Track)
    fun addManyToPlaylist(tracks: List<Track>) {
        tracks.firstOrNull()?.let(::addToPlaylist)
    }
    fun removeFromPlaylist(track: Track, playlistId: String, setId: String)
    /** Takes a song or an artist out of rotation for a while (see [Snooze]). */
    fun snooze(snooze: Snooze) {}
}

val LocalDownloadedSongs = staticCompositionLocalOf<Set<String>> { emptySet() }

/** Offline, the songs that can play (see [MusicRepository.playableOffline]); null while online. */
val LocalPlayableOffline = staticCompositionLocalOf<Set<String>?> { null }
val LocalDownloadNotificationPermission = staticCompositionLocalOf<() -> Unit> { {} }

val LocalHideExplicit = staticCompositionLocalOf { false }

fun List<Track>.visibleSongIndices(hideExplicit: Boolean): List<Int> =
    indices.filter { !hideExplicit || !this[it].explicit }

val LocalSongActions = staticCompositionLocalOf<SongActions> { error("Missing song actions") }

/** Prominent quick-action tile used in song & player [ModalBottomSheet]s. */
@Composable
fun ActionSheetTile(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val glass = LocalGlass.current
    val tint = if (highlighted) glass.glow else glass.ink
    Column(
        modifier
            .heightIn(min = 66.dp)
            .glassFill(Shapes.art, strong = highlighted)
            .then(if (highlighted) Modifier.background(glass.glow.copy(alpha = 0.14f)) else Modifier)
            .pressable(haptic = true, onClick = onClick)
            .semantics { role = Role.Button }
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = tint)
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** Accessible (>= 52dp) list action item for [ModalBottomSheet] action menus. */
@Composable
fun ActionSheetRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    tint: Color? = null,
) {
    val glass = LocalGlass.current
    val color = tint ?: glass.ink
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(Shapes.art)
            .pressable(onClick = onClick)
            .semantics { role = Role.Button }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = tint ?: glass.inkDim)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = glass.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SongMenu(track: Track, playlistId: String? = null, setId: String? = null, compact: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    var snoozing by remember { mutableStateOf(false) }
    if (snoozing) SnoozeDialog(track) { snoozing = false }
    IconButton(onClick = { open = true }, modifier = if (compact) Modifier.size(34.dp) else Modifier) {
        Icon(
            Icons.Filled.MoreVert,
            contentDescription = "More options for ${track.title}",
            modifier = if (compact) Modifier.size(20.dp) else Modifier,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (open) {
        SongMenuSheet(
            track = track,
            playlistId = playlistId,
            setId = setId,
            onDismiss = { open = false },
            onSnooze = {
                open = false
                snoozing = true
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SongMenuSheet(
    track: Track,
    playlistId: String?,
    setId: String?,
    onDismiss: () -> Unit,
    onSnooze: () -> Unit,
) {
    val actions = LocalSongActions.current
    val openTarget = LocalOpenTarget.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val requestNotifications = LocalDownloadNotificationPermission.current
    val glass = LocalGlass.current
    val downloaded = track.id in LocalDownloadedSongs.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
        containerColor = glass.page,
        contentColor = glass.ink,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = Dimens.gutter, end = Dimens.gutter, bottom = Dimens.gap),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Artwork(track.thumbs, Modifier.size(56.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        track.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = glass.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        DownloadedBadge(track.id)
                        if (track.explicit) ExplicitBadge()
                        val meta = buildList {
                            val artists = track.artists.joinToString { it.name }
                            if (artists.isNotBlank()) add(artists)
                            track.duration?.toLong()?.takeIf { it > 0L }?.let { s -> add("%d:%02d".format(s / 60L, s % 60L)) }
                        }.joinToString(" · ")
                        if (meta.isNotBlank()) {
                            Text(meta, style = MaterialTheme.typography.bodySmall, color = glass.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ActionSheetTile(Icons.AutoMirrored.Filled.PlaylistPlay, "Play next", Modifier.weight(1f)) {
                    onDismiss()
                    actions.enqueue(track, true)
                }
                ActionSheetTile(Icons.AutoMirrored.Filled.PlaylistAdd, "Playlist", Modifier.weight(1f)) {
                    onDismiss()
                    actions.addToPlaylist(track)
                }
                ActionSheetTile(
                    icon = if (downloaded) Icons.Filled.DownloadDone else Icons.Filled.Download,
                    label = if (downloaded) "Saved" else "Download",
                    modifier = Modifier.weight(1f),
                    highlighted = downloaded,
                ) {
                    onDismiss()
                    if (downloaded) actions.removeDownload(track)
                    else {
                        requestNotifications()
                        actions.download(listOf(track))
                    }
                }
                ActionSheetTile(Icons.Filled.Share, "Share", Modifier.weight(1f)) {
                    onDismiss()
                    share(context, track.title, Links.song(track.id))
                }
            }
            HorizontalDivider(color = glass.hairline, modifier = Modifier.padding(bottom = 4.dp))
            HomePinSheetRow(track.homeCard(), onDismiss)
            ActionSheetRow(Icons.AutoMirrored.Filled.QueueMusic, "Add to queue", { onDismiss(); actions.enqueue(track, false) })
            ActionSheetRow(Icons.Filled.FavoriteBorder, "Like song", { onDismiss(); actions.likeSong(track) })
            ActionSheetRow(Icons.Filled.Radio, "Start radio", { onDismiss(); actions.radio(track) })
            // Every credited artist with a page, then the album.
            track.artists.mapNotNull { a -> a.id?.let { a.name to it } }.forEach { (name, id) ->
                ActionSheetRow(Icons.Filled.Person, "Go to $name", { onDismiss(); openTarget(Target.Artist(id)) })
            }
            track.album?.id?.let { album ->
                ActionSheetRow(Icons.Filled.Album, "Go to album", { onDismiss(); openTarget(Target.Album(album)) })
            }
            LocalAboutSong.current?.let { about ->
                ActionSheetRow(Icons.Filled.AutoAwesome, uniffi.ytm_ffi.aiAboutText("menu"), { onDismiss(); about(track) })
            }
            ActionSheetRow(Icons.Filled.Snooze, "Snooze…", onSnooze)
            if (playlistId != null && setId != null) {
                HorizontalDivider(color = glass.hairline, modifier = Modifier.padding(vertical = 4.dp))
                ActionSheetRow(
                    icon = Icons.Filled.RemoveCircleOutline,
                    label = "Remove from playlist",
                    tint = MaterialTheme.colorScheme.error,
                    onClick = {
                        onDismiss()
                        actions.removeFromPlaylist(track, playlistId, setId)
                    },
                )
            }
        }
    }
}

/**
 * Snooze: this song, or one of its artists, for a day to three months. Radio, autoplay and
 * the rest of a playlist leave it out meanwhile; picking it yourself still plays it.
 */
@Composable
fun SnoozeDialog(track: Track, close: () -> Unit) {
    val actions = LocalSongActions.current
    val glass = LocalGlass.current
    // What to snooze: the song, or one of its artists (by name on the dialog).
    val choices = listOf(Triple(Snooze.Kind.SONG, track.id, "This song · ${track.title}")) +
        track.artists.filter { it.name.isNotBlank() }.map { Triple(Snooze.Kind.ARTIST, Snooze.artistKey(it.id, it.name), it.name) }
    var what by remember { mutableStateOf(0) }
    var length by remember { mutableStateOf(1) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = close,
        title = { Text("Snooze") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Radio, autoplay and playlists skip it meanwhile. You can still play it yourself.",
                    style = MaterialTheme.typography.bodyMedium, color = glass.inkDim)
                choices.forEachIndexed { i, (_, _, label) ->
                    Row(Modifier.fillMaxWidth().clickable { what = i }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.RadioButton(selected = what == i, onClick = { what = i })
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
                ) {
                    Snooze.CHOICES.forEachIndexed { i, (label, _) -> GlassChip(label, length == i) { length = i } }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                val (kind, id, label) = choices[what]
                val days = Snooze.CHOICES[length].second
                actions.snooze(Snooze(kind, id, if (kind == Snooze.Kind.SONG) track.title else label,
                    System.currentTimeMillis() + days * 86_400_000L))
                close()
            }) { Text("Snooze") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = close) { Text("Cancel") } },
    )
}

/** Opens an album, playlist or artist page, or plays a song; provided by the app's navigation. */
val LocalOpenTarget = staticCompositionLocalOf<(Target) -> Unit> { {} }

/** Opens the AI song information view, or null when the feature is off; provided by the app. */
val LocalAboutSong = staticCompositionLocalOf<((Track) -> Unit)?> { null }

/** Opens an Instagram Reel inline inside Tarane (`url`, `title`, optional direct `videoUrl`). */
val LocalOpenReel = staticCompositionLocalOf<((url: String, title: String, directVideoUrl: String?) -> Unit)?> { null }

/** Whether the playing song is actually playing (not paused), for the row's equalizer. */
val LocalNowPlayingActive = staticCompositionLocalOf { false }

/** The "Tap the playing song to pause" setting (see [SongActions.tap]). */
val LocalTapToToggle = staticCompositionLocalOf { false }

/**
 * Whether a list's Play button pauses or resumes instead of starting over: with "Tap the
 * playing song to pause" on, when the list is [single] song and it's the one playing.
 */
@Composable
fun playTogglesSong(songs: List<Track>, index: Int, single: Boolean = songs.visibleSongIndices(LocalHideExplicit.current).size == 1): Boolean =
    single && LocalTapToToggle.current && songs.getOrNull(index)?.id.let { it != null && it == LocalNowPlayingId.current }

/**
 * A list's Play button: plays [songs] from [index]. For a one-song playlist or album whose song
 * is playing, with "Tap the playing song to pause" on, it's Pause while it plays and resumes after.
 */
@Composable
fun PlayButton(
    songs: List<Track>,
    index: Int,
    playlist: String? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    single: Boolean = songs.visibleSongIndices(LocalHideExplicit.current).size == 1,
    compact: Boolean = false,
    playlistKey: String? = null,
) {
    val actions = LocalSongActions.current
    val toggles = playTogglesSong(songs, index, single)
    val pausing = toggles && LocalNowPlayingActive.current
    val label = if (pausing) "Pause" else "Play"
    val icon = if (pausing) Icons.Filled.Pause else Icons.Filled.PlayArrow
    val press = {
        if (playlistKey != null) actions.playPlaylist(songs, index, playlistKey, playlist, toggle = toggles)
        else if (toggles) actions.tap(songs, index, playlist) else actions.play(songs, index, playlist)
    }
    if (compact) {
        GlassIconButton(icon, label, modifier, size = 48.dp, enabled = enabled,
            tint = LocalGlass.current.glow.takeIf { enabled }, onClick = press)
    } else {
        GlowButton(label, icon, modifier, enabled, onClick = press)
    }
}

/** A cover, or the equalizer over it when this is the song playing. */
@Composable
private fun RowArt(track: Track, size: androidx.compose.ui.unit.Dp, number: Int?) {
    val playing = track.id == LocalNowPlayingId.current
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (number != null) {
            if (playing) EqualizerBars(LocalNowPlayingActive.current)
            else Text("$number", style = MaterialTheme.typography.titleSmall, color = LocalGlass.current.inkFaint)
        } else {
            Artwork(track.thumbs, Modifier.matchParentSize())
            if (playing) Box(Modifier.matchParentSize().clip(Shapes.art).background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center) { EqualizerBars(LocalNowPlayingActive.current, color = Color.White) }
        }
    }
}

/**
 * A song in a list. Tapping plays the list from it (see [SongActions.tap]). [number] shows the track number in
 * place of the cover (albums); the song playing gets the equalizer and the accent.
 */
@Composable
fun TrackRow(
    songs: List<Track>,
    index: Int,
    playlist: String? = null,
    editablePlaylist: String? = null,
    setId: String? = null,
    number: Int? = null,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    toggleSelection: (() -> Unit)? = null,
    swipeToLike: Boolean = false,
    swipeToRemove: (() -> Unit)? = null,
    playlistKey: String? = null,
    radioOnTap: Boolean = false,
) {
    val track = songs[index]
    val actions = LocalSongActions.current
    val playing = track.id == LocalNowPlayingId.current
    // Offline, a song that isn't on the phone is greyed out, like a streaming app's.
    val unavailable = LocalPlayableOffline.current?.let { !playableOffline(track.id, it) } == true
    val feedback = LocalFeedback.current
    val holdMillis = LocalHoldToLikeMillis.current.takeIf { selected == null }
    fun tap() {
        when {
            selected != null -> toggleSelection?.invoke()
            unavailable -> feedback.show("Not on this phone. It plays once you're back online.")
            playlistKey != null -> actions.playPlaylist(songs, index, playlistKey, playlist, toggle = true)
            radioOnTap -> actions.tapRadio(track)
            else -> actions.tap(songs, index, playlist)
        }
    }
    SongSwipeRow(
        like = if (selected == null && swipeToLike) ({ actions.likeSong(track) }) else null,
        remove = swipeToRemove.takeIf { selected == null },
    ) {
        Row(
            modifier.fillMaxWidth()
                .alpha(if (unavailable) 0.38f else 1f)
                .then(if (holdMillis == null) {
                    Modifier.combinedClickable(onLongClick = toggleSelection,
                        onLongClickLabel = toggleSelection?.let { "Select song" }, onClick = ::tap)
                } else Modifier.songHold(track.id, holdMillis, ::tap, toggleSelection) { actions.likeSong(track) })
                .padding(start = Dimens.gutter, end = 8.dp, top = 7.dp, bottom = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowArt(track, if (number != null) 28.dp else Dimens.rowArt, number)
            Column(Modifier.weight(1f)) {
                Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
                    color = if (playing) MaterialTheme.colorScheme.primary else LocalGlass.current.ink)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    DownloadedBadge(track.id)
                    if (track.explicit) ExplicitBadge()
                    val artists = track.artists.joinToString { it.name }
                    Text(artists, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium, color = LocalGlass.current.inkDim)
                }
            }
            if (selected != null) androidx.compose.material3.Checkbox(selected, onCheckedChange = null)
            else SongMenu(track, editablePlaylist, setId)
        }
    }
}

/**
 * Songs as a sideways grid of [rows] rows that snaps a column at a time, like YouTube
 * Music's quick picks: more songs on one screen than a list, without a long scroll.
 */
@Composable
fun QuickPicksGrid(title: String, songs: List<Track>, rows: Int = 4, header: @Composable () -> Unit = { SectionHeader(title) }) {
    val hideExplicit = LocalHideExplicit.current
    val visible = remember(songs, hideExplicit) { songs.visibleSongIndices(hideExplicit) }
    if (visible.isEmpty()) return
    val columns = visible.chunked(rows)
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    Column(Modifier.fillMaxWidth()) {
        header()
        LazyRow(
            state = state,
            flingBehavior = androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(state, androidx.compose.foundation.gestures.snapping.SnapPosition.Start),
            contentPadding = PaddingValues(end = if (columns.size > 1) Dimens.gutter else 0.dp),
        ) {
            items(columns.size) { c ->
                Column(if (columns.size > 1) Modifier.width(310.dp) else Modifier.fillParentMaxWidth()) {
                    columns[c].forEach { index -> TrackRow(songs, index) }
                }
            }
        }
    }
}

@Composable
fun CardShelf(
    title: String,
    allCards: List<Card>,
    onTarget: (Target) -> Unit,
    onManage: ((Card) -> Unit)? = null,
    radioOnTap: Boolean = false,
    header: @Composable () -> Unit = { SectionHeader(title) },
) {
    val hideExplicit = LocalHideExplicit.current
    val cards = remember(allCards, hideExplicit) {
        if (hideExplicit) allCards.filter { (it.target as? Target.Song)?.track?.explicit != true } else allCards
    }
    if (cards.isEmpty()) return
    val actions = LocalSongActions.current
    val glass = LocalGlass.current
    val songs = remember(cards) { cards.mapNotNull { (it.target as? Target.Song)?.track } }
    val songIndices = remember(cards) { var index = 0; cards.map { if (it.target is Target.Song) index++ else -1 } }
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    Column {
        header()
        LazyRow(
            state = state,
            // Settle with a card on the leading edge rather than one cut in half.
            flingBehavior = androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(state, androidx.compose.foundation.gestures.snapping.SnapPosition.Start),
            contentPadding = PaddingValues(horizontal = Dimens.gutter),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(cards.size) { index ->
                val card = cards[index]
                val manage = onManage?.takeIf { (card.target as? Target.Playlist)?.id?.startsWith("PL") == true }
                val song = (card.target as? Target.Song)?.track
                val playing = song != null && song.id == LocalNowPlayingId.current
                Column(
                    Modifier.width(Dimens.cardArt)
                        .pressable {
                            when {
                                song == null -> onTarget(card.target)
                                radioOnTap -> actions.tapRadio(song)
                                else -> actions.tap(songs, songIndices[index])
                            }
                        },
                    horizontalAlignment = if (card.round) Alignment.CenterHorizontally else Alignment.Start,
                ) {
                    Box {
                        Artwork(card.thumbs,
                            Modifier.size(Dimens.cardArt).shadow(10.dp, if (card.round) CircleShape else Shapes.card,
                                ambientColor = Color.Black, spotColor = Color.Black),
                            round = card.round, shape = if (card.round) CircleShape else Shapes.card)
                        if (playing) Box(Modifier.matchParentSize().clip(Shapes.card).background(Color.Black.copy(alpha = 0.4f)),
                            contentAlignment = Alignment.Center) { EqualizerBars(LocalNowPlayingActive.current, Modifier.size(28.dp), Color.White) }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text(card.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
                                textAlign = if (card.round) TextAlign.Center else TextAlign.Start,
                                color = if (playing) MaterialTheme.colorScheme.primary else glass.ink,
                                modifier = Modifier.fillMaxWidth())
                            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                song?.let { DownloadedBadge(it.id) }
                                if (card.subtitle.isNotBlank()) {
                                    Text(card.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodySmall, color = glass.inkDim,
                                        textAlign = if (card.round) TextAlign.Center else TextAlign.Start,
                                        modifier = if (card.round) Modifier.fillMaxWidth() else Modifier)
                                }
                            }
                        }
                        if (song != null) SongMenu(song, compact = true)
                        else if (manage != null) IconButton(onClick = { manage(card) }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Filled.Edit, contentDescription = "Manage ${card.title}", modifier = Modifier.size(18.dp), tint = glass.inkDim)
                        }
                        if (card.target is Target.Playlist && LocalHomeLayout.current != null && manage == null) {
                            var open by remember(card.target) { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { open = true }, modifier = Modifier.size(34.dp)) {
                                    Icon(
                                        Icons.Filled.MoreVert,
                                        contentDescription = "More options for ${card.title}",
                                        modifier = Modifier.size(20.dp),
                                        tint = glass.inkDim,
                                    )
                                }
                                DropdownMenu(open, onDismissRequest = { open = false }) {
                                    HomePinItem(card) { open = false }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
