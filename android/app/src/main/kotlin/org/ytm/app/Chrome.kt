package org.ytm.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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

internal class TabItem(val route: String, val title: String, val icon: ImageVector, val selectedIcon: ImageVector)

/**
 * The tab bar as a floating glass pill (BitChord's `FloatingTabBar`): the page blurs
 * through it, and the selected tab is a solid pill that slides between the others.
 */
@Composable
internal fun FloatingTabBar(tabs: List<TabItem>, selected: String, modifier: Modifier = Modifier, open: (TabItem) -> Unit) {
    val glass = LocalGlass.current
    val index = tabs.indexOfFirst { it.route == selected }.coerceAtLeast(0)
    BoxWithConstraints(modifier.fillMaxWidth().height(64.dp).glassSurface(CircleShape, strong = true).padding(6.dp)) {
        val width: Dp = maxWidth / tabs.size
        val x by animateDpAsState(width * index, tween(Motion.STANDARD, easing = Motion.easeOut), label = "tab")
        Box(Modifier.offset(x = x).width(width).fillMaxHeight().clip(CircleShape).background(glass.ink))
        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
            tabs.forEachIndexed { i, tab ->
                val on = i == index
                val ink by animateColorAsState(if (on) glass.page else glass.inkDim, tween(Motion.QUICK), label = "tabInk")
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(CircleShape)
                        .pressable(haptic = true) { open(tab) }
                        .semantics { role = Role.Tab; this.selected = on },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(if (on) tab.selectedIcon else tab.icon, null, Modifier.size(22.dp), tint = ink)
                    Text(tab.title, style = MaterialTheme.typography.labelSmall, color = ink)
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
