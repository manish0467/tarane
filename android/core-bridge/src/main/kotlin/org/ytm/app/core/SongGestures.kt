package org.ytm.app.core

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

val LocalHoldToLikeMillis = compositionLocalOf<Long?> { null }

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
    return semantics(mergeDescendants = true) {
        onClick { tap(); true }
        onLongClick(if (select == null) "Like song" else "Select song") { (select ?: like)(); true }
        if (select != null) customActions = listOf(CustomAccessibilityAction("Like song") { like(); true })
    }.pointerInput(songId, holdMillis) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            var up: PointerInputChange? = null
            val ended = withTimeoutOrNull(holdMillis) {
                up = waitForUpOrCancellation()
                true
            }
            if (ended == null) {
                currentLike.value()
                waitForUpOrCancellation()?.consume()
            } else {
                val release = up ?: return@awaitEachGesture
                release.consume()
                val selection = currentSelect.value
                if (selection != null && release.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) {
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
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val startAction = rememberUpdatedState(if (ltr) like else remove)
    val endAction = rememberUpdatedState(if (ltr) remove else like)
    val state = rememberSwipeToDismissBoxState(positionalThreshold = { it * 0.30f })
    val scope = rememberCoroutineScope()
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = startAction.value != null,
        enableDismissFromEndToStart = endAction.value != null,
        onDismiss = { direction ->
            when (direction) {
                SwipeToDismissBoxValue.StartToEnd -> startAction.value?.invoke()
                SwipeToDismissBoxValue.EndToStart -> endAction.value?.invoke()
                SwipeToDismissBoxValue.Settled -> Unit
            }
            // The row returns to its place. The playlist data removes it if the edit succeeds.
            scope.launch { state.snapTo(SwipeToDismissBoxValue.Settled) }
        },
        backgroundContent = {
            val direction = state.dismissDirection
            if (direction != SwipeToDismissBoxValue.Settled) {
                val fromStart = direction == SwipeToDismissBoxValue.StartToEnd
                val liking = fromStart == ltr
                val color = if (liking) LocalGlass.current.glow else MaterialTheme.colorScheme.error
                Box(Modifier.fillMaxSize().background(color.copy(alpha = 0.22f)).padding(horizontal = 20.dp),
                    contentAlignment = if (fromStart) Alignment.CenterStart else Alignment.CenterEnd) {
                    Icon(if (liking) Icons.Filled.Favorite else Icons.Filled.RemoveCircleOutline,
                        contentDescription = null, tint = color)
                }
            }
        },
    ) {
        Box(if (state.dismissDirection == SwipeToDismissBoxValue.Settled) Modifier else Modifier.background(LocalGlass.current.page)) {
            content()
        }
    }
}
