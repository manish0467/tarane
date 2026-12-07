package org.ytm.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.ytm.app.core.rememberTick
import org.ytm.app.playback.JamControls
import org.ytm.app.playback.JamReaction
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** One reaction on its way up: where it starts across the screen, and how far it sways. */
private class Floater(val id: Long, val reaction: JamReaction, val x: Float, val sway: Float, val turns: Float)

/** At most this many float at once; a flood drops the oldest. */
private const val MOST = 24
private const val RISE_MS = 2800

/**
 * Jam reactions floating up the right side of the screen, as on a live stream: everyone's,
 * with the sender's name under theirs. Over the whole app, so they show wherever you are.
 * Takes no touches.
 */
@Composable
internal fun JamReactionsOverlay(modifier: Modifier = Modifier) {
    val floaters = remember { mutableStateListOf<Floater>() }
    LaunchedEffect(Unit) {
        var next = 0L
        JamControls.reactions.collect { reaction ->
            if (floaters.size >= MOST) floaters.removeAt(0)
            floaters += Floater(next++, reaction, x = 0.68f + Random.nextFloat() * 0.2f,
                sway = 10f + Random.nextFloat() * 14f, turns = 1f + Random.nextFloat())
        }
    }
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        for (floater in floaters) key(floater.id) {
            Rising(floater, width, height) { floaters.remove(floater) }
        }
    }
}

@Composable
private fun Rising(floater: Floater, width: Float, height: Float, done: () -> Unit) {
    val density = LocalDensity.current
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(RISE_MS, easing = LinearOutSlowInEasing))
        done()
    }
    // From above the mini player and navigation, up a little under half the screen.
    val start = height - with(density) { 190.dp.toPx() }
    val rise = height * 0.45f
    val sway = with(density) { floater.sway.dp.toPx() }
    Column(
        Modifier.graphicsLayer {
            val p = progress.value
            translationX = floater.x * width - size.width / 2 + sin(p * 2 * PI.toFloat() * floater.turns) * sway
            translationY = start - p * rise - size.height
            // Pops in, then fades over the last third.
            val grow = (p / 0.12f).coerceAtMost(1f)
            scaleX = 0.4f + 0.6f * grow
            scaleY = scaleX
            alpha = if (p < 0.66f) 1f else ((1f - p) / 0.34f).coerceIn(0f, 1f)
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(floater.reaction.emoji, fontSize = 34.sp)
        if (!floater.reaction.you) Text(
            floater.reaction.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelSmall, color = Color.White,
            modifier = Modifier.background(Color.Black.copy(alpha = 0.45f), CircleShape).padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

/** The reactions to send, in a row: each pops as it's tapped and floats up for everyone. */
@Composable
internal fun ReactionBar(modifier: Modifier = Modifier) {
    val tick = rememberTick()
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        for (emoji in JamControls.emoji) {
            val pop = remember { Animatable(1f) }
            val scope = rememberCoroutineScope()
            Box(
                Modifier.size(44.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }.clip(CircleShape)
                    .clickable {
                        tick()
                        JamControls.react(emoji)
                        scope.launch { pop.snapTo(1.35f); pop.animateTo(1f, spring(dampingRatio = 0.4f)) }
                    }
                    .semantics { contentDescription = "Send $emoji to the Jam" },
                contentAlignment = Alignment.Center,
            ) { Text(emoji, fontSize = 24.sp) }
        }
    }
}
