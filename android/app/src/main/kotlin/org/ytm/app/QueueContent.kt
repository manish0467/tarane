package org.ytm.app

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import org.ytm.app.playback.JamControls
import org.ytm.app.playback.JamStatus
import org.ytm.app.playback.JamTally
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import kotlinx.coroutines.launch
import org.ytm.app.core.Dimens
import org.ytm.app.core.EqualizerBars
import org.ytm.app.core.LocalFeedback
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.Motion
import org.ytm.app.core.Shapes
import org.ytm.app.core.edgeSafeHorizontalDrag
import org.ytm.app.core.rememberTick
import kotlin.math.roundToInt

/** Formats the combined remaining duration of upcoming queue items (e.g. "41 min left", "1h 12m left"). */
internal fun formatQueueRemaining(durationsMs: List<Long?>): String? {
    val totalMs = durationsMs.sumOf { (it ?: 0L).coerceAtLeast(0L) }
    if (totalMs <= 0L) return null
    val totalMins = (totalMs / 60_000L).toInt()
    if (totalMins < 1) return "<1 min left"
    val hours = totalMins / 60
    val mins = totalMins % 60
    return if (hours > 0) "${hours}h ${mins}m left" else "$totalMins min left"
}

/** How tall a queue row is; reordering moves a row one slot per this much drag. */
private val ROW = 64.dp

/**
 * The queue inside the player, as BitChord lays it out: what's playing, then what plays
 * next in running order. Swipe a row left to remove it or right to play it next; hold
 * the handle and drag to move it; tap a row to play it.
 */
@Composable
internal fun InlineQueue(model: PlayerModel, state: Playing, modifier: Modifier = Modifier) {
    val glass = LocalGlass.current
    val feedback = LocalFeedback.current
    val list = rememberLazyListState()
    val current = state.current
    val upcoming = state.queue.withIndex().drop(state.index + 1)
    val preferences by model.settings.values.collectAsStateWithLifecycle()
    val jam by model.jam.collectAsStateWithLifecycle()
    val steering by model.steering.collectAsStateWithLifecycle()
    val online by model.online.collectAsStateWithLifecycle()
    var steer by remember { mutableStateOf(false) }
    var selected by remember(jam.code, jam.guest) { mutableStateOf(emptySet<String>()) }
    val selection = upcoming.mapNotNull { it.value.mediaId.takeIf(selected::contains) }.toSet()
    androidx.activity.compose.BackHandler(selection.isNotEmpty()) { selected = emptySet() }
    val canSteer = preferences?.aiSteer == true && current != null && jam.code == null
    if (steer && canSteer) {
        var request by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { steer = false },
            title = { Text("Steer the radio") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(request, { request = it.take(500) }, label = { Text("What should play next?") },
                        placeholder = { Text("More upbeat, only Punjabi, no remixes") }, modifier = Modifier.fillMaxWidth())
                    Text("Your request and radio candidates are sent to your configured AI providers. Picks go next in the queue.")
                }
            },
            confirmButton = {
                TextButton(enabled = online && !steering && request.isNotBlank(), onClick = {
                    steer = false
                    model.steerRadio(request.trim())
                }) { Text("Pick songs") }
            },
            dismissButton = { TextButton(onClick = { steer = false }) { Text("Cancel") } },
        )
    }
    LazyColumn(modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(vertical = 12.dp)) {
        if (current != null) {
            item(key = "now-heading") { QueueHeading("Now playing") }
            item(key = current.mediaId) {
                QueueRow(model, state, state.index, current, playing = true, playingNow = state.playing)
            }
        }
        item(key = "next-heading") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    val remainingLabel = remember(upcoming) {
                        formatQueueRemaining(upcoming.map { it.value.mediaMetadata.durationMs })
                    }
                    QueueHeading(
                        if (upcoming.isEmpty()) "Nothing up next"
                        else buildString {
                            append("Next in queue · ${upcoming.size}")
                            if (remainingLabel != null) append(" · $remainingLabel")
                        },
                    )
                }
                // Clear everything after the song playing, last first so the indices hold.
                if (upcoming.isNotEmpty() && !jam.guest && selection.isEmpty()) TextButton(onClick = {
                    model.clearUpcomingQueue { removed, gen ->
                        feedback.show("Cleared upcoming queue", "Undo") { model.restoreQueueItems(removed, gen) }
                    }
                }, modifier = Modifier.padding(end = 8.dp, top = 8.dp)) { Text("Clear") }
            }
        }
        if (selection.isNotEmpty()) item(key = "selection") {
            Row(Modifier.fillMaxWidth().padding(horizontal = Dimens.gap), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = { model.addQueueToPlaylist(selection); selected = emptySet() }) { Text("Add to playlist") }
                if (!jam.guest) TextButton(onClick = { model.removeFromQueue(selection); selected = emptySet() }) {
                    Text("Remove (${selection.size})")
                }
                TextButton(onClick = { selected = emptySet() }) { Text("Cancel") }
            }
        }
        if (canSteer || jam.code == null || list.firstVisibleItemIndex > 1) item(key = "queue-actions") {
            val scope = rememberCoroutineScope()
            val automixOn = (preferences?.crossfadeSeconds ?: 0) > 0 && preferences?.smartAutomix == true
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (list.firstVisibleItemIndex > 1 && current != null) {
                    FilterChip(
                        selected = false,
                        onClick = { scope.launch { list.animateScrollToItem(0) } },
                        label = { Text("Jump to playing") },
                    )
                }
                if (jam.code == null) {
                    FilterChip(
                        selected = automixOn,
                        onClick = {
                            scope.launch {
                                if (automixOn) {
                                    model.settings.smartAutomix(false)
                                } else {
                                    if ((preferences?.crossfadeSeconds ?: 0) == 0) model.settings.crossfade(6)
                                    model.settings.smartAutomix(true)
                                }
                            }
                        },
                        label = { Text(if (automixOn) "AutoMix · On" else "AutoMix") },
                    )
                }
                if (canSteer) {
                    FilterChip(
                        selected = false,
                        enabled = online && !steering,
                        onClick = { steer = true },
                        label = { Text(if (steering) "Picking songs…" else "Steer radio") },
                    )
                }
            }
        }
        items(upcoming, key = { it.value.mediaId }) { (index, item) ->
            QueueRow(model, state, index, item, playing = false, playingNow = false,
                selected = if (selection.isEmpty()) null else item.mediaId in selection,
                select = {
                    selected = if (item.mediaId in selection) selection - item.mediaId else selection + item.mediaId
                })
        }
        if (upcoming.isNotEmpty() && selection.isEmpty()) item(key = "hint") {
            Text(if (jam.guest) "Hold a song to select it." else "Hold a song to select it. Swipe to remove or play next.",
                Modifier.padding(horizontal = Dimens.gutter, vertical = 14.dp),
                style = MaterialTheme.typography.bodySmall, color = glass.inkFaint)
        }
    }
}

@Composable
private fun QueueHeading(title: String) {
    Text(title, Modifier.padding(start = Dimens.gutter, end = Dimens.gutter, top = 14.dp, bottom = 6.dp),
        style = MaterialTheme.typography.titleMedium, color = LocalGlass.current.ink)
}

@Composable
private fun QueueRow(model: PlayerModel, state: Playing, index: Int, item: MediaItem, playing: Boolean, playingNow: Boolean,
    selected: Boolean? = null, select: (() -> Unit)? = null) {
    val glass = LocalGlass.current
    val feedback = LocalFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val tick = rememberTick()
    // With "Tap the playing song to pause" on, the playing row pauses or resumes it.
    val tapToToggle = model.settings.values.collectAsStateWithLifecycle().value?.tapToToggle == true
    val jam by model.jam.collectAsStateWithLifecycle()
    val swipe = remember(item.mediaId) { Animatable(0f) }
    // Read the live queue inside gestures that outlive a recomposition.
    val queue by rememberUpdatedState(state.queue)
    val playingIndex by rememberUpdatedState(state.index)
    var lift by remember(item.mediaId) { mutableFloatStateOf(0f) }
    fun indexNow() = queue.indexOfFirst { it.mediaId == item.mediaId }
    val editable = !playing && !jam.guest && selected == null
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(ROW)
            .graphicsLayer { translationY = lift; shadowElevation = if (lift != 0f) 12f else 0f }
            .semantics {
                if (editable) customActions = listOf(
                    CustomAccessibilityAction("Play next") { model.move(indexNow(), playingIndex + 1); true },
                    CustomAccessibilityAction("Remove from queue") { model.remove(indexNow()); true },
                )
            },
    ) {
        val width = with(density) { maxWidth.toPx() }
        // What the swipe reveals: play next to the right, remove to the left.
        if (editable && swipe.value != 0f) {
            val right = swipe.value > 0
            Row(
                Modifier.fillMaxSize().background(if (right) glass.glow.copy(alpha = 0.85f) else Color(0xFFD7263D))
                    .padding(horizontal = Dimens.gutter),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (right) Arrangement.Start else Arrangement.End,
            ) {
                Icon(if (right) Icons.AutoMirrored.Filled.PlaylistAdd else Icons.Filled.Delete, null, tint = Color.White)
                Text(if (right) "  Play next" else "Remove  ", style = MaterialTheme.typography.labelLarge, color = Color.White)
            }
        }
        Row(
            Modifier.fillMaxSize()
                .offset { IntOffset(swipe.value.roundToInt(), 0) }
                .background(if (playing) glass.fillStrong else glass.page.copy(alpha = if (swipe.value != 0f) 1f else 0f))
                .combinedClickable(enabled = !playing || tapToToggle, onLongClick = select, onLongClickLabel = select?.let { "Select song" }) {
                    if (selected != null) select?.invoke()
                    else if (playing) { tick(); model.toggle() }
                    else model.jump(indexNow())
                }
                .then(if (!editable) Modifier else Modifier.edgeSafeHorizontalDrag(
                    key = item.mediaId,
                    onDragEnd = {
                        val past = swipe.value
                        scope.launch {
                            when {
                                past < -width * 0.35f -> {
                                    tick()
                                    swipe.animateTo(-width, tween(160))
                                    model.removeQueueItem(item.mediaId) { removed, gen ->
                                        val title = removed.second.mediaMetadata.title?.toString().orEmpty()
                                        val label = if (title.isNotBlank()) "Removed “$title”" else "Removed from queue"
                                        feedback.show(label, "Undo") { model.restoreQueueItems(listOf(removed), gen) }
                                    }
                                }
                                past > width * 0.35f -> {
                                    tick()
                                    swipe.animateTo(0f, Motion.defaultSpatial(glass.motion))
                                    val from = indexNow()
                                    if (from > playingIndex + 1) model.move(from, playingIndex + 1)
                                }
                                else -> swipe.animateTo(0f, Motion.defaultSpatial(glass.motion))
                            }
                        }
                    },
                    onDragCancel = { scope.launch { swipe.animateTo(0f, Motion.defaultSpatial(glass.motion)) } },
                ) { delta -> scope.launch { swipe.snapTo(swipe.value + delta) } })
                .padding(start = Dimens.gutter, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
        ) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Cover(item, Modifier.size(48.dp), Shapes.art)
                if (playing) Box(Modifier.size(48.dp).clip(Shapes.art).background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center) { EqualizerBars(playingNow, color = Color.White) }
            }
            Column(Modifier.weight(1f)) {
                Text(item.mediaMetadata.title?.toString().orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall, color = if (playing) glass.glow else glass.ink)
                Text(item.mediaMetadata.artist?.toString().orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
            }
            if (selected != null) androidx.compose.material3.Checkbox(selected, onCheckedChange = { select?.invoke() })
            else if (jam.canReact) Votes(jam, item.mediaId.substringBefore('/'), item.mediaMetadata.title?.toString().orEmpty())
            if (editable) {
                // Hold and drag the handle to move the song; it moves one slot per row of travel.
                val row = with(density) { ROW.toPx() }
                Box(
                    Modifier.size(44.dp).pointerInput(item.mediaId) {
                        detectDragGestures(
                            onDragEnd = { lift = 0f },
                            onDragCancel = { lift = 0f },
                        ) { change, drag ->
                            change.consume()
                            lift += drag.y
                            val from = indexNow()
                            if (lift > row * 0.6f && from < queue.lastIndex) {
                                model.move(from, from + 1); lift -= row; tick()
                            } else if (lift < -row * 0.6f && from > playingIndex + 1) {
                                model.move(from, from - 1); lift += row; tick()
                            }
                        }
                    },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.DragHandle, "Move ${item.mediaMetadata.title}", tint = glass.inkFaint) }
            }
        }
    }
}

/** In a Jam: thumbs up and down on a song, with the room's counts. Tapping your vote again takes it back. */
@Composable
private fun Votes(jam: JamStatus, videoId: String, title: String) {
    val glass = LocalGlass.current
    val tally = jam.votes[videoId] ?: JamTally(0, 0)
    val mine = jam.voted[videoId] ?: 0
    Row(verticalAlignment = Alignment.CenterVertically) {
        for ((value, count) in listOf(1 to tally.up, -1 to tally.down)) {
            val chosen = mine == value
            Row(
                Modifier.clip(CircleShape).clickable { JamControls.vote(videoId, if (chosen) 0 else value) }
                    .semantics { contentDescription = (if (value > 0) "Vote up" else "Vote down") + " $title, $count so far" }
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (value > 0) (if (chosen) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp)
                    else (if (chosen) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown),
                    null, Modifier.size(18.dp), tint = if (chosen) glass.glow else glass.inkDim,
                )
                if (count > 0) Text(" $count", style = MaterialTheme.typography.labelMedium, color = if (chosen) glass.glow else glass.inkDim)
            }
        }
    }
}
