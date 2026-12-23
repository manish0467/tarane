package org.ytm.app.core

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

val LocalHoldToLikeMillis = compositionLocalOf<Long?> { null }

/**
 * Horizontal drag that ignores touches starting inside [edgeMargin] of either horizontal edge,
 * so Android's system edge-back gesture is never hijacked by swipeable rows.
 */
@Composable
fun Modifier.edgeSafeHorizontalDrag(
    key: Any?,
    edgeMargin: Dp = 28.dp,
    onDragStart: () -> Unit = {},
    onDragEnd: () -> Unit = {},
    onDragCancel: () -> Unit = {},
    onHorizontalDrag: (Float) -> Unit,
): Modifier {
    val currentStart by rememberUpdatedState(onDragStart)
    val currentEnd by rememberUpdatedState(onDragEnd)
    val currentCancel by rememberUpdatedState(onDragCancel)
    val currentDrag by rememberUpdatedState(onHorizontalDrag)
    return pointerInput(key, edgeMargin) {
        val edgePx = edgeMargin.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.position.x < edgePx || down.position.x > size.width - edgePx) {
                return@awaitEachGesture
            }
            var overSlop = 0f
            val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                change.consume()
                overSlop = over
            } ?: return@awaitEachGesture
            currentStart()
            currentDrag(overSlop)
            val completed = horizontalDrag(drag.id) { change ->
                val delta = change.positionChange().x
                if (delta != 0f) {
                    change.consume()
                    currentDrag(delta)
                }
            }
            if (completed) currentEnd() else currentCancel()
        }
    }
}

@Composable
internal fun Modifier.songHold(
    songId: String,
    holdMillis: Long,
    tap: () -> Unit,
    select: (() -> Unit)?,
    like: () -> Unit,
): Modifier {
    val currentTap = rememberUpdatedState(tap)
    val currentSelect = rememberUpdatedState(select)
    val currentLike = rememberUpdatedState(like)
    val glass = LocalGlass.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val holdProgress = remember(songId) { Animatable(0f) }
    val selectMarker = remember(songId) { Animatable(0f) }
    return drawBehind {
        val p = holdProgress.value
        if (p > 0.001f) {
            val fillWidth = size.width * p
            drawRect(
                color = glass.glow.copy(alpha = 0.14f),
                size = Size(fillWidth, size.height),
            )
            val barHeight = 2.5.dp.toPx()
            drawRect(
                color = glass.glow.copy(alpha = 0.85f),
                topLeft = Offset(0f, size.height - barHeight),
                size = Size(fillWidth, barHeight),
            )
            val marker = selectMarker.value
            if (marker > 0.05f && marker < 0.95f) {
                val mx = size.width * marker
                drawRect(
                    color = glass.ink.copy(alpha = 0.35f),
                    topLeft = Offset(mx - 1.dp.toPx(), size.height - barHeight * 2f),
                    size = Size(2.dp.toPx(), barHeight * 2f),
                )
            }
        }
    }.semantics(mergeDescendants = true) {
        onClick { tap(); true }
        onLongClick(if (select == null) "Like song" else "Select song") { (select ?: like)(); true }
        if (select != null) customActions = listOf(CustomAccessibilityAction("Like song") { like(); true })
    }.pointerInput(songId, holdMillis) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            val longPressMs = viewConfiguration.longPressTimeoutMillis
            val hasSelectDetent = currentSelect.value != null && holdMillis > longPressMs
            val visualDelayMs = 80L.coerceAtMost(holdMillis / 4L)
            val fillJob = scope.launch {
                selectMarker.snapTo(if (hasSelectDetent) longPressMs.toFloat() / holdMillis.toFloat() else 0f)
                holdProgress.snapTo(0f)
                if (visualDelayMs > 0L) delay(visualDelayMs)
                val remaining = (holdMillis - visualDelayMs).coerceAtLeast(1L).toInt()
                holdProgress.animateTo(1f, tween(remaining, easing = LinearEasing))
            }
            val detentJob = if (hasSelectDetent) {
                scope.launch {
                    delay(longPressMs)
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            } else null
            var up: PointerInputChange? = null
            val ended = try {
                withTimeoutOrNull(holdMillis) {
                    up = waitForUpOrCancellation()
                    true
                }
            } finally {
                fillJob.cancel()
                detentJob?.cancel()
            }
            if (ended == null) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                scope.launch {
                    holdProgress.snapTo(1f)
                    holdProgress.animateTo(0f, Motion.defaultEffects())
                }
                currentLike.value()
                waitForUpOrCancellation()?.consume()
            } else {
                scope.launch { holdProgress.animateTo(0f, Motion.fastEffects()) }
                val release = up ?: return@awaitEachGesture
                release.consume()
                val selection = currentSelect.value
                if (selection != null && release.uptimeMillis - down.uptimeMillis >= longPressMs) {
                    selection()
                } else {
                    currentTap.value()
                }
            }
        }
    }
}

@Composable
internal fun SongSwipeRow(like: (() -> Unit)?, remove: (() -> Unit)?, content: @Composable () -> Unit) {
    if (like == null && remove == null) {
        content()
        return
    }
    val glass = LocalGlass.current
    val scope = rememberCoroutineScope()
    val tick = rememberTick()
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val rightAction = rememberUpdatedState(if (ltr) like else remove)
    val leftAction = rememberUpdatedState(if (ltr) remove else like)
    val offset = remember { Animatable(0f) }
    var widthPx by remember { mutableFloatStateOf(1f) }
    val active by remember { derivedStateOf { offset.value != 0f } }
    val fromStart by remember { derivedStateOf { offset.value > 0f } }

    Box(Modifier.fillMaxWidth().onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }) {

        if (active) {
            val liking = fromStart == ltr
            val color = if (liking) glass.glow else MaterialTheme.colorScheme.error
            Box(
                Modifier.matchParentSize().background(color.copy(alpha = 0.22f)).padding(horizontal = 20.dp),
                contentAlignment = if (liking) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Icon(
                    if (liking) Icons.Filled.Favorite else Icons.Filled.RemoveCircleOutline,
                    contentDescription = null,
                    tint = color,
                )
            }
        }

        Box(
            Modifier.fillMaxWidth()
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .then(if (active) Modifier.background(glass.page) else Modifier)
                .edgeSafeHorizontalDrag(
                    key = Pair(rightAction.value != null, leftAction.value != null),
                    onDragEnd = {
                        val current = offset.value
                        val threshold = widthPx * 0.30f
                        scope.launch {
                            when {
                                current > threshold && rightAction.value != null -> {
                                    tick()
                                    rightAction.value?.invoke()
                                }
                                current < -threshold && leftAction.value != null -> {
                                    tick()
                                    leftAction.value?.invoke()
                                }
                            }
                            offset.animateTo(0f, Motion.defaultSpatial(glass.motion))
                        }
                    },
                    onDragCancel = {
                        scope.launch { offset.animateTo(0f, Motion.defaultSpatial(glass.motion)) }
                    },
                ) { delta ->
                    val minX = if (leftAction.value != null) -widthPx * 0.6f else 0f
                    val maxX = if (rightAction.value != null) widthPx * 0.6f else 0f
                    val target = (offset.value + delta).coerceIn(minX, maxX)
                    scope.launch { offset.snapTo(target) }
                },
        ) {
            content()
        }
    }
}
