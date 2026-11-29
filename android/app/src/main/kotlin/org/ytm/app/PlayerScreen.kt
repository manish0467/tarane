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
import org.ytm.app.core.Motion
import org.ytm.app.core.Shapes
import org.ytm.app.core.glassSurface
import org.ytm.app.core.pressable
import org.ytm.app.core.rememberTick
import org.ytm.app.core.Dimens
import org.ytm.app.core.readableMessage

@Composable
private fun Cover(song: MediaItem, modifier: Modifier, shape: Shape = Corners.art) {
    AsyncImage(song.mediaMetadata.artworkUri, null,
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
    action: () -> Unit,
) {
    IconButton(onClick = action, enabled = enabled) {
        Icon(image, label, Modifier.size(size),
            tint = if (selected) MaterialTheme.colorScheme.primary else LocalContentColor.current)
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
            Cover(song, Modifier.size(42.dp), Shapes.art)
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

/** The cover, blurred and darkened behind Now Playing (a plain accent wash before Android 12). */
@Composable
private fun Backdrop(song: MediaItem) {
    val accent = MaterialTheme.colorScheme.primary
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (Build.VERSION.SDK_INT >= 31) {
            AsyncImage(song.mediaMetadata.artworkUri, null, Modifier.fillMaxSize().blur(80.dp).alpha(0.55f),
                contentScale = ContentScale.Crop)
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
            accent.copy(alpha = 0.30f), Color.Black.copy(alpha = 0.35f), Color.Black.copy(alpha = 0.85f),
        ))))
    }
}

private fun time(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerScreen(model: PlayerModel, close: () -> Unit) = NowPlayingTheme { Surface(color = MaterialTheme.colorScheme.background) {
    val state by model.state.collectAsStateWithLifecycle()
    val song = state.current
    var queue by remember { mutableStateOf(false) }
    var lyrics by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf<AudioControls?>(null) }
    if (song == null) {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(Dimens.gutter), verticalArrangement = Arrangement.spacedBy(Dimens.gap)) {
            PlayerButton(Icons.Filled.KeyboardArrowDown, "Close", action = close)
            Text("Nothing playing", style = MaterialTheme.typography.headlineSmall)
            Text("Pick a song to start, or join a Jam.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton({ model.showJam() }) { Text("Jam") }
        }
        return@Surface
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
    Box(Modifier.fillMaxSize()) {
        Backdrop(song)
        Column(
            Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = Dimens.gutter),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                PlayerButton(Icons.Filled.KeyboardArrowDown, "Close", size = 30.dp, action = close)
                Text("Now playing", Modifier.weight(1f), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Box {
                    PlayerButton(Icons.Filled.MoreVert, "Playback options") { options = true }
                    DropdownMenu(options, onDismissRequest = { options = false }) {
                        DropdownMenuItem(text = { Text("Jam") }, leadingIcon = { Icon(Icons.Filled.Groups, null) },
                            onClick = { options = false; model.showJam() })
                        DropdownMenuItem(text = { Text("Speed and pitch") }, leadingIcon = { Icon(Icons.Filled.Speed, null) },
                            onClick = { options = false; controls = AudioControls.SPEED })
                        DropdownMenuItem(text = { Text("Equalizer") }, leadingIcon = { Icon(Icons.Filled.Equalizer, null) },
                            onClick = { options = false; controls = AudioControls.EQUALIZER })
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Cover(song, Modifier.widthIn(max = 420.dp).fillMaxWidth().aspectRatio(1f).shadow(24.dp, Corners.large), Corners.large)
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SongLabel(song, Modifier.weight(1f), large = true)
                PlayerButton(if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    if (liked) "Unlike" else "Like", enabled = !saving && !reading, selected = liked, size = 28.dp) {
                    saving = true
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
            }
            Spacer(Modifier.height(Dimens.gap))
            val end = state.duration.coerceAtLeast(1).toFloat()
            val slider = remember(song.mediaId, end) { SliderState(0f, 0, 0f..end) }
            LaunchedEffect(slider) {
                snapshotFlow { slider.isDragging }.collect { model.scrub(song.mediaId, it) }
            }
            DisposableEffect(song.mediaId) { onDispose { model.scrub(song.mediaId, false) } }
            SideEffect { slider.value = (drag ?: position.toFloat()).coerceIn(0f, end) }
            Slider(state = slider,
                enabled = state.duration > 0,
                onValueChange = {
                    if (slider.isDragging) model.scrub(song.mediaId, true)
                    drag = it
                },
                onValueChangeFinished = {
                    drag?.let { position = it.toLong(); model.seek(position) }
                    drag = null
                    model.scrub(song.mediaId, false)
                },
                thumb = { SliderDefaults.Thumb(remember { MutableInteractionSource() }, thumbSize = DpSize(4.dp, 18.dp)) },
                track = { SliderDefaults.Track(sliderState = it, modifier = Modifier.height(4.dp), drawStopIndicator = null, thumbTrackGapSize = 0.dp) },
            )
            Row(Modifier.fillMaxWidth()) {
                val times = MaterialTheme.typography.labelMedium
                Text(time(drag?.toLong() ?: position), style = times, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Text(time(state.duration), style = times, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(Dimens.gapSmall))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                PlayerButton(Icons.Filled.Shuffle,
                    if (state.shuffled) "Shuffle on" else "Shuffle off", selected = state.shuffled) { model.shuffle() }
                PlayerButton(Icons.Filled.SkipPrevious, "Previous", size = 36.dp) { model.previous() }
                FilledIconButton({ model.toggle() }, Modifier.size(Dimens.playButton)) {
                    Icon(if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        if (state.playing) "Pause" else if (state.failed) "Retry" else "Play", Modifier.size(40.dp))
                }
                PlayerButton(Icons.Filled.SkipNext, "Next", size = 36.dp) { model.next() }
                PlayerButton(
                    if (state.repeat == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                    when (state.repeat) {
                        Player.REPEAT_MODE_ALL -> "Repeat all"
                        Player.REPEAT_MODE_ONE -> "Repeat one"
                        else -> "Repeat off"
                    },
                    selected = state.repeat != Player.REPEAT_MODE_OFF,
                ) { model.repeat() }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = Dimens.gap), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton({ lyrics = true }) {
                    Icon(Icons.Filled.Lyrics, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Lyrics")
                }
                TextButton({ queue = true }) {
                    Icon(Icons.AutoMirrored.Filled.QueueMusic, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Up next · ${state.queue.size}")
                }
            }
        }
    }
    controls?.let { PlaybackControls(model, it) { controls = null } }
    if (lyrics) ModalBottomSheet(onDismissRequest = { lyrics = false }) {
        val response by model.lyrics.collectAsStateWithLifecycle()
        LyricsContent(id, response, position) {
            position = it
            model.seek(it)
        }
    }
    if (queue) ModalBottomSheet(onDismissRequest = { queue = false }) {
        Text("Up next", Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = Dimens.gap)) {
            itemsIndexed(state.queue, key = { _, item -> item.mediaId }) { index, item ->
                val current = index == state.index
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (current) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable { model.jump(index) }
                        .padding(start = Dimens.gutter, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
                ) {
                    Cover(item, Modifier.size(Dimens.miniArt), Corners.small)
                    SongLabel(item, Modifier.weight(1f))
                    PlayerButton(Icons.Filled.ArrowUpward, "Move up", enabled = index > 0) { model.move(index, index - 1) }
                    PlayerButton(Icons.Filled.ArrowDownward, "Move down", enabled = index < state.queue.lastIndex) { model.move(index, index + 1) }
                    PlayerButton(Icons.Filled.Close, "Remove from queue", enabled = !current) { model.remove(index) }
                }
            }
        }
    }
} }
