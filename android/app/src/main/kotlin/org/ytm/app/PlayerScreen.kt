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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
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
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Nightlight
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Whatshot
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
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.Crossfade
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.geometry.Offset
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.animation.core.animate
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.LoadState
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Share
import androidx.compose.ui.platform.LocalContext
import org.ytm.app.core.Links
import org.ytm.app.core.share
import org.ytm.app.playback.toTrack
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
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import org.ytm.app.core.ActionSheetRow
import org.ytm.app.core.ActionSheetTile
import org.ytm.app.core.EqualizerBars
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.LocalNowPlayingColors
import org.ytm.app.core.ThinSlider
import org.ytm.app.core.Motion
import org.ytm.app.core.Shapes
import org.ytm.app.core.SmoothCornerShape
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
internal fun MiniPlayer(model: PlayerModel, sheet: PlayerSheet, layer: CoverLayer, showJamShortcut: Boolean, open: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val jam by model.jam.collectAsStateWithLifecycle()
    val dismissed by model.dismissed.collectAsStateWithLifecycle()
    val glass = LocalGlass.current
    val song = state.current
    val jamLine = jam.code?.let { "Jam · $it · " + if (jam.reconnecting) "Reconnecting" else "${jam.members.size} listening" }
    if (song == null || dismissed) {
        if (!showJamShortcut) return
        // With nothing playing (or the mini player swiped away) there's no Now Playing to open, so Jam needs its own way in.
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
    val shiftState = animateFloatAsState(drag, tween(Motion.QUICK), label = "swipe")
    val shift by shiftState
    // How far it's pulled down to be swiped away, in px.
    val dropState = remember(song.mediaId) { mutableFloatStateOf(0f) }
    var drop by dropState
    val dismissAt = with(density) { PlayerMotion.MINI_DISMISS_DISTANCE.toPx() }
    val fadeAt = with(density) { PlayerMotion.MINI_DISMISS_FADE.toPx() }
    val flick = with(density) { PlayerMotion.MINI_DISMISS_VELOCITY.dp.toPx() }
    // A guest's player follows the host's, so a guest can't stop it.
    val canDismiss = !jam.guest
    // The cover is drawn by the shared cover layer, so it follows the swipes from there.
    DisposableEffect(layer, shiftState, dropState) {
        layer.miniSwipe = { shiftState.value }
        layer.miniDrop = { dropState.floatValue }
        onDispose {
            layer.miniSwipe = { 0f }
            layer.miniDrop = { 0f }
        }
    }
    Box(
        Modifier.fillMaxWidth().height(60.dp)
            .graphicsLayer {
                translationY = drop
                alpha = (1f - drop / fadeAt).coerceIn(0f, 1f)
            }
            .glassSurface(CircleShape, tint = glass.glow, strong = true)
            // Drag up to open Now Playing with the finger; drag down to stop the music and put the mini player away.
            .draggable(
                rememberDraggableState { delta ->
                    if (canDismiss && sheet.progress <= 0f && (drop > 0f || delta > 0f)) drop = (drop + delta).coerceAtLeast(0f)
                    else sheet.dragBy(delta)
                },
                Orientation.Vertical,
                onDragStopped = { velocity ->
                    when {
                        drop <= 0f -> sheet.settle(velocity)
                        (drop > dismissAt && velocity > -flick) || (velocity > flick && drop > dismissAt / 3f) -> {
                            tick()
                            animate(drop, fadeAt, velocity, tween(Motion.QUICK)) { value, _ -> drop = value }
                            model.dismiss()
                        }
                        else -> animate(drop, 0f, velocity, spring(stiffness = Spring.StiffnessMediumLow)) { value, _ -> drop = value }
                    }
                },
            )
            // Swipe sideways to skip, as on the cover in Now Playing.
            .pointerInput(song.mediaId) {
                val threshold = with(density) { PlayerMotion.MINI_SKIP_DISTANCE.toPx() }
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
            .semantics {
                contentDescription = "Now playing: ${song.mediaMetadata.title}. Open player"
                if (canDismiss) customActions = listOf(CustomAccessibilityAction("Stop and hide player") { model.dismiss(); true })
            },
    ) {
        // The cover's slot sits outside the swiping row: the cover layer adds the swipe itself.
        Box(Modifier.align(Alignment.CenterStart).padding(start = 10.dp).size(42.dp).coverSlot(layer, CoverSlot.MINI))
        Row(
            Modifier.fillMaxSize().padding(start = 10.dp, end = 6.dp)
                .graphicsLayer {
                    translationX = shift * PlayerMotion.MINI_SWIPE_FOLLOW
                    alpha = 1f - (kotlin.math.abs(shift) / 600f).coerceAtMost(0.5f)
                },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Spacer(Modifier.size(42.dp))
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
internal fun PlayerScreen(
    model: PlayerModel,
    sheet: PlayerSheet,
    layer: CoverLayer,
    onOpenCarMode: () -> Unit = {},
    onOpenStandByMode: () -> Unit = {},
    close: () -> Unit,
) = NowPlayingTheme {
    val state by model.state.collectAsStateWithLifecycle()
    val preferences by model.settings.values.collectAsStateWithLifecycle()
    val tapToToggle = preferences?.tapToToggle == true
    val glass = LocalGlass.current
    val song = state.current
    var mode by rememberSaveable { mutableStateOf(PlayerMode.COVER) }
    var fullLyrics by rememberSaveable { mutableStateOf(false) }
    // A lyric story card being made, from this line of the lyrics (see StoryCardSheet).
    var cardLine by remember { mutableStateOf<Int?>(null) }
    var sleepPicker by remember { mutableStateOf(false) }
    var nerd by rememberSaveable { mutableStateOf(false) }
    val sleepUntil by model.sleepTimer.collectAsStateWithLifecycle()
    val sleepMinutes by model.sleepMinutes.collectAsStateWithLifecycle()
    val sleepSongs by model.sleepSongs.collectAsStateWithLifecycle()
    val heatmapEntry by model.heatmap.collectAsStateWithLifecycle()
    val sleepFade by model.sleepFade.collectAsStateWithLifecycle()
    val jam by model.jam.collectAsStateWithLifecycle()
    var options by remember { mutableStateOf(false) }
    var snoozing by remember { mutableStateOf(false) }
    var savingSession by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf<AudioControls?>(null) }
    val tick = rememberTick()
    val context = LocalContext.current
    val openTargetMenu = LocalOpenTarget.current
    // Now Playing is always dark, so its status bar icons are light even in the light theme.
    val view = LocalView.current
    // Only while the player covers most of the screen, so a short drag doesn't flip them.
    val covering by remember { derivedStateOf { sheet.progress > 0.5f } }
    DisposableEffect(view, covering) {
        if (!covering) return@DisposableEffect onDispose {}
        val window = (view.context as? android.app.Activity)?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        val before = bars?.isAppearanceLightStatusBars
        bars?.isAppearanceLightStatusBars = false
        onDispose { before?.let { bars.isAppearanceLightStatusBars = it } }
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
    val lyricSong = listOfNotNull(song.mediaMetadata.title, song.mediaMetadata.artist).joinToString(" · ")
    val showingWords = covering && (mode != PlayerMode.QUEUE || fullLyrics || cardLine != null)
    DisposableEffect(model, showingWords) {
        model.showLyrics(showingWords)
        onDispose { model.showLyrics(false) }
    }
    val response by model.lyrics.collectAsStateWithLifecycle()
    val lyricAddOns = rememberLyricsAddOns(model, id)
    val syncedLyrics = (response?.takeIf { it.first == id }?.second as? LoadState.Ready)
        ?.value?.lines?.isNotEmpty() == true
    val lyricPosition = remember(song.mediaId) { mutableLongStateOf(model.position()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val karaokeVisible = fullLyrics || mode == PlayerMode.LYRICS || cardLine != null
    LaunchedEffect(song.mediaId, showingWords, karaokeVisible, syncedLyrics, state.advancing, state.position, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            lyricPosition.longValue = model.position()
            if (showingWords && syncedLyrics && state.advancing) {
                if (karaokeVisible) {
                    // Word-by-word karaoke needs frame-accurate sync on Media3's clock.
                    while (true) withFrameNanos { lyricPosition.longValue = model.position() }
                } else {
                    // Compact 1-line inline preview under the cover only needs 4 Hz updates (saves 120 Hz GPU/CPU wakeups).
                    while (true) {
                        delay(250)
                        lyricPosition.longValue = model.position()
                    }
                }
            }
        }
    }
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
    val swipeShown = animateFloatAsState(swipe, spring(stiffness = Spring.StiffnessMediumLow), label = "swipe")
    val playerPrefs by model.settings.values.collectAsStateWithLifecycle()
    val animatedCanvasOn = (playerPrefs?.animatedCanvas ?: true) && glass.motion && state.playing
    val breatheScale = if (animatedCanvasOn) {
        val infinite = androidx.compose.animation.core.rememberInfiniteTransition(label = "canvasBreathe")
        infinite.animateFloat(
            initialValue = 1f,
            targetValue = 1.032f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = androidx.compose.animation.core.tween(4200, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
            ),
            label = "breathe",
        ).value
    } else 1f
    val coverScale = animateFloatAsState(if (state.playing) breatheScale else PlayerMotion.PAUSED_SCALE, PlayerMotion.pauseSpring, label = "cover")
    // The cover shrinking into the lyrics or queue header (1) and growing back (0).
    val panel = remember { Animatable(if (mode == PlayerMode.COVER) 0f else 1f) }
    LaunchedEffect(mode) { panel.animateTo(if (mode == PlayerMode.COVER) 0f else 1f, PlayerMotion.panelSpring()) }
    // Lyrics or the queue, kept while the cover grows back over them.
    var lastPanel by remember { mutableStateOf(if (mode == PlayerMode.COVER) PlayerMode.LYRICS else mode) }
    LaunchedEffect(mode) { if (mode != PlayerMode.COVER) lastPanel = mode }
    val panelKind = if (mode != PlayerMode.COVER) mode else lastPanel
    val coverShown by remember { derivedStateOf { mode == PlayerMode.COVER || panel.value < 1f } }
    val panelShown by remember { derivedStateOf { mode != PlayerMode.COVER || panel.value > 0f } }
    // The full-screen lyrics fade over the cover, so the cover layer fades with them.
    val veil = animateFloatAsState(if (fullLyrics) 1f else 0f,
        tween(if (fullLyrics) Motion.STANDARD else Motion.QUICK), label = "veil")
    // The cover is one layer above the sheet (SharedCover); hand it what moves it here.
    // The states are remembered, so handing them over once is enough.
    DisposableEffect(layer) {
        layer.panel = { panel.value }
        layer.pausedScale = { coverScale.value }
        layer.swipe = { swipeShown.value }
        layer.veil = { veil.value }
        onDispose { layer.reset() }
    }
    // Controls fold away while you read ahead in the lyrics, and come back when you scroll
    // back, pull past either end, press Back, or leave the lyrics.
    var controlsHidden by remember { mutableStateOf(false) }
    LaunchedEffect(mode) { if (mode != PlayerMode.LYRICS) controlsHidden = false }
    val inLyrics by rememberUpdatedState(mode == PlayerMode.LYRICS)
    val hideAfter = with(density) { PlayerMotion.CONTROLS_HIDE_SCROLL.toPx() }
    val lyricsScroll = remember(hideAfter) {
        object : NestedScrollConnection {
            var ahead = 0f
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!inLyrics || source != NestedScrollSource.UserInput) return Offset.Zero
                when {
                    consumed.y < 0f -> {
                        ahead -= consumed.y
                        if (ahead > hideAfter) controlsHidden = true
                    }
                    consumed.y > 0f -> { ahead = 0f; controlsHidden = false }
                }
                // Past the end, or down at the top: show the controls; at the top that pull
                // stops here rather than closing the player while they're hidden.
                if (controlsHidden && available.y != 0f) {
                    ahead = 0f
                    controlsHidden = false
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }
        }
    }
    Column(
        Modifier.fillMaxSize()
            // The controls come in over the last stretch of the open, and leave first on the way down.
            .graphicsLayer { alpha = fraction(sheet.progress, PlayerMotion.CONTROLS_IN_FROM, 1f) }
            // Drag down to close, with the finger; lists inside scroll first (see PlayerSheet.nestedScroll).
            .sheetDrag(sheet)
            .systemBarsPadding().padding(horizontal = Dimens.gutter),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The album, found by name when the song didn't come with a link to it; closes the player first.
        var findingAlbum by remember(song.mediaId) { mutableStateOf(false) }
        val openAlbum: (() -> Unit)? = if (song.mediaMetadata.albumTitle.isNullOrBlank() &&
            song.mediaMetadata.extras?.getString("albumId").isNullOrBlank()) null else ({
            if (!findingAlbum) {
                findingAlbum = true
                scope.launch {
                    try {
                        val album = model.albumOf(song)
                        if (album == null) model.messages.emit("Couldn't find this song's album.")
                        else { close(); openTargetMenu(Target.Album(album)) }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { model.messages.emit(e.readableMessage()) }
                    finally { findingAlbum = false }
                }
            }
        })
        var casting by remember { mutableStateOf(false) }
        var abBookmarks by remember { mutableStateOf(false) }
        val abState by org.ytm.app.playback.AbLoop.state.collectAsStateWithLifecycle()
        val audioOutput by (context.applicationContext as org.ytm.app.core.YtmApplication)
            .music.activeAudioOutput.collectAsStateWithLifecycle()
        val outputIcon = when (audioOutput) {
            org.ytm.app.core.AudioOutputProfile.BLUETOOTH -> Icons.Filled.BluetoothAudio
            org.ytm.app.core.AudioOutputProfile.WIRED -> Icons.Filled.Headphones
            else -> Icons.Filled.Cast
        }
        val outputDesc = when (audioOutput) {
            org.ytm.app.core.AudioOutputProfile.BLUETOOTH -> "Bluetooth audio · Cast"
            org.ytm.app.core.AudioOutputProfile.WIRED -> "Headphones · Cast"
            else -> "Cast to Wi-Fi speaker"
        }
        Box(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp)) {
            GlassIconButton(
                Icons.Filled.KeyboardArrowDown,
                "Close",
                modifier = Modifier.align(Alignment.CenterStart),
                size = 40.dp,
                onClick = close,
            )
            // "Playing from" the album: tap it to open the album. Symmetric horizontal padding keeps it dead-center.
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 104.dp)
                    .then(if (openAlbum != null) Modifier.clip(CircleShape).clickable(onClick = openAlbum) else Modifier),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("PLAYING FROM", style = MaterialTheme.typography.labelSmall, color = glass.inkDim)
                Text(song.mediaMetadata.albumTitle?.toString() ?: "Your queue", style = MaterialTheme.typography.labelLarge,
                    color = glass.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                sleepUntil?.let { until ->
                    SleepChip(sleepTimerLabel(until, sleepSongs, sleepFade < 1f)) { sleepPicker = true }
                }
            }
            Row(
                modifier = Modifier.align(Alignment.CenterEnd),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassIconButton(
                    icon = outputIcon,
                    description = outputDesc,
                    size = 40.dp,
                    tint = if (audioOutput != org.ytm.app.core.AudioOutputProfile.SPEAKER) glass.glow else null,
                ) { casting = true }
                GlassIconButton(Icons.Filled.MoreHoriz, "Playback options", size = 40.dp) { options = true }
            }
        }
        if (options) {
            val karaoke by org.ytm.app.playback.Karaoke.level.collectAsStateWithLifecycle()
            val cardLyrics = (model.lyrics.value?.takeIf { it.first == id }?.second as? org.ytm.app.core.LoadState.Ready)?.value
            ModalBottomSheet(
                onDismissRequest = { options = false },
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
                        Cover(song, Modifier.size(56.dp), Shapes.art)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                song.mediaMetadata.title?.toString().orEmpty(),
                                style = MaterialTheme.typography.titleMedium,
                                color = glass.ink,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                song.mediaMetadata.artist?.toString().orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = glass.inkDim,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ActionSheetTile(Icons.Filled.Groups, "Jam", Modifier.weight(1f), highlighted = jam.code != null) {
                            options = false
                            model.showJam()
                        }
                        ActionSheetTile(Icons.Filled.Equalizer, "EQ", Modifier.weight(1f)) {
                            options = false
                            controls = AudioControls.EQUALIZER
                        }
                        ActionSheetTile(
                            Icons.Filled.Bedtime,
                            if (sleepUntil != null) "Timer · on" else "Timer",
                            Modifier.weight(1f),
                            highlighted = sleepUntil != null,
                        ) {
                            options = false
                            sleepPicker = true
                        }
                        ActionSheetTile(Icons.Filled.Share, "Share", Modifier.weight(1f)) {
                            options = false
                            share(context, song.mediaMetadata.title?.toString().orEmpty(), Links.song(id))
                        }
                    }
                    HorizontalDivider(color = glass.hairline, modifier = Modifier.padding(bottom = 4.dp))
                    org.ytm.app.core.LocalAboutSong.current?.let { openAbout ->
                        ActionSheetRow(
                            Icons.Filled.Info,
                            "About this song & artist",
                            {
                                options = false
                                close()
                                openAbout(song.toTrack())
                            },
                            subtitle = "Artist socials, Instagram posts & credits",
                        )
                    }
                    ActionSheetRow(Icons.Filled.Speed, "Sound effects & speed", { options = false; controls = AudioControls.SPEED })
                    ActionSheetRow(
                        Icons.Filled.Repeat,
                        if (abState.videoId == id && abState.active) "A–B loop (active) & bookmarks" else "A–B loop & bookmarks",
                        { options = false; abBookmarks = true },
                    )
                    ActionSheetRow(
                        Icons.Filled.Mic,
                        if (karaoke > 0f) "Karaoke · ${(karaoke * 100).toInt()}%" else "Karaoke",
                        { options = false; controls = AudioControls.KARAOKE },
                    )
                    ActionSheetRow(Icons.Filled.Radio, "Start radio", { options = false; model.radio(song.toTrack()) })
                    ActionSheetRow(Icons.Filled.Cast, "Cast to Wi-Fi speaker", { options = false; casting = true })
                    ActionSheetRow(Icons.Filled.DirectionsCar, "Driving mode", { options = false; onOpenCarMode() })
                    ActionSheetRow(Icons.Filled.Nightlight, "StandBy / Desk clock", { options = false; onOpenStandByMode() })
                    val bestPartMs = heatmapEntry?.takeIf { it.first == id }?.second?.bestPartMs?.toLong()?.takeIf { it > 0L }
                    if (bestPartMs != null) {
                        ActionSheetRow(Icons.Filled.Whatshot, "Jump to best part (${time(bestPartMs)})", {
                            options = false
                            tick()
                            position = bestPartMs
                            model.seek(bestPartMs)
                        })
                    }
                    ActionSheetRow(Icons.Filled.Snooze, "Snooze…", { options = false; snoozing = true })
                    ActionSheetRow(Icons.Filled.Lyrics, "Full-screen lyrics", { options = false; fullLyrics = true })
                    if (cardLyrics != null) {
                        ActionSheetRow(Icons.Filled.Movie, "Lyric card", {
                            options = false
                            val timed = cardLyrics.lines.sortedBy { it.startMs }
                            cardLine = timed.indexOfLast { it.startMs.toLong() <= position }.coerceAtLeast(0)
                        })
                    }
                    ActionSheetRow(
                        Icons.Filled.Info,
                        if (nerd) "Hide stats for nerds" else "Stats for nerds",
                        { options = false; nerd = !nerd },
                    )
                    val sheetExtras = song.mediaMetadata.extras
                    val artistIds = sheetExtras?.getStringArray("artistIds").orEmpty()
                    sheetExtras?.getStringArray("artistNames").orEmpty().forEachIndexed { i, name ->
                        val artist = artistIds.getOrNull(i)?.takeIf { it.isNotBlank() } ?: return@forEachIndexed
                        ActionSheetRow(Icons.Filled.Person, "Go to $name", {
                            options = false
                            close()
                            openTargetMenu(Target.Artist(artist))
                        })
                    }
                    openAlbum?.let { open ->
                        ActionSheetRow(Icons.Filled.Album, "Go to album", { options = false; open() })
                    }
                }
            }
        }
        if (casting) {
            val musicRepo = (context.applicationContext as org.ytm.app.core.YtmApplication).music
            LanCastSheet(music = musicRepo, model = model, currentSong = song, onDismiss = { casting = false })
        }
        if (abBookmarks) {
            AbLoopBookmarksSheet(
                videoId = id,
                currentPositionMs = position,
                extras = model.trackExtras,
                onSeek = { targetMs ->
                    position = targetMs
                    model.seek(targetMs)
                },
                onMessage = { msg -> scope.launch { model.messages.emit(msg) } },
                onDismiss = { abBookmarks = false },
            )
        }
        val openTarget = LocalOpenTarget.current
        val extras = song.mediaMetadata.extras
        val artistId = extras?.getStringArray("artistIds")?.firstOrNull { !it.isNullOrBlank() }
        val like: () -> Unit = {
            saving = true
            tick()
            scope.launch {
                try {
                    val wanted = !liked
                    val sent = model.like(id, wanted)
                    liked = wanted
                    if (!sent) model.messages.emit("Saved on this phone. It syncs when you're back online.")
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { model.messages.emit(e.readableMessage()) }
                finally { saving = false }
            }
        }
        // The title opens its album and the artist their page, closing the player first.
        val openArtist = artistId?.let { { close(); openTarget(Target.Artist(it)) } }
        // The cover's view and the lyrics or queue panel share this space; [panel] moves
        // between them while the cover layer shrinks into the panel's header and back.
        Box(Modifier.weight(1f).fillMaxWidth().nestedScroll(sheet.nestedScroll)) {
            if (coverShown) Column(
                Modifier.fillMaxSize().graphicsLayer { alpha = 1f - fraction(panel.value, 0f, PlayerMotion.COVER_CONTENT_GONE_AT) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Measure the title/artist row first, then fit the cover and optional lyric preview
                // in the remaining space so the artist subtitle is never clipped when lyrics appear.
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(top = 10.dp, bottom = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    // The cover's slot: the shared cover layer draws it here, with the swipe and pause scale.
                    Box(
                        Modifier
                            .weight(1f, fill = false)
                            .layout { measurable, constraints ->
                                val side = nowPlayingCoverSidePx(
                                    availableWidthPx = constraints.maxWidth,
                                    availableHeightPx = constraints.maxHeight,
                                    maxSidePx = 440.dp.roundToPx(),
                                )
                                val placeable = measurable.measure(Constraints.fixed(side, side))
                                layout(side, side) { placeable.place(0, 0) }
                            }
                            .coverSlot(layer, CoverSlot.FULL)
                            // Swipe the cover sideways to skip.
                            .pointerInput(song.mediaId) {
                                val threshold = with(density) { PlayerMotion.FULL_SKIP_DISTANCE.toPx() }
                                detectHorizontalDragGestures(
                                    onDragEnd = {
                                        if (swipe < -threshold) { tick(); model.next() }
                                        else if (swipe > threshold) { tick(); model.previous() }
                                        swipe = 0f
                                    },
                                    onDragCancel = { swipe = 0f },
                                ) { change, delta -> change.consume(); swipe += delta }
                            }
                            // Double-tap the right half to jump forward, the left half to jump back;
                            // taps in quick succession add up, as on a video. With "Tap the playing
                            // song to pause" on, a single tap pauses or resumes.
                            .pointerInput(song.mediaId, tapToToggle) {
                                detectTapGestures(onTap = if (tapToToggle) ({ _: Offset -> tick(); model.toggle() }) else null, onDoubleTap = { at ->
                                    val forward = at.x > size.width / 2f
                                    val prefs = model.settings.current
                                    val seconds = if (forward) prefs.skipForwardSeconds else prefs.skipBackSeconds
                                    tick()
                                    model.skip(if (forward) seconds else -seconds)
                                    val now = android.os.SystemClock.elapsedRealtime()
                                    val last = layer.seekHint
                                    val total = if (last != null && last.forward == forward && now - last.at < 1_200) last.seconds + seconds else seconds
                                    layer.seekHint = SeekHint(forward, total, now)
                                })
                            },
                    )
                    // The line being sung, between the cover and the title; tap for all the lyrics.
                    LyricPreview(id, response, lyricPosition, offsetMs = lyricAddOns.offsetMs, modifier = Modifier.padding(top = 14.dp)) { mode = PlayerMode.LYRICS }
                }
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
            }
            if (panelShown) Column(
                // Lyrics or the queue come in a beat after the cover starts to shrink.
                Modifier.fillMaxSize().graphicsLayer { alpha = fraction(panel.value, PlayerMotion.PANEL_CONTENT_IN_FROM, 1f) },
            ) {
                // The cover shrinks into a header and the lyrics or queue take its place (BitChord's inline panels).
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.gap)) {
                    // The header's cover slot; tap the cover to grow it back.
                    Box(Modifier.size(60.dp).coverSlot(layer, CoverSlot.HEADER).pressable { mode = PlayerMode.COVER })
                    Column(Modifier.weight(1f)) {
                        Text(song.mediaMetadata.title?.toString().orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium, color = glass.ink,
                            modifier = if (openAlbum != null) Modifier.clickable(onClick = openAlbum) else Modifier)
                        Text(song.mediaMetadata.artist?.toString().orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium, color = glass.inkDim,
                            modifier = if (openArtist != null) Modifier.clickable(onClick = openArtist) else Modifier)
                    }
                    if (panelKind == PlayerMode.LYRICS) GlassIconButton(Icons.Filled.OpenInFull, "Full-screen lyrics", size = 40.dp) {
                        fullLyrics = true
                    }
                    // With the queue open: keep this listening session as a playlist.
                    if (panelKind == PlayerMode.QUEUE) GlassIconButton(Icons.Filled.LibraryAdd, "Save this session as a playlist", size = 40.dp) {
                        savingSession = true
                    }
                    GlassIconButton(if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        if (liked) "Unlike" else "Like", size = 40.dp, enabled = !saving && !reading,
                        tint = if (liked) glass.glow else null, onClick = like)
                }
                // Between lyrics and the queue the cover stays put and only the content swaps.
                Crossfade(panelKind, Modifier.weight(1f).fillMaxWidth().nestedScroll(lyricsScroll), tween(Motion.STANDARD), label = "panel") { shown ->
                    if (shown == PlayerMode.LYRICS) LyricsContent(id, response, lyricPosition, lyricSong, playing = state.playing, togglePlay = model::toggle, addOns = lyricAddOns, card = { cardLine = it }) {
                        position = it
                        model.seek(it)
                    } else Box(Modifier.fillMaxSize().fadeEdges()) { InlineQueue(model, state) }
                }
            }
        }
        BackHandler(enabled = mode != PlayerMode.COVER) { mode = PlayerMode.COVER }
        // Back first brings hidden controls back, then leaves the lyrics.
        BackHandler(enabled = controlsHidden) { controlsHidden = false }
        if (nerd) NerdStats(id) { nerd = false }
        if (snoozing) org.ytm.app.core.SnoozeDialog(song.toTrack()) { snoozing = false }
        if (savingSession) SaveSessionDialog(model, song.toTrack()) { savingSession = false }
        cardLine?.let { line ->
            val ready = (response?.takeIf { it.first == id }?.second as? org.ytm.app.core.LoadState.Ready)?.value
            if (ready == null) cardLine = null
            else StoryCardSheet(song, ready, line) { cardLine = null }
        }
        // Reading lyrics folds the controls away so the words get the whole sheet.
        AnimatedVisibility(
            !controlsHidden,
            enter = expandVertically(tween(Motion.STANDARD, easing = Motion.easeOut), expandFrom = Alignment.Top) + fadeIn(tween(Motion.STANDARD)),
            exit = shrinkVertically(tween(Motion.STANDARD, easing = Motion.easeOut), shrinkTowards = Alignment.Top) + fadeOut(tween(Motion.QUICK)),
        ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(12.dp))
        val duration = state.duration
        val activeHeatmap = heatmapEntry?.takeIf { it.first == id }?.second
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
            // The song's own colour, lifted toward white to stand out on its cover-coloured backdrop.
            color = androidx.compose.ui.graphics.lerp(glass.glow, Color.White, 0.35f),
            heatmap = activeHeatmap?.points?.takeIf { it.size >= 5 && duration > 0L },
        )
        var showAudioInfo by remember { mutableStateOf(false) }
        if (showAudioInfo) {
            AudioInfoSheet(model = model, onDismiss = { showAudioInfo = false })
        }
        // Floating scrub timestamp bubble above the slider while dragging
        Box(Modifier.fillMaxWidth()) {
            androidx.compose.animation.AnimatedVisibility(
                visible = drag != null && duration > 0L,
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Box(
                    Modifier.clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.16f))
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(
                        time((drag ?: position.toFloat()).toLong()),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val times = MaterialTheme.typography.labelMedium
            Text(time(drag?.toLong() ?: position), style = times, color = glass.inkDim)
            Spacer(Modifier.weight(1f))
            val prefs by model.settings.values.collectAsStateWithLifecycle()
            val back = prefs?.skipBackSeconds ?: 10
            val forward = prefs?.skipForwardSeconds ?: 10
            SkipButton("−${back}s", "Back $back seconds") { tick(); model.skip(-back) }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
                    .clickable { showAudioInfo = true }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                val badge = buildString {
                    append(if (prefs?.quality == uniffi.ytm_ffi.StreamQuality.HIGH) "HQ" else "STD")
                    if (prefs?.normalize == true) append(" · ${prefs?.loudnessTargetLufs ?: -14} LUFS")
                    if (prefs?.monoAudio == true) append(" · MONO")
                }
                Text(badge, style = MaterialTheme.typography.labelSmall, color = glass.inkDim)
            }
            Spacer(Modifier.width(8.dp))
            SkipButton("+${forward}s", "Forward $forward seconds") { tick(); model.skip(forward) }
            Spacer(Modifier.weight(1f))
            Text("-" + time((duration - (drag?.toLong() ?: position)).coerceAtLeast(0)), style = times, color = glass.inkDim)
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            ModeButton(Icons.Filled.Shuffle, if (state.shuffled) "Shuffle on" else "Shuffle off", state.shuffled) { model.shuffle() }
            PlayerButton(Icons.Filled.SkipPrevious, "Previous", size = 40.dp, tint = glass.ink) { tick(); model.previous() }
            val playCorner by animateDpAsState(
                targetValue = if (state.playing) 22.dp else 39.dp,
                animationSpec = Motion.fastSpatial(glass.motion),
                label = "playShape",
            )
            val playShape = SmoothCornerShape(playCorner)
            Box(
                Modifier.size(78.dp).shadow(24.dp, playShape, ambientColor = glass.glow, spotColor = glass.glow)
                    .clip(playShape).background(Color.White)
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
        // In a Jam, reactions for everyone to see.
        if (jam.canReact) ReactionBar(Modifier.padding(bottom = 10.dp))
        // Live compact countdown badge on the Timer toolbar pill when a sleep timer is active.
        var timerTick by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
        LaunchedEffect(sleepUntil) {
            if (sleepUntil == null || sleepUntil == org.ytm.app.playback.SleepTimer.END_OF_SONG) return@LaunchedEffect
            while (true) {
                timerTick = android.os.SystemClock.elapsedRealtime()
                delay(15_000L)
            }
        }
        val timerPillLabel = remember(sleepUntil, sleepSongs, sleepFade, timerTick) {
            val until = sleepUntil ?: return@remember "Timer"
            when {
                sleepFade < 1f -> "Fading"
                until == org.ytm.app.playback.SleepTimer.END_OF_SONG -> if (sleepSongs > 1) "${sleepSongs}sng" else "End"
                else -> {
                    val leftMs = (until - timerTick).coerceAtLeast(0L)
                    val mins = ((leftMs + 59_999L) / 60_000L).toInt()
                    if (mins <= 1) "<1m" else "${mins}m"
                }
            }
        }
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
            ToolbarItem(Icons.Filled.Bedtime, timerPillLabel, sleepUntil != null) { sleepPicker = true }
            ToolbarItem(Icons.Filled.Groups, "Jam") { model.showJam() }
        }
        }
        }
        Spacer(Modifier.height(12.dp))
    }
    controls?.let { PlaybackControls(model, it) { controls = null } }
    if (sleepPicker) SleepTimerSheet(
        sleepUntil, sleepMinutes, sleepSongs, sleepFade < 1f, preferences?.lastSleepMinutes,
        shakeToExtend = preferences?.shakeToExtendSleep ?: true,
        onShakeToExtend = { enabled -> scope.launch { model.settings.shakeToExtendSleep(enabled) } },
        close = { sleepPicker = false }, setMinutes = model::sleepIn,
        setSongs = model::sleepAfterSongs, extend = { model.sleepLonger(10) },
    )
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
                Box(Modifier.weight(1f)) {
                    LyricsContent(id, response, lyricPosition, lyricSong, playing = state.playing, togglePlay = model::toggle, addOns = lyricAddOns, card = { cardLine = it }) {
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

/**
 * Square side length for Now Playing's cover slot: fills available width up to [maxSidePx]
 * when vertical space allows, and shrinks to fit [availableHeightPx] otherwise so the lyric
 * preview and title/artist row stay visible.
 */
internal fun nowPlayingCoverSidePx(availableWidthPx: Int, availableHeightPx: Int, maxSidePx: Int): Int =
    minOf(availableWidthPx, availableHeightPx, maxSidePx).coerceAtLeast(0)

/** "Sleeps in 12 min" under the header while the sleep timer runs; tap to change it. */
@Composable
private fun SleepChip(label: String, open: () -> Unit) {
    val glass = LocalGlass.current
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(CircleShape).pressable(onClick = open),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.heightIn(min = 28.dp).clip(CircleShape).background(glass.fillStrong)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Bedtime, null, Modifier.size(14.dp), tint = glass.glow)
            Spacer(Modifier.width(4.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = glass.ink)
        }
    }
}

/** A small glass pill that jumps within the song by the seconds on it. */
@Composable
private fun SkipButton(label: String, description: String, onClick: () -> Unit) {
    val glass = LocalGlass.current
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(CircleShape).pressable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.height(24.dp).clip(CircleShape).background(glass.fillStrong).padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) { Text(label, style = MaterialTheme.typography.labelMedium, color = glass.ink) }
    }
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

@Composable
private fun AudioInfoSheet(model: PlayerModel, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val glass = LocalGlass.current
    val repo = (LocalContext.current.applicationContext as org.ytm.app.core.YtmApplication).music
    val prefs by model.settings.values.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    val activeOutput by model.activeAudioOutput.collectAsStateWithLifecycle()
    val details by repo.streamDetails.collectAsStateWithLifecycle()
    val current = state.current
    val id = current?.mediaId?.substringBefore('/').orEmpty()
    val stream = details[id]
    val sourceLabel = when {
        id.startsWith("local:") -> "Local file on device"
        stream != null -> "${if (stream.hls) "HLS" else "Progressive"} · ${stream.mime ?: "audio"}" +
            (stream.itag?.let { " · itag $it" } ?: "")
        id.startsWith("sp:t:") -> "Spotify matched stream"
        else -> "Stream / cache"
    }
    org.ytm.app.core.TaraneSheet(
        title = "Audio Info",
        subtitle = current?.mediaMetadata?.title?.toString() ?: "Current track",
        icon = Icons.Filled.Equalizer,
        onDismiss = onDismiss,
    ) {
        org.ytm.app.core.StyledCard(Modifier.fillMaxWidth()) {
            Text("Source: $sourceLabel", style = MaterialTheme.typography.bodyMedium, color = glass.ink)
            Text("Output route: ${activeOutput.label}", style = MaterialTheme.typography.bodyMedium, color = glass.inkDim)
            stream?.loudnessDb?.let {
                Text("Track loudness: %+.1f dB".format(it), style = MaterialTheme.typography.bodyMedium, color = glass.inkDim)
            }
            Text(
                "Stream tier: ${if (prefs?.quality == uniffi.ytm_ffi.StreamQuality.HIGH) "High quality (best available)" else "Standard (balanced)"}",
                style = MaterialTheme.typography.bodyMedium,
                color = glass.inkDim,
            )
            Text(
                "Loudness normalization: ${if (prefs?.normalize == true) "On · Target ${prefs?.loudnessTargetLufs ?: -14} LUFS" else "Off"}",
                style = MaterialTheme.typography.bodyMedium,
                color = glass.inkDim,
            )
            Text(
                "DSP: Width ${"%.0f%%".format((prefs?.stereoWidth ?: 1f) * 100f)} · Crossfeed ${"%.0f%%".format((prefs?.crossfeed ?: 0f) * 100f)}" +
                    (if (prefs?.nightMode == true) " · Night Mode" else "") +
                    (if (prefs?.spatial8d == true) " · 8D" else ""),
                style = MaterialTheme.typography.bodySmall,
                color = glass.inkDim,
            )
        }
        org.ytm.app.core.StyledCard(Modifier.fillMaxWidth()) {
            org.ytm.app.core.GlassSwitchRow(
                title = "Mono audio",
                subtitle = "Mix left & right channels (ideal for single-earbud listening)",
                checked = prefs?.monoAudio == true,
            ) { on ->
                scope.launch { model.settings.monoAudio(on) }
            }
            org.ytm.app.core.GlassSwitchRow(
                title = "Night mode",
                subtitle = "Soft dynamic compressor for late-night listening",
                checked = prefs?.nightMode == true,
            ) { on ->
                scope.launch { model.settings.nightMode(on) }
            }
        }
        org.ytm.app.core.GlowButton("Done", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
    }
}
