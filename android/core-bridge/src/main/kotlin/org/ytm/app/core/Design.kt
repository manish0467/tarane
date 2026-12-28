package org.ytm.app.core

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.random.Random

/**
 * The colours the glass surfaces, text and glows are drawn in, for the theme in use.
 * The app's theme provides it; components read it rather than Material's scheme where
 * Material has no matching role (hairlines, glass fills, the glow).
 */
/** Interface visual style: crisp elevated New UI or translucent frosted Glass UI. */
enum class UiStyle(val label: String) {
    MODERN("New UI"),
    GLASS("Glass UI"),
}

@Immutable
data class Glass(
    val dark: Boolean,
    /** The page under everything. */
    val page: Color,
    /** A surface raised a step above the page. */
    val raised: Color,
    /** Faint and stronger glass fills (buttons, chips, bars). */
    val fill: Color,
    val fillStrong: Color,
    /** Hairline borders on glass. */
    val hairline: Color,
    val hairlineStrong: Color,
    val ink: Color,
    val inkDim: Color,
    val inkFaint: Color,
    /** The accent at full strength, for glows and fills (not for text). */
    val glow: Color,
    /** Whether blur is worth its cost on this device. */
    val blur: Boolean = true,
    /** Whether ambient motion (drift, sheen) should run. */
    val motion: Boolean = true,
    /** Active interface style chosen in Settings → Appearance. */
    val style: UiStyle = UiStyle.MODERN,
)

val LocalGlass = staticCompositionLocalOf {
    Glass(
        dark = true, page = Color(0xFF0B0707), raised = Color(0xFF120B0B),
        fill = Color(0x09FFF0E6), fillStrong = Color(0x10FFF0E6),
        hairline = Color(0x17FFECE1), hairlineStrong = Color(0x29FFECE1),
        ink = Color(0xFFF6EFE9), inkDim = Color(0xFFC9BCB3), inkFaint = Color(0xFF8F8079),
        glow = Color(ArtAccent.DEFAULT),
    )
}

/** Motion shared by every screen: M3 Expressive physics springs plus legacy durations for fades. */
object Motion {
    val easeOut = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    const val QUICK = 200
    const val STANDARD = 350
    const val SLOW = 700

    private val fastSpatialSpring = spring<Any>(dampingRatio = 0.6f, stiffness = 800f)
    private val fastSpatialReduced = spring<Any>(dampingRatio = 1.0f, stiffness = 800f)
    private val defaultSpatialSpring = spring<Any>(dampingRatio = 0.8f, stiffness = 380f)
    private val defaultSpatialReduced = spring<Any>(dampingRatio = 1.0f, stiffness = 380f)
    private val slowSpatialSpring = spring<Any>(dampingRatio = 0.8f, stiffness = 200f)
    private val slowSpatialReduced = spring<Any>(dampingRatio = 1.0f, stiffness = 200f)
    private val fastEffectsSpring = spring<Any>(dampingRatio = 1.0f, stiffness = 3800f)
    private val defaultEffectsSpring = spring<Any>(dampingRatio = 1.0f, stiffness = 1600f)
    private val slowEffectsSpring = spring<Any>(dampingRatio = 1.0f, stiffness = 800f)

    /** Spatial springs for position, size, and shape; critically damped when reduced motion is on. */
    @Suppress("UNCHECKED_CAST")
    fun <T> fastSpatial(motion: Boolean = true): FiniteAnimationSpec<T> =
        (if (motion) fastSpatialSpring else fastSpatialReduced) as FiniteAnimationSpec<T>

    @Suppress("UNCHECKED_CAST")
    fun <T> defaultSpatial(motion: Boolean = true): FiniteAnimationSpec<T> =
        (if (motion) defaultSpatialSpring else defaultSpatialReduced) as FiniteAnimationSpec<T>

    @Suppress("UNCHECKED_CAST")
    fun <T> slowSpatial(motion: Boolean = true): FiniteAnimationSpec<T> =
        (if (motion) slowSpatialSpring else slowSpatialReduced) as FiniteAnimationSpec<T>

    /** Effects springs for color and opacity: always damping 1.0 (no overshoot). */
    @Suppress("UNCHECKED_CAST")
    fun <T> fastEffects(): FiniteAnimationSpec<T> = fastEffectsSpring as FiniteAnimationSpec<T>

    @Suppress("UNCHECKED_CAST")
    fun <T> defaultEffects(): FiniteAnimationSpec<T> = defaultEffectsSpring as FiniteAnimationSpec<T>

    @Suppress("UNCHECKED_CAST")
    fun <T> slowEffects(): FiniteAnimationSpec<T> = slowEffectsSpring as FiniteAnimationSpec<T>
}

/**
 * A corner that eases into its straight edges instead of meeting them at a circle's
 * tangent: the "continuous" corner of iOS and of the desktop's sleeve. Built from two
 * cubic curves per corner, with the curve starting [smoothing] further along each edge.
 */
class SmoothCornerShape(private val radius: Dp, private val smoothing: Float = 0.6f) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val half = min(size.width, size.height) / 2f
        val r = min(with(density) { radius.toPx() }, half)
        // How far along each edge the curve begins, capped so opposite corners never cross.
        val p = min(r * (1f + smoothing), half)
        // How far the control points sit from the curve's ends, toward the corner: 0.5523
        // of the reach is a circle; more pulls the curve into the corner's shoulders.
        val c = p * (0.5523f + 0.25f * smoothing)
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(p, 0f)
            lineTo(w - p, 0f)
            cubicTo(w - p + c, 0f, w, p - c, w, p)
            lineTo(w, h - p)
            cubicTo(w, h - p + c, w - p + c, h, w - p, h)
            lineTo(p, h)
            cubicTo(p - c, h, 0f, h - p + c, 0f, h - p)
            lineTo(0f, p)
            cubicTo(0f, p - c, p - c, 0f, p, 0f)
            close()
        }
        return Outline.Generic(path)
    }
}

/** Scales to [pressed] while pressed, implemented as a lightweight [Modifier.Node] with zero idle coroutines. */
fun Modifier.pressScale(interaction: MutableInteractionSource, pressed: Float = 0.97f): Modifier =
    this then InteractionPressScaleElement(interaction, pressed)

/** [clickable] with press scale, M3 state-layer ripple/focus indication, and optional light haptic tick. */
fun Modifier.pressable(enabled: Boolean = true, haptic: Boolean = false, onClick: () -> Unit): Modifier =
    if (!haptic) {
        this then PointerPressScaleElement(enabled = enabled, pressed = 0.97f, hapticRef = null) then
            Modifier.clickable(enabled = enabled, onClick = onClick)
    } else {
        val ref = HapticClickRef(onClick)
        this then PointerPressScaleElement(enabled = enabled, pressed = 0.97f, hapticRef = ref) then
            Modifier.clickable(enabled = enabled, onClick = ref::invoke)
    }

private class HapticClickRef(private val onClick: () -> Unit) {
    var trigger: (() -> Unit)? = null
    fun invoke() {
        trigger?.invoke()
        onClick()
    }
}

private class PointerPressScaleElement(
    private val enabled: Boolean,
    private val pressed: Float,
    private val hapticRef: HapticClickRef?,
) : ModifierNodeElement<PointerPressScaleNode>() {
    override fun create() = PointerPressScaleNode(enabled, pressed, hapticRef)

    override fun update(node: PointerPressScaleNode) {
        node.update(enabled, pressed, hapticRef)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "pressableScale"
        properties["enabled"] = enabled
        properties["pressed"] = pressed
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PointerPressScaleElement) return false
        return enabled == other.enabled && pressed == other.pressed && hapticRef === other.hapticRef
    }

    override fun hashCode(): Int {
        var result = enabled.hashCode()
        result = 31 * result + pressed.hashCode()
        result = 31 * result + (hapticRef?.let(System::identityHashCode) ?: 0)
        return result
    }
}

private class PointerPressScaleNode(
    private var enabled: Boolean,
    private var pressed: Float,
    private var hapticRef: HapticClickRef?,
) : Modifier.Node(), PointerInputModifierNode, DrawModifierNode, CompositionLocalConsumerModifierNode {
    override val shouldAutoInvalidate: Boolean get() = false

    private var scaleAnim: Animatable<Float, *>? = null
    private var animJob: Job? = null
    private var isDown = false

    override fun onAttach() {
        bindHaptic()
    }

    override fun onDetach() {
        animJob?.cancel()
        animJob = null
        isDown = false
    }

    override fun onReset() {
        animJob?.cancel()
        animJob = null
        isDown = false
        scaleAnim = null
    }

    fun update(enabled: Boolean, pressed: Float, hapticRef: HapticClickRef?) {
        val wasEnabled = this.enabled
        this.enabled = enabled
        this.pressed = pressed
        this.hapticRef = hapticRef
        bindHaptic()
        if (wasEnabled && !enabled && isDown) setPressed(false)
    }

    private fun bindHaptic() {
        hapticRef?.trigger = {
            if (isAttached) {
                currentValueOf(LocalHapticFeedback).performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }

    private fun setPressed(down: Boolean) {
        if (isDown == down) return
        isDown = down
        if (!isAttached) return
        val anim = scaleAnim ?: Animatable(1f).also { scaleAnim = it }
        val target = if (down) pressed else 1f
        val motion = currentValueOf(LocalGlass).motion
        animJob?.cancel()
        animJob = coroutineScope.launch {
            anim.animateTo(target, Motion.fastSpatial(motion)) {
                invalidateDraw()
            }
            invalidateDraw()
        }
    }

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (!enabled) return
        if (pass == PointerEventPass.Initial) {
            when (pointerEvent.type) {
                PointerEventType.Press -> setPressed(true)
                PointerEventType.Release, PointerEventType.Exit -> setPressed(false)
            }
        } else if (pass == PointerEventPass.Final && isDown && pointerEvent.type == PointerEventType.Move) {
            if (pointerEvent.changes.any { it.isConsumed }) setPressed(false)
        }
    }

    override fun onCancelPointerInput() {
        setPressed(false)
    }

    override fun ContentDrawScope.draw() {
        val s = scaleAnim?.value ?: 1f
        if (s == 1f) {
            drawContent()
        } else {
            scale(s, s) { this@draw.drawContent() }
        }
    }
}

private data class InteractionPressScaleElement(
    private val interaction: InteractionSource,
    private val pressed: Float,
) : ModifierNodeElement<InteractionPressScaleNode>() {
    override fun create() = InteractionPressScaleNode(interaction, pressed)

    override fun update(node: InteractionPressScaleNode) {
        node.update(interaction, pressed)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "pressScale"
        properties["pressed"] = pressed
    }
}

private class InteractionPressScaleNode(
    private var interaction: InteractionSource,
    private var pressed: Float,
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    override val shouldAutoInvalidate: Boolean get() = false

    private var scaleAnim: Animatable<Float, *>? = null
    private var collectJob: Job? = null
    private var animJob: Job? = null

    override fun onAttach() {
        startCollecting()
    }

    override fun onDetach() {
        collectJob?.cancel()
        animJob?.cancel()
        collectJob = null
        animJob = null
    }

    fun update(interaction: InteractionSource, pressed: Float) {
        val changed = this.interaction !== interaction
        this.interaction = interaction
        this.pressed = pressed
        if (changed && isAttached) startCollecting()
    }

    private fun startCollecting() {
        collectJob?.cancel()
        collectJob = coroutineScope.launch {
            var count = 0
            interaction.interactions.collect { event ->
                when (event) {
                    is PressInteraction.Press -> count++
                    is PressInteraction.Release, is PressInteraction.Cancel -> count = (count - 1).coerceAtLeast(0)
                }
                val anim = scaleAnim ?: Animatable(1f).also { scaleAnim = it }
                val target = if (count > 0) pressed else 1f
                val motion = currentValueOf(LocalGlass).motion
                animJob?.cancel()
                animJob = coroutineScope.launch {
                    anim.animateTo(target, Motion.fastSpatial(motion)) { invalidateDraw() }
                    invalidateDraw()
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val s = scaleAnim?.value ?: 1f
        if (s == 1f) drawContent() else scale(s, s) { this@draw.drawContent() }
    }
}

/** A light tick for play, like and skip. */
@Composable
fun rememberTick(): () -> Unit {
    val haptics = LocalHapticFeedback.current
    return remember(haptics) { { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) } }
}

private val grain: Bitmap by lazy {
    val n = 96
    val random = Random(7)
    val pixels = IntArray(n * n) {
        val v = random.nextInt(256)
        (random.nextInt(40, 90) shl 24) or (v shl 16) or (v shl 8) or v
    }
    Bitmap.createBitmap(pixels, n, n, Bitmap.Config.ARGB_8888)
}

/**
 * Film grain over a large dark area, as the website lays over its hero, so wide fields of
 * near-black don't look flat. One small tiled bitmap: drawing it costs a single shader fill.
 */
fun Modifier.grain(alpha: Float = 0.16f): Modifier = drawWithCache {
    val brush = ShaderBrush(BitmapShader(grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT))
    onDrawWithContent {
        drawContent()
        drawRect(brush, alpha = alpha)
    }
}

/** The accent made more vivid for glows and fills: saturation lifted, never past full. */
fun vivid(color: Color): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(android.graphics.Color.argb(255,
        (color.red * 255).toInt(), (color.green * 255).toInt(), (color.blue * 255).toInt()), hsv)
    hsv[1] = (hsv[1] * 1.15f + 0.05f).coerceAtMost(1f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

/** Default sizes for the shapes, so every screen uses the same corners. */
object Shapes {
    val card: Shape = SmoothCornerShape(22.dp)
    val art: Shape = SmoothCornerShape(14.dp)
    val small: Shape = SmoothCornerShape(8.dp)
}

/**
 * Room the floating chrome takes at the top (the status bar) and bottom (mini player,
 * tab bar and navigation bar). Scrolling pages add it to their content padding so
 * their first and last items clear the bars while everything else scrolls under them.
 */
val LocalChromePadding = staticCompositionLocalOf { androidx.compose.foundation.layout.PaddingValues() }

/** [LocalChromePadding] plus extra room at the bottom, for a list's contentPadding. */
@Composable
fun chromePadding(extraBottom: Dp = 16.dp): androidx.compose.foundation.layout.PaddingValues {
    val chrome = LocalChromePadding.current
    return androidx.compose.foundation.layout.PaddingValues(
        top = chrome.calculateTopPadding(),
        bottom = chrome.calculateBottomPadding() + extraBottom,
    )
}

/** Links that open a song, album, playlist or artist on music.youtube.com. */
object Links {
    fun song(id: String) = "https://music.youtube.com/watch?v=$id"
    fun playlist(id: String) = "https://music.youtube.com/playlist?list=${id.removePrefix("VL")}"
    fun browse(id: String) = "https://music.youtube.com/browse/$id"
    fun artist(id: String) = "https://music.youtube.com/channel/$id"
    fun of(target: uniffi.ytm_ffi.Target): String = when (target) {
        is uniffi.ytm_ffi.Target.Song -> song(target.track.id)
        is uniffi.ytm_ffi.Target.Album -> browse(target.id)
        is uniffi.ytm_ffi.Target.Playlist -> playlist(target.id)
        is uniffi.ytm_ffi.Target.Artist -> artist(target.id)
    }
}

/** Opens Android's share sheet for [url], with [title] as the subject. */
fun share(context: android.content.Context, title: String, url: String) {
    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(android.content.Intent.EXTRA_SUBJECT, title)
        .putExtra(android.content.Intent.EXTRA_TEXT, url)
    context.startActivity(android.content.Intent.createChooser(send, title).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
}
