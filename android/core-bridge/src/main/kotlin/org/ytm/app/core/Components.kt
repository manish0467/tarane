package org.ytm.app.core

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/** The page content the floating bars blur; null where nothing has been registered. */
val LocalHazeState = staticCompositionLocalOf<HazeState?> { null }

/**
 * A frosted glass surface: the content behind blurred and tinted toward the page, with a
 * hairline edge. Where blur is off (before Android 12, low-RAM phones, or no source) it
 * falls back to a near-opaque fill, so text on it stays readable.
 */
fun Modifier.glassSurface(shape: Shape, tint: Color? = null, strong: Boolean = false): Modifier = this.then(
    Modifier.composedGlass(shape, tint, strong),
)

// The ⅓ input scale is what keeps the blur cheap enough to run on every frame of a scroll.
@OptIn(ExperimentalHazeApi::class)
private fun Modifier.composedGlass(shape: Shape, tint: Color?, strong: Boolean): Modifier =
    composed {
        val glass = LocalGlass.current
        val haze = LocalHazeState.current
        val base = glass.raised
        val wash = tint?.let { it.copy(alpha = if (glass.dark) 0.16f else 0.10f) }
        val edge = Modifier.border(1.dp, if (strong) glass.hairlineStrong else glass.hairline, shape)
        if (haze != null && glass.blur) {
            val style = HazeStyle(
                backgroundColor = glass.page,
                tint = HazeTint(base.copy(alpha = if (glass.dark) 0.62f else 0.70f)),
                blurRadius = 28.dp,
                noiseFactor = 0.06f,
            )
            clip(shape)
                .hazeEffect(haze, style) { inputScale = HazeInputScale.Fixed(0.34f) }
                .then(if (wash != null) Modifier.background(wash) else Modifier)
                .then(edge)
        } else {
            clip(shape).background(base.copy(alpha = 0.94f)).then(if (wash != null) Modifier.background(wash) else Modifier).then(edge)
        }
    }

/**
 * Glass for cards inside a page: a faint fill and hairline, no blur. The blur in
 * [glassSurface] is for chrome floating over the page; inside the page's own content
 * it would be sampling itself.
 */
fun Modifier.glassFill(shape: Shape, strong: Boolean = false): Modifier = composed {
    val glass = LocalGlass.current
    if (glass.style == UiStyle.GLASS) {
        val top = if (glass.dark) Color.White.copy(alpha = if (strong) 0.14f else 0.08f)
        else Color.White.copy(alpha = if (strong) 0.72f else 0.52f)
        val bot = if (strong) glass.fillStrong else glass.fill
        val rim = if (glass.dark) {
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (strong) 0.30f else 0.22f),
                    Color.White.copy(alpha = 0.08f),
                    Color.White.copy(alpha = 0.04f),
                ),
            )
        } else {
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = 0.65f),
                    Color.Black.copy(alpha = 0.08f),
                ),
            )
        }
        clip(shape)
            .background(Brush.linearGradient(listOf(top, bot)))
            .border(1.dp, rim, shape)
    } else {
        clip(shape)
            .background(if (strong) glass.fillStrong else glass.fill)
            .border(1.dp, if (strong) glass.hairlineStrong else glass.hairline, shape)
    }
}

/** Fades content out over [edge] at the top and bottom, so a list melts into what's above and below it. */
fun Modifier.fadeEdges(edge: Dp = 28.dp): Modifier = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val f = (edge.toPx() / size.height).coerceIn(0f, 0.4f)
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, f to Color.Black, 1f - f to Color.Black, 1f to Color.Transparent),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
    }

/**
 * The main action on a page: a solid pill in the page's ink (white on dark) with dark
 * text and a glow of the accent under it, like the website's primary button.
 */
@Composable
fun GlowButton(text: String, icon: ImageVector? = null, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val glass = LocalGlass.current
    val fill = if (glass.dark) Color.White else glass.ink
    val ink = if (glass.dark) Color(0xFF120A0A) else Color.White
    Row(
        modifier
            .height(48.dp)
            .shadow(18.dp, CircleShape, ambientColor = glass.glow, spotColor = glass.glow)
            .clip(CircleShape)
            .background(if (enabled) fill else fill.copy(alpha = 0.4f))
            .pressable(enabled, haptic = true, onClick = onClick)
            .semantics { role = Role.Button }
            .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        icon?.let { Icon(it, null, Modifier.size(20.dp), tint = ink) }
        Text(text, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A secondary action: a frosted pill with a hairline edge, like the website's ghost button. */
@Composable
fun GlassButton(text: String, icon: ImageVector? = null, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val glass = LocalGlass.current
    Row(
        modifier
            .height(48.dp)
            .clip(CircleShape)
            .background(glass.fillStrong)
            .border(1.dp, glass.hairlineStrong, CircleShape)
            .pressable(enabled, onClick = onClick)
            .semantics { role = Role.Button }
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        val ink = if (enabled) glass.ink else glass.inkFaint
        icon?.let { Icon(it, null, Modifier.size(20.dp), tint = ink) }
        Text(text, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A round glass button for an icon-only action with a guaranteed 48×48dp touch target. */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    enabled: Boolean = true,
    tint: Color? = null,
    onClick: () -> Unit,
) {
    val glass = LocalGlass.current
    Box(
        modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .pressable(enabled, onClick = onClick)
            .semantics { role = Role.Button; contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(glass.fillStrong)
                .border(1.dp, glass.hairline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(size * 0.48f), tint = tint ?: if (enabled) glass.ink else glass.inkFaint)
        }
    }
}

/** A filter or mood: glass when off, solid ink with page-coloured text when on (48dp touch height). */
@Composable
fun GlassChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    fillWidth: Boolean = false,
    onClick: () -> Unit,
) {
    val glass = LocalGlass.current
    val fill = animateColorAsState(if (selected) glass.ink else glass.fill, Motion.fastEffects(), label = "chip")
    val ink = animateColorAsState(if (selected) glass.page else glass.ink, Motion.fastEffects(), label = "chipText")
    val borderColor = if (selected) Color.Transparent else glass.hairlineStrong
    Box(
        modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .pressable(onClick = onClick)
            .semantics { role = Role.Tab; this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
                .height(36.dp)
                .clip(CircleShape)
                .drawBehind {
                    val radius = CornerRadius(size.height / 2f)
                    drawRoundRect(fill.value, cornerRadius = radius)
                    if (borderColor.alpha > 0f) {
                        val stroke = 1.dp.toPx()
                        drawRoundRect(
                            borderColor,
                            topLeft = Offset(stroke / 2f, stroke / 2f),
                            size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                            cornerRadius = radius,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke),
                        )
                    }
                }
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = ink.value, maxLines = 1)
        }
    }
}

/**
 * Pick one of a few options: a glass track with the selected option as a solid pill that
 * slides between the others (BitChord's `PillSegmentedControl`, simplified).
 */
@Composable
fun PillSegmentedControl(options: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val glass = LocalGlass.current
    BoxWithConstraints(
        modifier
            .height(40.dp)
            .clip(CircleShape)
            .background(glass.fill)
            .border(1.dp, glass.hairline, CircleShape)
            .padding(3.dp),
    ) {
        val segment = maxWidth / options.size
        val x by animateDpAsState(segment * selected, Motion.defaultSpatial(glass.motion), label = "segment")
        Box(Modifier.offset(x = x).width(segment).fillMaxHeight().clip(CircleShape).background(glass.ink))
        val labelStyle = if (options.size >= 4) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge
        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
            options.forEachIndexed { index, label ->
                val ink by animateColorAsState(if (index == selected) glass.page else glass.inkDim, Motion.fastEffects(), label = "segText")
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(CircleShape)
                        .pressable { onSelect(index) }
                        .semantics { role = Role.Tab; this.selected = index == selected }
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, style = labelStyle, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

/**
 * The scrubber: a hairline capsule with no thumb that thickens under the finger and
 * settles back on release (BitChord's `ThinSlider`, which follows Apple Music's).
 * [fraction] is the position 0..1; [onSeek] gets the dragged position live and
 * [onSeekEnd] the final one. [onScrub] reports when a drag starts and ends.
 */
@Composable
fun ThinSlider(
    fraction: Float,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onScrub: (Boolean) -> Unit = {},
    onSeek: (Float) -> Unit = {},
    onSeekEnd: (Float) -> Unit,
    /** The played part's colour; the ink colour when null. */
    color: Color? = null,
    /** Optional normalized 0..1 Most-Replayed heatmap curve merged directly into the track. */
    heatmap: List<Float>? = null,
) {
    val glass = LocalGlass.current
    // The gesture handlers are set up once; read the latest callbacks through these.
    val scrub by rememberUpdatedState(onScrub)
    val seek by rememberUpdatedState(onSeek)
    val seekEnd by rememberUpdatedState(onSeekEnd)
    var dragging by remember { mutableStateOf<Float?>(null) }
    val thickness by animateDpAsState(if (dragging != null) 10.dp else 5.dp, Motion.fastSpatial(glass.motion), label = "thin")
    val shown = (dragging ?: fraction).coerceIn(0f, 1f)
    Box(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            // TalkBack reads it as a slider and can set it, as it would a Material one.
            .semantics {
                contentDescription = "Seek"
                progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
                if (enabled) setProgress { target -> seekEnd(target.coerceIn(0f, 1f)); true }
            }
            .then(if (!enabled) Modifier else Modifier
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val f = (offset.x / size.width).coerceIn(0f, 1f)
                        seekEnd(f)
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            dragging = (offset.x / size.width).coerceIn(0f, 1f)
                            scrub(true)
                        },
                        onDragEnd = {
                            dragging?.let(seekEnd)
                            dragging = null
                            scrub(false)
                        },
                        onDragCancel = { dragging = null; scrub(false) },
                    ) { change, delta ->
                        change.consume()
                        val next = ((dragging ?: 0f) + delta / size.width).coerceIn(0f, 1f)
                        dragging = next
                        seek(next)
                    }
                })
            .drawBehind {
                val h = thickness.toPx()
                val hasHeat = heatmap != null && heatmap.size >= 5
                val top = if (hasHeat) size.height - h - 6.dp.toPx() else (size.height - h) / 2f
                val radius = CornerRadius(h / 2f)
                val played = color ?: glass.ink
                val splitX = size.width * shown
                if (hasHeat) {
                    val pts = heatmap!!
                    val waveH = (top - 2.dp.toPx()).coerceAtLeast(8.dp.toPx())
                    val step = size.width / (pts.size - 1)
                    val path = androidx.compose.ui.graphics.Path().apply {
                        moveTo(0f, top)
                        pts.forEachIndexed { i, v ->
                            val x = i * step
                            val y = top - waveH * v.coerceIn(0f, 1f)
                            if (i == 0) lineTo(x, y)
                            else {
                                val prevX = (i - 1) * step
                                val prevY = top - waveH * pts[i - 1].coerceIn(0f, 1f)
                                val midX = (prevX + x) * 0.5f
                                cubicTo(midX, prevY, midX, y, x, y)
                            }
                        }
                        lineTo(size.width, top)
                        close()
                    }
                    // Unplayed wave silhouette
                    drawPath(path, color = played.copy(alpha = 0.16f))
                    // Played wave highlight clipped to current playback position
                    drawContext.canvas.save()
                    drawContext.canvas.clipRect(0f, 0f, splitX, top)
                    drawPath(path, color = played.copy(alpha = if (dragging != null) 0.52f else 0.38f))
                    drawContext.canvas.restore()
                }
                drawRoundRect((color ?: glass.ink).copy(alpha = if (color != null) 0.24f else 0.18f), Offset(0f, top),
                    androidx.compose.ui.geometry.Size(size.width, h), radius)
                if (dragging != null && splitX > 2f) {
                    // Subtle optical glow halo along the played track while scrubbing
                    drawRoundRect(
                        played.copy(alpha = 0.28f),
                        Offset(0f, top - 3.dp.toPx()),
                        androidx.compose.ui.geometry.Size(splitX, h + 6.dp.toPx()),
                        CornerRadius((h + 6.dp.toPx()) / 2f),
                    )
                }
                drawRoundRect(played.copy(alpha = if (dragging != null) 1f else 0.9f), Offset(0f, top),
                    androidx.compose.ui.geometry.Size(splitX, h), radius)
            },
    )
}

/**
 * A grey stand-in for content still loading, with a highlight sweeping across it
 * (BitChord's `Skeletons`). The sweep is read while drawing, so a screenful of these
 * redraws without recomposing.
 */
fun Modifier.skeleton(shape: Shape = Shapes.small): Modifier = composed {
    val glass = LocalGlass.current
    val sweep = if (glass.motion) {
        rememberInfiniteTransition(label = "skeleton")
            .animateFloat(-1f, 2f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "sweep")
    } else null
    clip(shape).background(glass.fillStrong).drawWithCache {
        onDrawBehind {
            val t = sweep?.value ?: return@onDrawBehind
            val band = size.width * 0.6f
            val x = t * size.width
            drawRect(Brush.horizontalGradient(
                listOf(Color.Transparent, glass.ink.copy(alpha = 0.07f), Color.Transparent),
                startX = x - band, endX = x + band,
            ))
        }
    }
}

/** A shelf of placeholder cards, laid out like [CardShelf] so nothing jumps when it loads. */
@Composable
fun SkeletonShelf() {
    Box(Modifier.padding(start = Dimens.gutter, top = 22.dp, bottom = 10.dp).width(160.dp).height(22.dp).skeleton(CircleShape))
    Row(Modifier.padding(horizontal = Dimens.gutter), horizontalArrangement = Arrangement.spacedBy(Dimens.gap)) {
        repeat(3) {
            androidx.compose.foundation.layout.Column {
                Box(Modifier.size(Dimens.cardArt).skeleton(Shapes.card))
                Spacer(Modifier.height(10.dp))
                Box(Modifier.width(120.dp).height(14.dp).skeleton(CircleShape))
                Spacer(Modifier.height(6.dp))
                Box(Modifier.width(80.dp).height(12.dp).skeleton(CircleShape))
            }
        }
    }
}

/** Placeholder song rows, laid out like [TrackRow]. */
@Composable
fun SkeletonRows(count: Int = 5) {
    val widths = listOf(0.62f, 0.48f, 0.7f, 0.55f, 0.66f)
    repeat(count) { i ->
        Row(Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(Dimens.rowArt).skeleton(Shapes.art))
            Spacer(Modifier.width(Dimens.gap))
            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth(widths[i % widths.size]).height(14.dp).skeleton(CircleShape))
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth(widths[(i + 2) % widths.size] * 0.6f).height(12.dp).skeleton(CircleShape))
            }
        }
    }
}

/** A section's heading in display type, with an optional "See all" chip. */
@Composable
fun SectionHeader(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = Dimens.gutter, top = 26.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (action != null && onAction != null) GlassChip(action, selected = false, onClick = onAction)
    }
}

/** Three bars bouncing while [playing], still otherwise: marks the song that's playing. */
@Composable
fun EqualizerBars(playing: Boolean, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    val motion = LocalGlass.current.motion && playing
    val bars = if (motion) {
        val transition = rememberInfiniteTransition(label = "eq")
        listOf(
            transition.animateFloat(0.25f, 0.9f, infiniteRepeatable(tween(420), RepeatMode.Reverse), label = "bar0"),
            transition.animateFloat(0.25f, 0.6f, infiniteRepeatable(tween(300), RepeatMode.Reverse), label = "bar1"),
            transition.animateFloat(0.25f, 0.8f, infiniteRepeatable(tween(520), RepeatMode.Reverse), label = "bar2"),
        )
    } else null
    Spacer(
        modifier
            .size(18.dp)
            .semantics { contentDescription = "Playing" }
            .drawBehind {
                val gap = 2.dp.toPx()
                val barWidth = ((size.width - gap * 2f) / 3f).coerceAtLeast(1f)
                val radius = CornerRadius(1.dp.toPx())
                fun drawBar(index: Int, fraction: Float) {
                    val h = (size.height * fraction).coerceAtLeast(1f)
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(index * (barWidth + gap), size.height - h),
                        size = androidx.compose.ui.geometry.Size(barWidth, h),
                        cornerRadius = radius,
                    )
                }
                drawBar(0, bars?.get(0)?.value ?: (0.9f * 0.6f))
                drawBar(1, bars?.get(1)?.value ?: (0.6f * 0.6f))
                drawBar(2, bars?.get(2)?.value ?: (0.8f * 0.6f))
            },
    )
}
