package org.ytm.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.media3.common.MediaItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.ytm.app.core.SmoothCornerShape
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Now Playing as a sheet over the app: [progress] 0 is the mini player, 1 fully open.
 * Drags move it with the finger and a release settles it by speed and distance; a new
 * drag catches it wherever it is, mid-settle included.
 */
@Stable
internal class PlayerSheet(private val scope: CoroutineScope) {
    var progress by mutableFloatStateOf(0f)
        private set

    /** Where the sheet is headed: true while open or opening. */
    var open by mutableStateOf(false)
        private set

    /** The sheet's height in px: a drag this long is a whole open or close. */
    var height = 1f

    /** [PlayerMotion.FLING_VELOCITY] in px/s. */
    var flingVelocity = 1f

    private var settling: Job? = null

    fun open() = settleTo(true, 0f)
    fun close() = settleTo(false, 0f)

    /** Closes crisply after a committed Predictive Back gesture with zero trailing spring tail. */
    fun closeFromBack(speed: Float = 2.5f) {
        open = false
        settling?.cancel()
        settling = scope.launch {
            val factor = (2.5f / speed.coerceIn(1.8f, 5.0f)).coerceIn(0.6f, 1.0f)
            val durationMs = (progress * 150f * factor).roundToInt().coerceIn(60, 145)
            animate(progress, 0f, animationSpec = tween(durationMs, easing = FastOutLinearInEasing)) { value, _ ->
                progress = value.coerceIn(0f, 1f)
            }
            progress = 0f
        }
    }

    /** Peels the sheet down continuously during an Android Predictive Back swipe (0..1). */
    fun previewBack(backProgress: Float) {
        settling?.cancel()
        settling = null
        progress = (1f - backProgress.coerceIn(0f, 1f) * 0.45f).coerceIn(0f, 1f)
    }

    /** Moves the sheet with a finger moving [deltaY] px (down is positive). */
    fun dragBy(deltaY: Float) {
        settling?.cancel()
        settling = null
        progress = (progress - deltaY / height).coerceIn(0f, 1f)
    }

    /** Lets go of a drag moving at [velocityY] px/s (down is positive). */
    fun settle(velocityY: Float) = settleTo(
        when {
            velocityY > flingVelocity -> false
            velocityY < -flingVelocity -> true
            open -> progress > 1f - PlayerMotion.CLOSE_FRACTION
            else -> progress > PlayerMotion.OPEN_FRACTION
        },
        velocityY,
    )

    private fun settleTo(target: Boolean, velocityY: Float) {
        open = target
        settling?.cancel()
        settling = scope.launch {
            animate(progress, if (target) 1f else 0f, -velocityY / height, PlayerMotion.sheetSpring()) { value, _ ->
                // The spring's overshoot would lift the sheet off the bottom edge.
                progress = value.coerceIn(0f, 1f)
            }
        }
    }

    /**
     * Lists inside the player scroll first; a pull down past their top moves the sheet,
     * and pushing back up while it's partway down raises it before the list scrolls.
     */
    val nestedScroll = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput || progress >= 1f || available.y >= 0f) return Offset.Zero
            dragBy(available.y)
            return Offset(0f, available.y)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
            dragBy(available.y)
            return Offset(0f, available.y)
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (progress >= 1f) return Velocity.Zero
            settle(available.y)
            return available
        }
    }
}

/** Drags on this element open and close [sheet]. */
@Composable
internal fun Modifier.sheetDrag(sheet: PlayerSheet): Modifier = draggable(
    rememberDraggableState { sheet.dragBy(it) },
    Orientation.Vertical,
    onDragStopped = { sheet.settle(it) },
)

/** The places the cover can sit. Each is an empty placeholder the one cover layer moves to. */
internal enum class CoverSlot { MINI, FULL, HEADER }

/**
 * Where the playing song's cover sits and what moves it. There's one cover image (see
 * [SharedCover]); the mini player, Now Playing and the lyrics or queue header each hold
 * an empty slot, and the cover layer travels between their rects with transforms alone.
 */
@Stable
internal class CoverLayer {
    var mini by mutableStateOf<Rect?>(null)
    var full by mutableStateOf<Rect?>(null)
    var header by mutableStateOf<Rect?>(null)

    /** Now Playing's content, inside the sheet's translation, so its slots are measured at rest. */
    internal var sheetContent: LayoutCoordinates? = null

    // Read only while drawing the cover, so changing them redraws without recomposing.
    /** 0 the cover is in its own slot, 1 shrunk into the lyrics or queue header. */
    var panel by mutableStateOf({ 0f })
    /** The cover's scale for paused or playing in Now Playing. */
    var pausedScale by mutableStateOf({ 1f })
    /** The sideways swipe on the cover in Now Playing, in px. */
    var swipe by mutableStateOf({ 0f })
    /** The sideways swipe on the mini player, in px. */
    var miniSwipe by mutableStateOf({ 0f })
    /** How far the mini player is pulled down to be swiped away, in px. */
    var miniDrop by mutableStateOf({ 0f })
    /** How far something covers the cover (full-screen lyrics), 0..1. */
    var veil by mutableStateOf({ 0f })
    /** The last double-tap jump on Now Playing's cover, shown on that half of it for a moment. */
    var seekHint by mutableStateOf<SeekHint?>(null)

    /** Now Playing has gone: forget what it was doing to the cover. */
    fun reset() {
        panel = { 0f }
        pausedScale = { 1f }
        swipe = { 0f }
        veil = { 0f }
        seekHint = null
    }
}

/** A double-tap jump: which way, how far in all (taps in a row add up), and when, to restart the fade. */
internal data class SeekHint(val forward: Boolean, val seconds: Int, val at: Long)

/** The jump's arrows and seconds over the half of the cover that was tapped, fading out. */
@Composable
private fun SeekHintOverlay(layer: CoverLayer) {
    val hint = layer.seekHint ?: return
    val shown = remember { Animatable(0f) }
    LaunchedEffect(hint) {
        shown.snapTo(1f)
        delay(650)
        shown.animateTo(0f, tween(260))
        if (layer.seekHint == hint) layer.seekHint = null
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }) {
        Box(
            Modifier.fillMaxHeight().fillMaxWidth(0.5f).align(if (hint.forward) Alignment.CenterEnd else Alignment.CenterStart)
                .background(Brush.horizontalGradient(
                    if (hint.forward) listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f))
                    else listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent))),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(if (hint.forward) Icons.Filled.FastForward else Icons.Filled.FastRewind, null,
                    Modifier.size(40.dp), tint = Color.White)
                Text((if (hint.forward) "+" else "−") + "${hint.seconds} s", color = Color.White,
                    style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/** Marks this element as the cover's [slot]. It draws nothing; [SharedCover] draws the cover. */
internal fun Modifier.coverSlot(layer: CoverLayer, slot: CoverSlot): Modifier = onGloballyPositioned { coordinates ->
    if (slot == CoverSlot.MINI) {
        layer.mini = coordinates.boundsInRoot()
        return@onGloballyPositioned
    }
    // Measured against the sheet's content so the sheet's own drag doesn't move the slot.
    val sheet = layer.sheetContent?.takeIf { it.isAttached } ?: return@onGloballyPositioned
    val rect = sheet.localBoundingBoxOf(coordinates, clipBounds = false)
    if (slot == CoverSlot.FULL) layer.full = rect else layer.header = rect
}

/**
 * The playing song's cover: the one image that is the mini player's thumbnail, Now
 * Playing's art and the lyrics or queue header, moved between them by [sheet]'s progress
 * and the lyrics or queue [CoverLayer.panel]. It's laid out once at Now Playing's size and
 * only translated, scaled and clipped after that, so the motion never re-lays anything out.
 * It sits at the window's origin, above the sheet, and takes no touches: taps fall through
 * to the slot underneath.
 */
@Composable
internal fun SharedCover(song: MediaItem, layer: CoverLayer, sheet: PlayerSheet) {
    Box(
        Modifier
            .layout { measurable, constraints ->
                // Now Playing's size once known, so the image is decoded at the size it's seen largest.
                val side = layer.full?.width?.roundToInt() ?: (constraints.maxWidth * 0.86f).roundToInt()
                val placeable = measurable.measure(Constraints.fixed(side, side))
                layout(side, side) { placeable.place(0, 0) }
            }
            .graphicsLayer {
                val mini = layer.mini
                val full = layer.full ?: mini
                val header = layer.header ?: full
                if (mini == null || full == null || header == null) {
                    alpha = 0f
                    return@graphicsLayer
                }
                val e = sheet.progress
                val p = layer.panel().coerceIn(0f, 1f)
                val rect = lerp(mini, lerp(full, header, p), e)
                // How much the cover is in its big slot, for the effects only that slot has.
                val big = e * (1f - p)
                val swipe = layer.swipe() * big
                val miniSwipe = layer.miniSwipe() * (1f - e)
                val miniDrop = layer.miniDrop() * (1f - e)
                val scale = rect.width / size.width
                val sat = 1f + (layer.pausedScale() - 1f) * big
                scaleX = scale * sat
                scaleY = scale * sat
                translationX = rect.center.x - size.width / 2f + swipe + miniSwipe * PlayerMotion.MINI_SWIPE_FOLLOW
                translationY = rect.center.y - size.height / 2f + miniDrop
                rotationZ = swipe / 60f
                alpha = (1f - layer.veil()) *
                    (1f - (abs(swipe) / 1400f).coerceAtMost(0.4f)) *
                    (1f - (abs(miniSwipe) / 600f).coerceAtMost(0.5f)) *
                    (1f - miniDrop / PlayerMotion.MINI_DISMISS_FADE.toPx()).coerceIn(0f, 1f)
                // Corners and shadow are what the slot would show, undone by the scale so they read true.
                val corner = (PlayerMotion.MINI_CORNER.toPx() * (1f - e) +
                    (PlayerMotion.FULL_CORNER.toPx() * (1f - p) + PlayerMotion.HEADER_CORNER.toPx() * p) * e) / scale
                shape = SmoothCornerShape(corner.toDp())
                clip = true
                shadowElevation = PlayerMotion.FULL_SHADOW.toPx() * big
            },
    ) {
        Cover(song, Modifier.fillMaxSize(), RectangleShape)
        SeekHintOverlay(layer)
    }
}
