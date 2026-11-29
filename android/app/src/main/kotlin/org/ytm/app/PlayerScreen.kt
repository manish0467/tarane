package org.ytm.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import org.ytm.app.core.readableMessage

@Composable
private fun Cover(song: MediaItem, modifier: Modifier) {
    AsyncImage(song.mediaMetadata.artworkUri, null, modifier.clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
}

@Composable
private fun SongLabel(song: MediaItem, modifier: Modifier) {
    Column(modifier) {
        Text(song.mediaMetadata.title?.toString().orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleMedium)
        Text(song.mediaMetadata.artist?.toString().orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PlayerButton(
    image: ImageVector,
    label: String,
    enabled: Boolean = true,
    selected: Boolean = false,
    action: () -> Unit,
) {
    IconButton(onClick = action, enabled = enabled) {
        if (selected) Icon(image, label, tint = MaterialTheme.colorScheme.primary)
        else Icon(image, label)
    }
}

@Composable
internal fun MiniPlayer(model: PlayerModel, open: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val jam by model.jam.collectAsStateWithLifecycle()
    if (jam.code != null) TextButton({ model.showJam() }) {
        Text("Jam · ${jam.code} · " + if (jam.reconnecting) "Reconnecting" else "${jam.members.size} listening")
    }
    val song = state.current
    if (song == null) {
        if (jam.code == null) TextButton({ model.showJam() }) { Text("Start or join a Jam") }
        return
    }
    Surface(tonalElevation = 4.dp) {
        Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Cover(song, Modifier.size(48.dp))
            SongLabel(song, Modifier.weight(1f))
            PlayerButton(if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                if (state.playing) "Pause" else if (state.failed) "Retry" else "Play") { model.toggle() }
            PlayerButton(Icons.Filled.SkipNext, "Next") { model.next() }
        }
    }
}

private fun time(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerScreen(model: PlayerModel, close: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val song = state.current
    var queue by remember { mutableStateOf(false) }
    var lyrics by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf<AudioControls?>(null) }
    if (song == null) {
        Column {
            TextButton({ model.showJam() }) { Text("Jam") }
            TextButton(onClick = close) { Text("Queue empty · Back") }
        }
        return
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
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            PlayerButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", action = close)
            TextButton({ lyrics = true }) { Text("Lyrics") }
            TextButton({ queue = true }) { Text("Queue · ${state.queue.size}") }
            Box {
                PlayerButton(Icons.Filled.MoreVert, "Playback options") { options = true }
                DropdownMenu(options, onDismissRequest = { options = false }) {
                    DropdownMenuItem(text = { Text("Jam") }, onClick = { options = false; model.showJam() })
                    DropdownMenuItem(text = { Text("Speed and pitch") }, onClick = {
                        options = false
                        controls = AudioControls.SPEED
                    })
                    DropdownMenuItem(text = { Text("Equalizer") }, onClick = {
                        options = false
                        controls = AudioControls.EQUALIZER
                    })
                }
            }
        } }
        item { Cover(song, Modifier.widthIn(max = 360.dp).fillMaxWidth().aspectRatio(1f)) }
        item { SongLabel(song, Modifier.fillMaxWidth()) }
        item {
            val end = state.duration.coerceAtLeast(1).toFloat()
            val slider = remember(song.mediaId, end) { SliderState(0f, 0, 0f..end) }
            LaunchedEffect(slider) {
                snapshotFlow { slider.isDragging }.collect { model.scrub(song.mediaId, it) }
            }
            DisposableEffect(song.mediaId) { onDispose { model.scrub(song.mediaId, false) } }
            SideEffect { slider.value = (drag ?: position.toFloat()).coerceIn(0f, end) }
            Slider(state = slider,
                enabled = state.duration > 0, onValueChange = {
                    if (slider.isDragging) model.scrub(song.mediaId, true)
                    drag = it
                },
                onValueChangeFinished = {
                    drag?.let { position = it.toLong(); model.seek(position) }
                    drag = null
                    model.scrub(song.mediaId, false)
                })
            Text("${time(drag?.toLong() ?: position)} / ${time(state.duration)}")
        }
        item { Row(verticalAlignment = Alignment.CenterVertically) {
            PlayerButton(Icons.Filled.SkipPrevious, "Previous") { model.previous() }
            FilledIconButton({ model.toggle() }) {
                Icon(if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    if (state.playing) "Pause" else if (state.failed) "Retry" else "Play")
            }
            PlayerButton(Icons.Filled.SkipNext, "Next") { model.next() }
        } }
        item { Row {
            PlayerButton(Icons.Filled.Shuffle,
                if (state.shuffled) "Shuffle on" else "Shuffle off", selected = state.shuffled) { model.shuffle() }
            PlayerButton(
                if (state.repeat == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                when (state.repeat) {
                    Player.REPEAT_MODE_ALL -> "Repeat all"
                    Player.REPEAT_MODE_ONE -> "Repeat one"
                    else -> "Repeat off"
                },
                selected = state.repeat != Player.REPEAT_MODE_OFF,
            ) { model.repeat() }
            PlayerButton(if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                if (liked) "Unlike" else "Like", enabled = !saving && !reading, selected = liked) {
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
        } }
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
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(12.dp)) {
            itemsIndexed(state.queue, key = { _, item -> item.mediaId }) { index, item ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { model.jump(index) }) {
                        if (index == state.index) Text("Current", style = MaterialTheme.typography.labelSmall)
                        SongLabel(item, Modifier.fillMaxWidth())
                    }
                    PlayerButton(Icons.Filled.ArrowUpward, "Move up", enabled = index > 0) { model.move(index, index - 1) }
                    PlayerButton(Icons.Filled.ArrowDownward, "Move down", enabled = index < state.queue.lastIndex) { model.move(index, index + 1) }
                    PlayerButton(Icons.Filled.Close, "Remove from queue", enabled = index != state.index) { model.remove(index) }
                }
            }
        }
    }
}
