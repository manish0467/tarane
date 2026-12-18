package org.ytm.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.LocalHazeState
import org.ytm.app.core.Motion
import org.ytm.app.core.glassSurface
import org.ytm.app.core.pressable
import kotlin.math.roundToInt

internal class TabItem(val route: String, val title: String, val icon: ImageVector, val selectedIcon: ImageVector)

/**
 * The tab bar as a floating glass pill (BitChord's `FloatingTabBar`): the page blurs
 * through it, and the selected tab is a solid pill that slides between the others.
 */
@Composable
internal fun FloatingTabBar(tabs: List<TabItem>, selected: String, modifier: Modifier = Modifier, open: (TabItem) -> Unit) {
    val glass = LocalGlass.current
    val count = tabs.size.coerceAtLeast(1)
    val index = tabs.indexOfFirst { it.route == selected }.coerceAtLeast(0)
    val fractionState = animateFloatAsState(
        targetValue = index.toFloat() / count,
        animationSpec = Motion.defaultSpatial(glass.motion),
        label = "tab",
    )
    Box(modifier.fillMaxWidth().glassSurface(CircleShape, strong = true).padding(6.dp)) {
        Box(
            Modifier
                .matchParentSize()
                .layout { measurable, constraints ->
                    val itemWidth = constraints.maxWidth / count
                    val placeable = measurable.measure(Constraints.fixed(itemWidth, constraints.maxHeight))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val xOffset = (constraints.maxWidth * fractionState.value).roundToInt()
                        placeable.placeRelative(xOffset, 0)
                    }
                }
                .clip(CircleShape)
                .background(glass.ink),
        )
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { i, tab ->
                val on = i == index
                val ink by animateColorAsState(if (on) glass.page else glass.inkDim, Motion.fastEffects(), label = "tabInk")
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(CircleShape)
                        .pressable(haptic = true) { open(tab) }
                        .semantics { role = Role.Tab; this.selected = on }
                        .padding(horizontal = 2.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(if (on) tab.selectedIcon else tab.icon, null, Modifier.size(22.dp), tint = ink)
                    Text(
                        tab.title,
                        style = MaterialTheme.typography.labelSmall,
                        color = ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/**
 * Apple's scroll edge at the top (BitChord's `TopFadeBlur`): what scrolls up under the
 * status bar is frosted, hardest at the very top and easing out just below. Blur only,
 * no tint. Without blur it falls back to a fade into the page colour.
 */
@Composable
internal fun TopEdgeBlur(modifier: Modifier = Modifier) {
    val glass = LocalGlass.current
    val haze = LocalHazeState.current
    val height = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 20.dp
    val strip = modifier.fillMaxWidth().height(height)
    if (haze != null && glass.blur) {
        Box(strip.hazeEffect(haze, HazeStyle(backgroundColor = glass.page, tint = HazeTint(glass.page.copy(alpha = 0.25f)), blurRadius = 18.dp, noiseFactor = 0f)) {
            progressive = HazeProgressive.verticalGradient(startIntensity = 1f, endIntensity = 0f)
        })
    } else {
        Box(strip.background(Brush.verticalGradient(listOf(glass.page.copy(alpha = 0.92f), Color.Transparent))))
    }
}

/** A fade into the page under the floating bars, so content dissolves rather than being cut. */
@Composable
internal fun BottomScrim(height: Dp, modifier: Modifier = Modifier) {
    val glass = LocalGlass.current
    Box(modifier.fillMaxWidth().height(height).background(
        Brush.verticalGradient(listOf(Color.Transparent, glass.page.copy(alpha = 0.72f), glass.page.copy(alpha = 0.94f))),
    ))
}
