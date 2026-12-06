package org.ytm.app.collection

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import org.ytm.app.core.Artwork
import org.ytm.app.core.Dimens
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.Shapes
import uniffi.ytm_ffi.PlaylistSort
import uniffi.ytm_ffi.Track

/** Edit order and sorting, as the playlist header offers them. */
internal class EditOrder(
    val editing: Boolean,
    val preparing: Boolean,
    val start: () -> Unit,
    val finish: () -> Unit,
    val sort: (PlaylistSort) -> Unit,
)

/** How tall a row is in Edit order; a drag moves the song one place per this much travel. */
private val ROW = 64.dp

/**
 * A song in Edit order: hold the handle and drag to move it, one place per row of travel,
 * as the queue does. [move] moves it on the page as it goes; [drop] saves where it ended up.
 * TalkBack gets Move up, Move down, Move to top and Move to bottom instead.
 */
@Composable
internal fun ReorderRow(
    track: Track,
    index: Int,
    last: Int,
    movable: Boolean,
    move: (from: Int, to: Int) -> Unit,
    drop: () -> Unit,
) {
    val glass = LocalGlass.current
    val haptics = LocalHapticFeedback.current
    val row = with(LocalDensity.current) { ROW.toPx() }
    // Gestures outlive recompositions, so they read the row's place through these.
    val place by rememberUpdatedState(index)
    val end by rememberUpdatedState(last)
    var lift by remember { mutableFloatStateOf(0f) }
    fun to(target: Int) {
        if (target == place || target !in 0..end) return
        move(place, target)
        drop()
    }
    Row(
        Modifier.fillMaxWidth().height(ROW)
            .zIndex(if (lift != 0f) 1f else 0f)
            .graphicsLayer { translationY = lift; shadowElevation = if (lift != 0f) 12f else 0f }
            // A lifted row is drawn solid, so the rows it passes over don't show through.
            .background(if (lift != 0f) glass.fillStrong.compositeOver(glass.page) else Color.Transparent)
            .semantics {
                if (movable) customActions = listOf(
                    CustomAccessibilityAction("Move up") { to(place - 1); true },
                    CustomAccessibilityAction("Move down") { to(place + 1); true },
                    CustomAccessibilityAction("Move to top") { to(0); true },
                    CustomAccessibilityAction("Move to bottom") { to(end); true },
                )
            }
            .padding(start = Dimens.gutter, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
    ) {
        Artwork(track.thumbs, Modifier.size(48.dp), shape = Shapes.art)
        Column(Modifier.weight(1f)) {
            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall, color = glass.ink)
            Text(track.artists.joinToString { it.name }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
        }
        Box(
            Modifier.size(48.dp).then(if (!movable) Modifier else Modifier.pointerInput(Unit) {
                var at = 0
                var from = 0
                detectDragGestures(
                    onDragStart = {
                        at = place
                        from = at
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDragEnd = { lift = 0f; if (at != from) drop() },
                    onDragCancel = { lift = 0f; if (at != from) drop() },
                ) { change, drag ->
                    change.consume()
                    lift += drag.y
                    // The row follows the finger; past most of a row it swaps with its neighbour.
                    if (lift > row * 0.6f && at < end) {
                        move(at, at + 1); at += 1; lift -= row
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    } else if (lift < -row * 0.6f && at > 0) {
                        move(at, at - 1); at -= 1; lift += row
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                }
            }),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.DragHandle, if (movable) "Move ${track.title}" else null,
                tint = if (movable) glass.inkDim else glass.inkFaint.copy(alpha = 0.3f))
        }
    }
}
