package org.ytm.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Nightlight
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.ytm.app.core.Artwork
import org.ytm.app.core.Covers
import org.ytm.app.core.GlassChip
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.Shapes
import org.ytm.app.core.rememberArtColors
import org.ytm.app.playback.AudioSpectrum
import org.ytm.app.playback.LockLyricsState
import org.ytm.app.playback.SpectrumSnapshot
import uniffi.ytm_ffi.Thumb
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class StandByLayout(val label: String) {
    CLOCK_SPECTRUM("Clock & Spectrum"),
    LYRICS_FOCUS("Lyrics Focus"),
    PURE_CLOCK("Pure Clock"),
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Full-screen Apple StandBy-inspired Desk Clock & Real-Time PCM Beat Visualizer mode.
 *
 * Adapts smoothly between portrait and landscape (ideal on a desk/bedside stand), pulses its
 * ambient cover aura to the live bass beat from [AudioSpectrum], draws a live 16-band spectrum,
 * and shows synced karaoke lyrics when available. Keeps the screen awake while open.
 */
@Composable
internal fun StandByModeOverlay(
    model: PlayerModel,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val glass = LocalGlass.current
    val state by model.state.collectAsStateWithLifecycle()
    val spectrum by AudioSpectrum.state.collectAsStateWithLifecycle()
    val liveLyric by LockLyricsState.state.collectAsStateWithLifecycle()

    var layoutMode by remember { mutableStateOf(StandByLayout.CLOCK_SPECTRUM) }
    var controlsVisible by remember { mutableStateOf(true) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Subscribe to real-time PCM spectrum and live synced lyrics only while StandBy Mode is open.
    DisposableEffect(Unit) {
        AudioSpectrum.acquire()
        LockLyricsState.acquireObserver()
        val window = context.findActivity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            AudioSpectrum.release()
            LockLyricsState.releaseObserver()
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Tick digital clock once per second.
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    // Auto-hide controls after 6 seconds for a pure clock & visualizer look.
    LaunchedEffect(controlsVisible) {
        if (controlsVisible) {
            delay(6_000L)
            controlsVisible = false
        }
    }

    val current = state.current
    val title = current?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() } ?: "Tarane"
    val artist = current?.mediaMetadata?.artist?.toString().orEmpty()
    val artUri = current?.mediaMetadata?.artworkUri?.toString()
    val artColors = rememberArtColors(artUri)
    val accent = artColors?.accent ?: glass.glow

    val beatPulse by animateFloatAsState(
        targetValue = if (state.playing) spectrum.bassBeat else 0f,
        animationSpec = tween(durationMillis = 90),
        label = "standby_beat",
    )

    val timeStr = remember(nowMs) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMs)) }
    val dateStr = remember(nowMs) { SimpleDateFormat("EEEE, MMM d", Locale.getDefault()).format(Date(nowMs)) }
    val activeLyricLine = liveLyric?.takeIf { it.videoId == current?.mediaId?.substringBefore('/') }?.line
        ?.takeIf { it.isNotBlank() && it != "♪" }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF06060A))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { controlsVisible = !controlsVisible },
    ) {
        val landscape = maxWidth > maxHeight

        // Blurred cover backdrop + beat-reactive ambient glow
        if (artUri != null) {
            Artwork(
                thumbs = listOf(Thumb(artUri, 0u, 0u)),
                modifier = Modifier
                    .fillMaxSize()
                    .blur(72.dp)
                    .alpha(0.32f + beatPulse * 0.14f),
                px = Covers.SMALL,
            )
        }
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val glowRadius = size.maxDimension * (0.58f + beatPulse * 0.18f)
                    drawRect(
                        Brush.radialGradient(
                            colors = listOf(
                                accent.copy(alpha = 0.24f + beatPulse * 0.26f),
                                Color(0xCC06060A),
                            ),
                            center = Offset(size.width * 0.35f, size.height * 0.42f),
                            radius = glowRadius,
                        ),
                    )
                },
        )

        // Main adaptive content
        if (landscape) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 36.dp, vertical = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(32.dp),
            ) {
                // Left: Giant clock & date (or vinyl art)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.Start,
                ) {
                    Text(
                        text = timeStr,
                        style = MaterialTheme.typography.displayLarge.copy(
                            fontSize = if (layoutMode == StandByLayout.PURE_CLOCK) 108.sp else 84.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-2).sp,
                        ),
                        color = Color.White,
                    )
                    Text(
                        text = dateStr.uppercase(),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 2.sp,
                        ),
                        color = accent.copy(alpha = 0.92f),
                    )
                    if (layoutMode != StandByLayout.PURE_CLOCK) {
                        Spacer(Modifier.height(18.dp))
                        LiveSpectrumCanvas(
                            spectrum = spectrum,
                            accent = accent,
                            playing = state.playing,
                            modifier = Modifier.fillMaxWidth().height(62.dp),
                        )
                    }
                }
                if (layoutMode != StandByLayout.PURE_CLOCK) {
                    // Right: Beat-pulsing album cover + track info + live lyric
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (layoutMode == StandByLayout.CLOCK_SPECTRUM && artUri != null) {
                            Box(
                                Modifier
                                    .size(156.dp)
                                    .graphicsLayer {
                                        val s = 1f + beatPulse * 0.055f
                                        scaleX = s
                                        scaleY = s
                                    }
                                    .clip(Shapes.card)
                                    .border(1.5.dp, accent.copy(alpha = 0.45f + beatPulse * 0.35f), Shapes.card),
                            ) {
                                Artwork(
                                    thumbs = listOf(Thumb(artUri, 0u, 0u)),
                                    modifier = Modifier.fillMaxSize(),
                                    px = Covers.LARGE,
                                )
                            }
                            Spacer(Modifier.height(14.dp))
                        }
                        if (layoutMode == StandByLayout.LYRICS_FOCUS && activeLyricLine != null) {
                            Text(
                                text = "“$activeLyricLine”",
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                                textAlign = TextAlign.Center,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(14.dp))
                        }
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                        if (artist.isNotBlank()) {
                            Text(
                                text = artist,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.70f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                        if (layoutMode == StandByLayout.CLOCK_SPECTRUM && activeLyricLine != null) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = activeLyricLine,
                                style = MaterialTheme.typography.bodyMedium,
                                color = accent.copy(alpha = 0.92f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        } else {
            // Portrait StandBy layout
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 28.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = timeStr,
                    style = MaterialTheme.typography.displayLarge.copy(
                        fontSize = if (layoutMode == StandByLayout.PURE_CLOCK) 96.sp else 76.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-2).sp,
                    ),
                    color = Color.White,
                )
                Text(
                    text = dateStr.uppercase(),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 2.sp,
                    ),
                    color = accent.copy(alpha = 0.92f),
                )

                if (layoutMode != StandByLayout.PURE_CLOCK) {
                    Spacer(Modifier.height(28.dp))
                    if (layoutMode == StandByLayout.CLOCK_SPECTRUM && artUri != null) {
                        Box(
                            Modifier
                                .fillMaxWidth(0.58f)
                                .aspectRatio(1f)
                                .graphicsLayer {
                                    val s = 1f + beatPulse * 0.055f
                                    scaleX = s
                                    scaleY = s
                                }
                                .clip(Shapes.card)
                                .border(1.5.dp, accent.copy(alpha = 0.45f + beatPulse * 0.35f), Shapes.card),
                        ) {
                            Artwork(
                                thumbs = listOf(Thumb(artUri, 0u, 0u)),
                                modifier = Modifier.fillMaxSize(),
                                px = Covers.LARGE,
                            )
                        }
                        Spacer(Modifier.height(22.dp))
                    }
                    if (layoutMode == StandByLayout.LYRICS_FOCUS && activeLyricLine != null) {
                        Text(
                            text = "“$activeLyricLine”",
                            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    if (artist.isNotBlank()) {
                        Text(
                            text = artist,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                    if (layoutMode == StandByLayout.CLOCK_SPECTRUM && activeLyricLine != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = activeLyricLine,
                            style = MaterialTheme.typography.bodyMedium,
                            color = accent.copy(alpha = 0.92f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                    LiveSpectrumCanvas(
                        spectrum = spectrum,
                        accent = accent,
                        playing = state.playing,
                        modifier = Modifier.fillMaxWidth().height(68.dp),
                    )
                }
            }
        }

        // Top overlay bar (fade in/out on tap)
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(260)),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Nightlight, null, Modifier.size(16.dp), tint = accent)
                    Text(
                        "StandBy Mode",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                    )
                }
                GlassIconButton(Icons.Filled.Close, "Exit StandBy Mode", size = 40.dp, onClick = onClose)
            }
        }

        // Bottom floating transport + layout switcher (fade in/out on tap)
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(260)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StandByLayout.entries.forEach { mode ->
                        GlassChip(mode.label, selected = layoutMode == mode) { layoutMode = mode }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassIconButton(Icons.Filled.SkipPrevious, "Previous", size = 48.dp) { model.previous() }
                    Box(
                        Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(accent)
                            .clickable { model.toggle() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (state.playing) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    GlassIconButton(Icons.Filled.SkipNext, "Next", size = 48.dp) { model.next() }
                }
            }
        }
    }
}

/** Smooth 16-bar beat-reactive audio spectrum visualizer drawn from live PCM bands. */
@Composable
internal fun LiveSpectrumCanvas(
    spectrum: SpectrumSnapshot,
    accent: Color,
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val count = spectrum.bands.size.coerceAtLeast(1)
        val gap = size.width * 0.018f
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(3f)
        val radius = CornerRadius(barWidth / 2f, barWidth / 2f)
        val centerY = size.height / 2f
        val barBrush = Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.95f), accent.copy(alpha = 0.92f), accent.copy(alpha = 0.45f)),
        )
        for (i in 0 until count) {
            val level = if (playing) spectrum.bands[i].coerceIn(0.06f, 1f) else 0.08f
            val h = (size.height * level).coerceAtLeast(barWidth)
            val x = i * (barWidth + gap)
            drawRoundRect(
                brush = barBrush,
                topLeft = Offset(x, centerY - h / 2f),
                size = Size(barWidth, h),
                cornerRadius = radius,
            )
        }
    }
}
