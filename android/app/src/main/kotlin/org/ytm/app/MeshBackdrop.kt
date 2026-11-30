package org.ytm.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import org.ytm.app.core.ArtColors
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.grain
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Where each of the four blobs rests, as fractions of the screen (top-left, top-right, bottom-left, bottom-right). */
private val Anchors = listOf(Offset(0.15f, 0.12f), Offset(0.88f, 0.22f), Offset(0.18f, 0.78f), Offset(0.85f, 0.9f))

/**
 * Now Playing's backdrop: four luminous blobs in the cover's own colours, drawn as soft
 * radial gradients that melt into a mesh (after BitChord's `MeshGradient`, which follows
 * Apple Music). A new song's colours crossfade over 1.4 s. The blobs drift when the song
 * changes and then come to rest: a still mesh looks the same and costs nothing to keep.
 */
@Composable
internal fun MeshBackdrop(colors: ArtColors?, songKey: String, modifier: Modifier = Modifier) {
    val glass = LocalGlass.current
    val fallback = glass.glow
    val target = colors?.mesh ?: List(4) { fallback }
    val mesh = target.map { animateColorAsState(it, tween(1400), label = "mesh").value }
    val drift = remember { Animatable(0f) }
    LaunchedEffect(songKey, glass.motion) {
        if (!glass.motion) { drift.snapTo(0f); return@LaunchedEffect }
        drift.snapTo(0f)
        drift.animateTo(1f, tween(9000, easing = LinearEasing))
    }
    Box(
        modifier.fillMaxSize().background(Color(0xFF07050A)).drawBehind {
            // An eased-out swell: the blobs wander most early on, then settle where they rest.
            val t = drift.value
            val swell = sin(t * PI).toFloat() * (1f - t * 0.5f)
            val reach = max(size.width, size.height) * 0.75f
            mesh.forEachIndexed { i, color ->
                val angle = (t * 2.0 * PI + i * PI / 2).toFloat()
                val anchor = Anchors[i]
                val center = Offset(
                    size.width * (anchor.x + 0.12f * swell * cos(angle)),
                    size.height * (anchor.y + 0.08f * swell * sin(angle)),
                )
                drawRect(Brush.radialGradient(listOf(color.copy(alpha = 0.85f), color.copy(alpha = 0f)), center, reach))
            }
            // Darken toward the controls so white text stays readable on any cover.
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.18f), Color.Black.copy(alpha = 0.32f), Color.Black.copy(alpha = 0.62f))))
        }.grain(0.10f),
    )
}
