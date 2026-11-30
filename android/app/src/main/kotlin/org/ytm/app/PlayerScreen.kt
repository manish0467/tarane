package org.ytm.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Speed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import org.ytm.app.core.Corners
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import org.ytm.app.core.LocalGlass
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Share
import androidx.compose.ui.platform.LocalContext
import org.ytm.app.core.Links
import org.ytm.app.core.share
import org.ytm.app.playback.toTrack
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.selected
import org.ytm.app.core.LocalOpenTarget
import org.ytm.app.core.fadeEdges
import uniffi.ytm_ffi.Target
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.runtime.staticCompositionLocalOf
import org.ytm.app.core.EqualizerBars
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.LocalNowPlayingColors
import org.ytm.app.core.ThinSlider
import org.ytm.app.core.Motion
import org.ytm.app.core.Shapes
import org.ytm.app.core.glassSurface
import org.ytm.app.core.glassFill
import org.ytm.app.core.pressable
import org.ytm.app.core.rememberTick
import org.ytm.app.core.Dimens
import org.ytm.app.core.readableMessage

@Composable
internal fun Cover(song: MediaItem, modifier: Modifier, shape: Shape = Corners.art) {
    val context = LocalContext.current
    val uri = song.mediaMetadata.artworkUri
    // Video thumbnails are cropped to the sleeve's square, as everywhere else.
    val request = remember(uri) {
        coil.request.ImageRequest.Builder(context).data(uri).crossfade(250).transformations(org.ytm.app.core.SquareCrop).build()
    }
    AsyncImage(request, null,
        modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceVariant), contentScale = ContentScale.Crop)
}

@Composable
private fun SongLabel(song: MediaItem, modifier: Modifier, large: Boolean = false) {
    Column(modifier) {
        Text(song.mediaMetadata.title?.toString().orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = if (large) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium)
        Text(song.mediaMetadata.artist?.toString().orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PlayerButton(
    image: ImageVector,
    label: String,
    enabled: Boolean = true,
    selected: Boolean = false,
    size: Dp = 24.dp,
    tint: Color? = null,
    action: () -> Unit,
) {
    IconButton(onClick = action, enabled = enabled) {
        Icon(image, label, Modifier.size(size),
            tint = tint ?: if (selected) MaterialTheme.colorScheme.primary else LocalContentColor.current)
    }
}

/** The position, ticking while the song plays. */
@Composable
private fun rememberPosition(model: PlayerModel, state: Playing, mediaId: String): Long {
    var position by remember(mediaId) { mutableLongStateOf(model.position()) }
    LaunchedEffect(mediaId, state.playing, state.position) {
        do { position = model.position(); delay(350) } while (state.playing)
    }
    return position
}

@Composable
internal fun MiniPlayer(model: PlayerModel, open: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val jam by model.jam.collectAsStateWithLifecycle()
    val glass = LocalGlass.current
    val song = state.current
    val jamLine = jam.code?.let { "Jam · $it · " + if (jam.reconnecting) "Reconnecting" else "${jam.members.size} listening" }
    if (song == null) {
        // With nothing playing there's no Now Playing to open, so Jam needs its own way in.
        Row(
            Modifier.height(44.dp).glassSurface(CircleShape).pressable { model.showJam() }.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Filled.Groups, null, Modifier.size(18.dp), tint = glass.glow)
            Text(jamLine ?: "Start or join a Jam", style = MaterialTheme.typography.labelLarge, color = glass.ink)
        }
        return
    }
    val position = rememberPosition(model, state, song.mediaId)
    val tick = rememberTick()
    val density = LocalDensity.current
    var drag by remember(song.mediaId) { mutableFloatStateOf(0f) }
    val shift by animateFloatAsState(drag, tween(Motion.QUICK), label = "swipe")
    Box(
        Modifier.fillMaxWidth().height(60.dp)
            .glassSurface(CircleShape, tint = glass.glow, strong = true)
            // Swipe sideways to skip, as on the cover in Now Playing.
            .pointerInput(song.mediaId) {
                val threshold = with(density) { 56.dp.toPx() }
                detectHorizontalDragGestures(
                    onDragEnd = {
                        if (drag < -threshold) { tick(); model.next() }
                        else if (drag > threshold) { tick(); model.previous() }
                        drag = 0f
                    },
                    onDragCancel = { drag = 0f },
                ) { change, delta -> change.consume(); drag += delta }
            }
            .pressable(onClick = open)
            .semantics { contentDescription = "Now playing: ${song.mediaMetadata.title}. Open player" },
    ) {
        Row(
            Modifier.fillMaxSize().padding(start = 10.dp, end = 6.dp)
                .graphicsLayer { translationX = shift * 0.35f; alpha = 1f - (kotlin.math.abs(shift) / 600f).coerceAtMost(0.5f) },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Cover(song, Modifier.size(42.dp).sharedCover(song.mediaId), Shapes.art)
            Column(Modifier.weight(1f)) {
                Text(song.mediaMetadata.title?.toString().orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall, color = glass.ink)
                Text(jamLine ?: song.mediaMetadata.artist?.toString().orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = if (jamLine != null) glass.glow else glass.inkDim)
            }
            PlayerButton(if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                if (state.playing) "Pause" else if (state.failed) "Retry" else "Play", size = 30.dp) { tick(); model.toggle() }
            PlayerButton(Icons.Filled.SkipNext, "Next", size = 26.dp) { tick(); model.next() }
        }
        // Progress as a hairline along the pill's bottom, inside its curve.
        val progress = if (state.duration > 0) (position.toFloat() / state.duration).coerceIn(0f, 1f) else 0f
        Box(Modifier.align(Alignment.BottomStart).padding(horizontal = 26.dp, vertical = 3.dp).fillMaxWidth().height(2.dp)
            .clip(CircleShape).background(glass.ink.copy(alpha = 0.10f))) {
            Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(glass.glow))
        }
    }
}

/** The Now Playing route's and the bars' animation scopes, for the cover's shared movement. */
internal val LocalSharedTransition = staticCompositionLocalOf<SharedTransitionScope?> { null }
internal val LocalCoverAnimation = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * The cover travels between the mini player and Now Playing as the player opens and
 * closes (BitChord's `PlayerDock`): one shared element, keyed by the song.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.sharedCover(key: String): Modifier {
    val shared = LocalSharedTransition.current ?: return this
    val animation = LocalCoverAnimation.current ?: return this
    return with(shared) { this@sharedCover.sharedElement(rememberSharedContentState("cover-$key"), animation) }
}

private fun time(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

/** A control glyph with a small dot under it when its mode is on (shuffle, repeat). */
@Composable
private fun ModeButton(image: ImageVector, label: String, on: Boolean, action: () -> Unit) {
    val glass = LocalGlass.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        PlayerButton(image, label, size = 24.dp, tint = if (on) glass.ink else glass.ink.copy(alpha = 0.55f), action = action)
        Box(Modifier.size(4.dp).clip(CircleShape).background(if (on) glass.glow else Color.Transparent))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerScreen(model: PlayerModel, close: () -> Unit) = NowPlayingTheme {
    val state by model.state.collectAsStateWithLifecycle()
    val glass = LocalGlass.current
    val song = state.current
    var mode by rememberSaveable { mutableStateOf(PlayerMode.COVER) }
    var fullLyrics by rememberSaveable { mutableStateOf(false) }
    var sleepPicker by remember { mutableStateOf(false) }
    var nerd by rememberSaveable { mutableStateOf(false) }
    val sleepUntil by model.sleepTimer.collectAsStateWithLifecycle()
    var options by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf<AudioControls?>(null) }
    val tick = rememberTick()
    val context = LocalContext.current
    val openTargetMenu = LocalOpenTarget.current
    // Now Playing is always dark, so its status bar icons are light even in the light theme.
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.context as? android.app.Activity)?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        val before = bars?.isAppearanceLightStatusBars
        bars?.isAppearanceLightStatusBars = false
        onDispose { before?.let { bars.isAppearanceLightStatusBars = it } }
    }
    // Reading along shouldn't need tapping the screen to keep it awake.
    val readingLyrics = mode == PlayerMode.LYRICS || fullLyrics
    DisposableEffect(view, readingLyrics) {
        view.keepScreenOn = readingLyrics
        onDispose { view.keepScreenOn = false }
    }
    MeshBackdrop(LocalNowPlayingColors.current, song?.mediaId.orEmpty())
    if (song == null) {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(Dimens.gutter), verticalArrangement = Arrangement.spacedBy(Dimens.gap)) {
            GlassIconButton(Icons.Filled.KeyboardArrowDown, "Close", onClick = close)
            Text("Nothing playing", style = MaterialTheme.typography.headlineMedium, color = glass.ink)
            Text("Pick a song to start, or join a Jam.", color = glass.inkDim)
            GlassButton("Jam", Icons.Filled.Groups) { model.showJam() }
        }
        return@NowPlayingTheme
    }
    val id = song.mediaId.substringBefore('/')
    val revision by model.accountRevision.collectAsStateWithLifecycle()
    var liked by remember(id, revision) { mutableStateOf(false) }
    var saving by remember(id, revision) { mutableStateOf(false) }
    var reading by remember(id, revision) { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(id, revision) {
        try { liked = model.liked(id) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Signed-out users can still play the track. */ }
        finally { reading = false }
    }
    var position by remember(song.mediaId) { mutableLongStateOf(model.position()) }
    var drag by remember(song.mediaId) { mutableStateOf<Float?>(null) }
    LaunchedEffect(song.mediaId, state.playing, state.position) {
        do { position = model.position(); delay(350) } while (state.playing)
    }
    DisposableEffect(song.mediaId) { onDispose { model.scrub(song.mediaId, false) } }
    val density = LocalDensity.current
    var swipe by remember(song.mediaId) { mutableFloatStateOf(0f) }
    val swipeShown by animateFloatAsState(swipe, spring(stiffness = Spring.StiffnessMediumLow), label = "swipe")
    // Apple's cue: the cover sits back a little while paused.
    val coverScale by animateFloatAsState(if (state.playing) 1f else 0.86f, spring(0.6f, Spring.StiffnessLow), label = "cover")
    // Pull the player down to close it; lists inside it scroll first.
    var pull by remember { mutableFloatStateOf(0f) }
    val pullShown by animateFloatAsState(pull, spring(stiffness = Spring.StiffnessMedium), label = "pull")
    Column(
        Modifier.fillMaxSize()
            .graphicsLayer { translationY = pullShown; alpha = 1f - (pullShown / 2400f).coerceIn(0f, 0.5f) }
            .pointerInput(Unit) {
                val threshold = with(density) { 140.dp.toPx() }
                detectVerticalDragGestures(
                    onDragEnd = { if (pull > threshold) close() else pull = 0f },
                    onDragCancel = { pull = 0f },
                ) { change, delta -> change.consume(); pull = (pull + delta).coerceAtLeast(0f) }
            }
            .systemBarsPadding().padding(horizontal = Dimens.gutter),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassIconButton(Icons.Filled.KeyboardArrowDown, "Close", size = 40.dp, onClick = close)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("PLAYING FROM", style = MaterialTheme.typography.labelSmall, color = glass.inkDim)
                Text(song.mediaMetadata.albumTitle?.toString() ?: "Your queue", style = MaterialTheme.typography.labelLarge,
                    color = glass.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                sleepUntil?.let { until -> SleepChip(until) { sleepPicker = true } }
            }
            Box {
                GlassIconButton(Icons.Filled.MoreHoriz, "Playback options", size = 40.dp) { options = true }
                DropdownMenu(options, onDismissRequest = { options = false }) {
                    DropdownMenuItem(text = { Text("Jam") }, leadingIcon = { Icon(Icons.Filled.Groups, null) },
                        onClick = { options = false; model.showJam() })
                    DropdownMenuItem(text = { Text("Speed and pitch") }, leadingIcon = { Icon(Icons.Filled.Speed, null) },
                        onClick = { options = false; controls = AudioControls.SPEED })
                    DropdownMenuItem(text = { Text("Equalizer") }, leadingIcon = { Icon(Icons.Filled.Equalizer, null) },
                        onClick = { options = false; controls = AudioControls.EQUALIZER })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Start radio") }, leadingIcon = { Icon(Icons.Filled.Radio, null) },
                        onClick = { options = false; model.radio(song.toTrack()) })
                    DropdownMenuItem(text = { Text("Full-screen lyrics") }, leadingIcon = { Icon(Icons.Filled.Lyrics, null) },
                        onClick = { options = false; fullLyrics = true })
                    DropdownMenuItem(text = { Text(if (sleepUntil != null) "Sleep timer · on" else "Sleep timer") },
                        leadingIcon = { Icon(Icons.Filled.Bedtime, null) },
                        onClick = { options = false; sleepPicker = true })
                    DropdownMenuItem(text = { Text(if (nerd) "Hide stats for nerds" else "Stats for nerds") },
                        leadingIcon = { Icon(Icons.Filled.Info, null) }, onClick = { options = false; nerd = !nerd })
                    DropdownMenuItem(text = { Text("Share song") }, leadingIcon = { Icon(Icons.Filled.Share, null) },
                        onClick = { options = false; share(context, song.mediaMetadata.title?.toString().orEmpty(), Links.song(id)) })
                    val extras = song.mediaMetadata.extras
                    val ids = extras?.getStringArray("artistIds").orEmpty()
                    extras?.getStringArray("artistNames").orEmpty().forEachIndexed { i, name ->
                        val artist = ids.getOrNull(i)?.takeIf { it.isNotBlank() } ?: return@forEachIndexed
                        DropdownMenuItem(text = { Text("Go to $name") }, leadingIcon = { Icon(Icons.Filled.Person, null) },
                            onClick = { options = false; close(); openTargetMenu(Target.Artist(artist)) })
                    }
                    extras?.getString("albumId")?.takeIf { it.isNotBlank() }?.let { album ->
                        DropdownMenuItem(text = { Text("Go to album") }, leadingIcon = { Icon(Icons.Filled.Album, null) },
                            onClick = { options = false; close(); openTargetMenu(Target.Album(album)) })
                    }
                }
            }
        }
        val openTarget = LocalOpenTarget.current
        val extras = song.mediaMetadata.extras
        val artistId = extras?.getStringArray("artistIds")?.firstOrNull { !it.isNullOrBlank() }
        val albumId = extras?.getString("albumId")?.takeIf { it.isNotBlank() }
        val like: () -> Unit = {
            saving = true
            tick()
            scope.launch {
                try {
                    val wanted = !liked
                    model.like(id, wanted)
                    liked = wanted
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { model.messages.emit(e.readableMessage()) }
                finally { saving = false }
            }
        }
        // The title opens its album and the artist their page, closing the player first.
        val openAlbum = albumId?.let { { close(); openTarget(Target.Album(it)) } }
        val openArtist = artistId?.let { { close(); openTarget(Target.Artist(it)) } }
        val response by model.lyrics.collectAsStateWithLifecycle()
        AnimatedContent(
            mode,
            Modifier.weight(1f).fillMaxWidth(),
            transitionSpec = { (fadeIn(tween(Motion.STANDARD)) + scaleIn(tween(Motion.STANDARD), 0.96f)) togetherWith fadeOut(tween(Motion.QUICK)) },
            label = "playerMode",
        ) { shown ->
            if (shown == PlayerMode.COVER) Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.weight(1f))
                Cover(song,
                    Modifier.widthIn(max = 440.dp).fillMaxWidth().aspectRatio(1f)
                        .sharedCover(song.mediaId)
                        .graphicsLayer {
                            scaleX = coverScale; scaleY = coverScale
                            translationX = swipeShown
                            rotationZ = swipeShown / 60f
                            alpha = 1f - (kotlin.math.abs(swipeShown) / 1400f).coerceAtMost(0.4f)
                        }
                        .shadow(36.dp, Shapes.card, ambientColor = Color.Black, spotColor = Color.Black)
                        // Swipe the cover sideways to skip.
                        .pointerInput(song.mediaId) {
                            val threshold = with(density) { 96.dp.toPx() }
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (swipe < -threshold) { tick(); model.next() }
                                    else if (swipe > threshold) { tick(); model.previous() }
                                    swipe = 0f
                                },
                                onDragCancel = { swipe = 0f },
                            ) { change, delta -> change.consume(); swipe += delta }
                        },
                    Shapes.card)
                // The line being sung, between the cover and the title; tap for all the lyrics.
                LyricPreview(id, response, position, Modifier.padding(top = 18.dp)) { mode = PlayerMode.LYRICS }
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(song.mediaMetadata.title?.toString().orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.headlineSmall, color = glass.ink,
                            modifier = if (openAlbum != null) Modifier.clickable(onClick = openAlbum) else Modifier)
                        Text(song.mediaMetadata.artist?.toString().orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium, color = glass.inkDim,
                            modifier = if (openArtist != null) Modifier.clickable(onClick = openArtist) else Modifier)
                    }
                    GlassIconButton(if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        if (liked) "Unlike" else "Like", size = 44.dp, enabled = !saving && !reading,
                        tint = if (liked) glass.glow else null, onClick = like)
                }
            } else Column(Modifier.fillMaxSize()) {
                // The cover shrinks into a header and the lyrics or queue take its place (BitChord's inline panels).
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.gap)) {
                    Cover(song, Modifier.size(60.dp).pressable { mode = PlayerMode.COVER }, Shapes.art)
                    Column(Modifier.weight(1f)) {
                        Text(song.mediaMetadata.title?.toString().orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium, color = glass.ink,
                            modifier = if (openAlbum != null) Modifier.clickable(onClick = openAlbum) else Modifier)
                        Text(song.mediaMetadata.artist?.toString().orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium, color = glass.inkDim,
                            modifier = if (openArtist != null) Modifier.clickable(onClick = openArtist) else Modifier)
                    }
                    if (shown == PlayerMode.LYRICS) GlassIconButton(Icons.Filled.OpenInFull, "Full-screen lyrics", size = 40.dp) {
                        fullLyrics = true
                    }
                    GlassIconButton(if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        if (liked) "Unlike" else "Like", size = 40.dp, enabled = !saving && !reading,
                        tint = if (liked) glass.glow else null, onClick = like)
                }
                Box(Modifier.weight(1f).fillMaxWidth().fadeEdges()) {
                    if (shown == PlayerMode.LYRICS) LyricsContent(id, response, position, song.mediaMetadata.title?.toString().orEmpty() + " · " + song.mediaMetadata.artist?.toString().orEmpty()) {
                        position = it
                        model.seek(it)
                    } else InlineQueue(model, state)
                }
            }
        }
        BackHandler(enabled = mode != PlayerMode.COVER) { mode = PlayerMode.COVER }
        if (nerd) NerdStats(id) { nerd = false }
        Spacer(Modifier.height(12.dp))
        val duration = state.duration
        ThinSlider(
            fraction = if (duration > 0) (drag ?: position.toFloat()) / duration else 0f,
            enabled = duration > 0,
            onScrub = { model.scrub(song.mediaId, it) },
            onSeek = { drag = it * duration },
            onSeekEnd = { f ->
                position = (f * duration).toLong()
                model.seek(position)
                drag = null
            },
        )
        Row(Modifier.fillMaxWidth()) {
            val times = MaterialTheme.typography.labelMedium
            Text(time(drag?.toLong() ?: position), style = times, color = glass.inkDim)
            Spacer(Modifier.weight(1f))
            val prefs by model.settings.values.collectAsStateWithLifecycle()
            val back = prefs?.skipBackSeconds ?: 10
            val forward = prefs?.skipForwardSeconds ?: 10
            SkipButton("−${back}s", "Back $back seconds") { tick(); model.skip(-back) }
            Spacer(Modifier.width(8.dp))
            SkipButton("+${forward}s", "Forward $forward seconds") { tick(); model.skip(forward) }
            Spacer(Modifier.weight(1f))
            Text("-" + time((duration - (drag?.toLong() ?: position)).coerceAtLeast(0)), style = times, color = glass.inkDim)
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            ModeButton(Icons.Filled.Shuffle, if (state.shuffled) "Shuffle on" else "Shuffle off", state.shuffled) { model.shuffle() }
            PlayerButton(Icons.Filled.SkipPrevious, "Previous", size = 40.dp, tint = glass.ink) { tick(); model.previous() }
            Box(
                Modifier.size(78.dp).shadow(24.dp, CircleShape, ambientColor = glass.glow, spotColor = glass.glow)
                    .clip(CircleShape).background(Color.White)
                    .pressable(haptic = true) { model.toggle() }
                    .semantics { contentDescription = if (state.playing) "Pause" else if (state.failed) "Retry" else "Play" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, Modifier.size(42.dp), tint = Color(0xFF120A0A))
            }
            PlayerButton(Icons.Filled.SkipNext, "Next", size = 40.dp, tint = glass.ink) { tick(); model.next() }
            ModeButton(
                if (state.repeat == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                when (state.repeat) {
                    Player.REPEAT_MODE_ALL -> "Repeat all"
                    Player.REPEAT_MODE_ONE -> "Repeat one"
                    else -> "Repeat off"
                },
                state.repeat != Player.REPEAT_MODE_OFF,
            ) { model.repeat() }
        }
        Spacer(Modifier.height(18.dp))
        // The secondary panels, on one glass pill.
        Row(
            Modifier.fillMaxWidth().height(52.dp).glassFill(CircleShape, strong = true).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            ToolbarItem(Icons.Filled.Lyrics, "Lyrics", mode == PlayerMode.LYRICS) {
                mode = if (mode == PlayerMode.LYRICS) PlayerMode.COVER else PlayerMode.LYRICS
            }
            ToolbarItem(Icons.AutoMirrored.Filled.QueueMusic, "Queue", mode == PlayerMode.QUEUE) {
                mode = if (mode == PlayerMode.QUEUE) PlayerMode.COVER else PlayerMode.QUEUE
            }
            ToolbarItem(Icons.Filled.Groups, "Jam") { model.showJam() }
        }
        Spacer(Modifier.height(12.dp))
    }
    controls?.let { PlaybackControls(model, it) { controls = null } }
    if (sleepPicker) SleepTimerDialog(sleepUntil != null, { sleepPicker = false }) { minutes -> sleepPicker = false; model.sleepIn(minutes) }
    // The lyrics alone, over the cover's mesh, for reading along.
    AnimatedVisibility(fullLyrics, enter = fadeIn(tween(Motion.STANDARD)), exit = fadeOut(tween(Motion.QUICK))) {
        BackHandler { fullLyrics = false }
        Box(Modifier.fillMaxSize()) {
            MeshBackdrop(LocalNowPlayingColors.current, song.mediaId)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)))
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = Dimens.gutter)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.gap)) {
                    Cover(song, Modifier.size(48.dp), Shapes.art)
                    Column(Modifier.weight(1f)) {
                        Text(song.mediaMetadata.title?.toString().orEmpty(), style = MaterialTheme.typography.titleMedium,
                            color = glass.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(song.mediaMetadata.artist?.toString().orEmpty(), style = MaterialTheme.typography.bodySmall,
                            color = glass.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    GlassIconButton(if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        if (state.playing) "Pause" else "Play", size = 40.dp) { tick(); model.toggle() }
                    GlassIconButton(Icons.Filled.CloseFullscreen, "Close full-screen lyrics", size = 40.dp) { fullLyrics = false }
                }
                val response by model.lyrics.collectAsStateWithLifecycle()
                Box(Modifier.weight(1f).fadeEdges()) {
                    LyricsContent(id, response, position, song.mediaMetadata.title?.toString().orEmpty() + " · " + song.mediaMetadata.artist?.toString().orEmpty()) {
                        position = it
                        model.seek(it)
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.ToolbarItem(icon: ImageVector, label: String, selected: Boolean = false, open: () -> Unit) {
    val glass = LocalGlass.current
    val ink = if (selected) glass.page else glass.ink
    Row(
        Modifier.weight(1f).fillMaxHeight().padding(vertical = 5.dp).clip(CircleShape)
            .background(if (selected) glass.ink else Color.Transparent)
            .pressable(onClick = open)
            .semantics { this.selected = selected },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = ink)
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1)
    }
}

/** Which panel the middle of the player shows. */
internal enum class PlayerMode { COVER, LYRICS, QUEUE }

/** "Sleeps in 12 min" under the header while the sleep timer runs; tap to change it. */
@Composable
private fun SleepChip(until: Long, open: () -> Unit) {
    val glass = LocalGlass.current
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(until) { while (true) { now = android.os.SystemClock.elapsedRealtime(); delay(15_000) } }
    val label = if (until == SLEEP_END_OF_SONG) "Sleeps after this song"
        else "Sleeps in ${((until - now) / 60_000L + 1).coerceAtLeast(1)} min"
    Row(Modifier.padding(top = 4.dp).clip(CircleShape).background(glass.fillStrong).clickable(onClick = open)
        .padding(horizontal = 10.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Bedtime, null, Modifier.size(12.dp), tint = glass.glow)
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = glass.ink)
    }
}

/** Pick when playback stops: in a number of minutes, after this song, or never. */
@Composable
private fun SleepTimerDialog(running: Boolean, dismiss: () -> Unit, pick: (Int?) -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Sleep timer") },
        text = {
            Column {
                listOf(15, 30, 45, 60, 90).forEach { minutes ->
                    TextButton(onClick = { pick(minutes) }, modifier = Modifier.fillMaxWidth()) {
                        Text("$minutes minutes", Modifier.fillMaxWidth())
                    }
                }
                TextButton(onClick = { pick(SLEEP_END_OF_SONG.toInt()) }, modifier = Modifier.fillMaxWidth()) {
                    Text("End of this song", Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = { if (running) TextButton(onClick = { pick(null) }) { Text("Turn off") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}

/** A small glass pill that jumps within the song by the seconds on it. */
@Composable
private fun SkipButton(label: String, description: String, onClick: () -> Unit) {
    val glass = LocalGlass.current
    Box(
        Modifier.height(24.dp).clip(CircleShape).background(glass.fillStrong)
            .pressable(onClick = onClick).semantics { contentDescription = description }.padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = MaterialTheme.typography.labelMedium, color = glass.ink) }
}

/** How the song is actually playing: format, quality, network and whether it's a local file. */
@Composable
private fun NerdStats(videoId: String, close: () -> Unit) {
    val glass = LocalGlass.current
    val music = (LocalContext.current.applicationContext as org.ytm.app.core.YtmApplication).music
    val details by music.streamDetails.collectAsStateWithLifecycle()
    val rows by music.downloads.rows.collectAsStateWithLifecycle(initialValue = emptyList())
    val local = rows.firstOrNull { it.videoId == videoId && it.status == org.ytm.app.core.DownloadStatus.DONE }
    val stream = details[videoId]
    val prefs by music.settings.values.collectAsStateWithLifecycle()
    val lines = buildList {
        add("Video ID" to videoId)
        if (local != null) {
            add("Source" to "Downloaded file (offline)")
            local.loudness?.let { add("Loudness" to "%.1f dB".format(it)) }
        } else if (stream != null) {
            add("Source" to if (stream.hls) "HLS stream" else "Progressive stream")
            add("Format" to (stream.mime ?: "unknown"))
            stream.itag?.let { add("itag" to "$it") }
            add("Quality" to stream.quality.name.lowercase() + if (stream.metered) " (mobile data)" else " (Wi-Fi)")
            stream.loudnessDb?.let { add("Loudness" to "%.1f dB".format(it)) }
            add("Resolved in" to "${stream.resolveMs} ms")
        } else add("Source" to "Not resolved yet")
        add("Normalization" to if (prefs?.normalize == true) "on" else "off")
        prefs?.let { if (it.speed != 1f || it.pitch != 1f) add("Speed / pitch" to "%.2f× / %.2f×".format(it.speed, it.pitch)) }
    }
    Column(
        Modifier.fillMaxWidth().padding(bottom = 10.dp).glassFill(Shapes.small, strong = true).clickable(onClick = close)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        lines.forEach { (label, value) ->
            Row {
                Text(label, Modifier.width(110.dp), style = MaterialTheme.typography.labelSmall, color = glass.inkDim)
                Text(value, style = MaterialTheme.typography.labelSmall, color = glass.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
