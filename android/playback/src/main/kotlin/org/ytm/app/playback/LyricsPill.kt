package org.ytm.app.playback

import android.content.Context
import android.graphics.PixelFormat
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.media3.exoplayer.ExoPlayer
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import coil.compose.AsyncImage
import kotlinx.coroutines.flow.StateFlow
import org.ytm.app.core.rememberArtColors
import org.ytm.app.core.vivid

/**
 * Live lyrics' floating pill, at the top of the screen over other apps, for phones
 * without a dynamic island: the cover and the line being sung; tap it for the song,
 * the next line, progress and controls. Needs "Display over other apps".
 */
internal class LyricsPill(
    private val context: Context,
    private val player: ExoPlayer,
    private val state: StateFlow<LiveLine?>,
    private val dismiss: () -> Unit,
) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private var view: ComposeView? = null
    private var owner: OverlayOwner? = null

    fun show() {
        if (view != null) return
        val owner = OverlayOwner().also { this.owner = it }
        val view = ComposeView(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                val line by state.collectAsState()
                line?.let { Pill(it, player, dismiss) }
            }
        }
        this.view = view
        owner.start()
        val density = context.resources.displayMetrics.density
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            // Just under the status bar, clear of the clock, the icons and any island there.
            val statusBar = context.resources.getIdentifier("status_bar_height", "dimen", "android")
                .takeIf { it != 0 }?.let(context.resources::getDimensionPixelSize) ?: (24 * density).toInt()
            y = statusBar + (6 * density).toInt()
            title = "Live lyrics"
        }
        try {
            windows.addView(view, params)
        } catch (_: Exception) {
            // The permission was taken back since we checked.
            this.view = null
            owner.destroy()
        }
    }

    fun hide() {
        val view = view ?: return
        this.view = null
        runCatching { windows.removeViewImmediate(view) }
        owner?.destroy()
        owner = null
    }
}

@Composable
private fun Pill(line: LiveLine, player: ExoPlayer, dismiss: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val accent = rememberArtColors(line.artwork)?.accent?.let(::vivid) ?: Color(0xFFFF4E45)
    val font = rememberAppFont()
    ProvideTextStyle(TextStyle(fontFamily = font, color = Color.White)) {
        Column(
            Modifier
                .padding(horizontal = 10.dp)
                .widthIn(max = if (open) 420.dp else 320.dp)
                .then(if (open) Modifier.fillMaxWidth() else Modifier)
                .shadow(16.dp, RoundedCornerShape(if (open) 30.dp else 24.dp))
                .clip(RoundedCornerShape(if (open) 30.dp else 24.dp))
                .background(Color.Black)
                .clickable(remember { MutableInteractionSource() }, indication = null) { open = !open }
                .animateContentSize(spring(dampingRatio = 0.85f, stiffness = 400f))
                .padding(horizontal = if (open) 18.dp else 8.dp, vertical = if (open) 16.dp else 8.dp),
        ) {
            if (!open) {
                // Collapsed: cover, the line being sung, and the bars.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Cover(line, 32.dp)
                    Spacer(Modifier.width(10.dp))
                    Lyric(line.line, Modifier.weight(1f, fill = false), 14, maxLines = 1)
                    Spacer(Modifier.width(10.dp))
                    Bars(accent, line.playing)
                    Spacer(Modifier.width(8.dp))
                }
                return@Column
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Cover(line, 48.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(line.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(line.artist, color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Bars(accent, line.playing)
                Control(Icons.Filled.Close, "Hide live lyrics", 18, 36) { dismiss() }
            }
            Spacer(Modifier.height(12.dp))
            Lyric(line.line, Modifier.fillMaxWidth(), 17, maxLines = 2)
            line.next?.let {
                Text(it, color = Color.White.copy(alpha = 0.4f), fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(time(line.position), color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
                val progress = if (line.duration > 0) (line.position.toFloat() / line.duration).coerceIn(0f, 1f) else 0f
                Box(Modifier.weight(1f).padding(horizontal = 10.dp).height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.2f))) {
                    Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(accent))
                }
                Text("-" + time((line.duration - line.position).coerceAtLeast(0)), color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                Control(Icons.Filled.SkipPrevious, "Previous", 28, 48) { player.seekToPrevious() }
                Control(if (line.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (line.playing) "Pause" else "Play", 36, 52) {
                    if (player.isPlaying) player.pause() else player.play()
                }
                Control(Icons.Filled.SkipNext, "Next", 28, 48) { player.seekToNext() }
            }
        }
    }
}

/** The app's Inter, looked up by name: the fonts live in the app module, out of this one's reach. */
@Composable
private fun rememberAppFont(): FontFamily? {
    val context = LocalContext.current
    return remember(context) {
        val fonts = listOf("inter_regular" to FontWeight.Normal, "inter_medium" to FontWeight.Medium, "inter_semibold" to FontWeight.SemiBold)
            .mapNotNull { (name, weight) ->
                context.resources.getIdentifier(name, "font", context.packageName).takeIf { it != 0 }?.let { Font(it, weight) }
            }
        if (fonts.isEmpty()) null else FontFamily(fonts)
    }
}

/** The line being sung; a new line rises in as the old one leaves. */
@Composable
private fun Lyric(text: String, modifier: Modifier, size: Int, maxLines: Int) {
    AnimatedContent(text, modifier, transitionSpec = {
        (slideInVertically(tween(260)) { it / 2 } + fadeIn(tween(260))) togetherWith
            (slideOutVertically(tween(200)) { -it / 2 } + fadeOut(tween(160)))
    }, label = "lyric") { shown ->
        Text(shown, fontSize = size.sp, fontWeight = FontWeight.SemiBold,
            maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Cover(line: LiveLine, size: androidx.compose.ui.unit.Dp) {
    AsyncImage(line.artwork, null, Modifier.size(size).clip(RoundedCornerShape(size / 4)).background(Color(0xFF222222)),
        contentScale = ContentScale.Crop)
}

@Composable
private fun Control(icon: ImageVector, label: String, size: Int, touch: Int, action: () -> Unit) {
    IconButton(onClick = action, Modifier.size(touch.dp)) {
        Icon(icon, label, Modifier.size(size.dp), tint = Color.White)
    }
}

/** Four bars in the song's colour, bouncing while it plays and resting when paused. */
@Composable
private fun Bars(color: Color, playing: Boolean) {
    val beat = rememberInfiniteTransition(label = "bars")
    Row(Modifier.height(18.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(420, 300, 520, 360).forEach { period ->
            val level by beat.animateFloat(0.3f, 1f, infiniteRepeatable(tween(period), RepeatMode.Reverse), label = "bar")
            Box(Modifier.width(3.dp).fillMaxHeight().graphicsLayer { scaleY = if (playing) level else 0.3f }
                .clip(CircleShape).background(color))
        }
    }
}

private fun time(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

/** What a ComposeView outside an activity needs: a lifecycle and somewhere to save state. */
private class OverlayOwner : SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    fun start() {
        saved.performRestore(null as Bundle?)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}
