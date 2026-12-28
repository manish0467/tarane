package org.ytm.app

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.ytm.app.core.Dimens
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.LocalNowPlayingColors
import org.ytm.app.core.Shapes
import org.ytm.app.core.glassFill
import org.ytm.app.core.pressable

/**
 * High-contrast, glanceable full-screen Driving / Car Mode with oversized transport controls
 * and swipe-anywhere horizontal track skipping.
 */
@Composable
internal fun CarModeOverlay(
    model: PlayerModel,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val activity = context as? android.app.Activity
    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val state by model.state.collectAsStateWithLifecycle()
    val song = state.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val id = song?.mediaId?.substringBefore('/').orEmpty()
    val revision by model.accountRevision.collectAsStateWithLifecycle()
    var liked by remember(id, revision) { mutableStateOf(false) }
    var position by remember(id) { mutableLongStateOf(model.position()) }
    var dragDelta by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(id, revision) {
        if (id.isBlank()) return@LaunchedEffect
        try { liked = model.liked(id) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) {}
    }
    LaunchedEffect(id, state.playing) {
        do {
            position = model.position()
            delay(500)
        } while (state.playing)
    }

    NowPlayingTheme {
        val glass = LocalGlass.current
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF07070B))
                .pointerInput(id) {
                    val threshold = with(density) { 88.dp.toPx() }
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (dragDelta < -threshold) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                model.next()
                            } else if (dragDelta > threshold) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                model.previous()
                            }
                            dragDelta = 0f
                        },
                        onDragCancel = { dragDelta = 0f },
                    ) { change, delta ->
                        change.consume()
                        dragDelta += delta
                    }
                },
        ) {
            if (song != null) {
                MeshBackdrop(LocalNowPlayingColors.current, song.mediaId)
            }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))

            Column(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Header: Driving Mode badge + big Exit button
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        Modifier
                            .glassFill(CircleShape, strong = true)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.DirectionsCar, null, tint = glass.glow, modifier = Modifier.size(20.dp))
                        Text("Driving Mode", style = MaterialTheme.typography.titleSmall, color = glass.ink)
                    }
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .glassFill(CircleShape, strong = true)
                            .pressable(haptic = true, onClick = onClose)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Filled.Close, null, tint = glass.ink, modifier = Modifier.size(20.dp))
                        Text("Exit", style = MaterialTheme.typography.labelLarge, color = glass.ink)
                    }
                }

                // Center: Large glanceable artwork + big title/artist
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (song != null) {
                        Cover(song, Modifier.size(210.dp).shadow(28.dp, Shapes.card), Shapes.card)
                        Column(
                            Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                song.mediaMetadata.title?.toString().orEmpty(),
                                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                song.mediaMetadata.artist?.toString().orEmpty(),
                                style = MaterialTheme.typography.titleLarge,
                                color = Color.White.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        Text("Nothing playing", style = MaterialTheme.typography.headlineMedium, color = Color.White)
                    }
                    Text(
                        "Swipe anywhere left or right to skip tracks",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.55f),
                    )
                }

                // Bottom: High-contrast progress bar + oversized touch targets
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    val progress = if (state.duration > 0) (position.toFloat() / state.duration).coerceIn(0f, 1f) else 0f
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                        color = Color.White,
                        trackColor = Color.White.copy(alpha = 0.20f),
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(74.dp)
                                .clip(CircleShape)
                                .glassFill(CircleShape, strong = true)
                                .pressable(haptic = true) { model.previous() }
                                .semantics { contentDescription = "Previous track" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.SkipPrevious, null, tint = Color.White, modifier = Modifier.size(40.dp))
                        }

                        Box(
                            Modifier
                                .size(96.dp)
                                .shadow(24.dp, CircleShape, ambientColor = glass.glow, spotColor = glass.glow)
                                .clip(CircleShape)
                                .background(Color.White)
                                .pressable(haptic = true) { model.toggle() }
                                .semantics { contentDescription = if (state.playing) "Pause" else "Play" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                null,
                                tint = Color(0xFF0E0A0A),
                                modifier = Modifier.size(52.dp),
                            )
                        }

                        Box(
                            Modifier
                                .size(74.dp)
                                .clip(CircleShape)
                                .glassFill(CircleShape, strong = true)
                                .pressable(haptic = true) { model.next() }
                                .semantics { contentDescription = "Next track" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.SkipNext, null, tint = Color.White, modifier = Modifier.size(40.dp))
                        }
                    }

                    if (id.isNotBlank()) {
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .glassFill(CircleShape, strong = true)
                                .pressable(haptic = true) {
                                    scope.launch {
                                        val next = !liked
                                        runCatching { model.like(id, next) }.onSuccess { liked = next }
                                    }
                                }
                                .padding(horizontal = 24.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                null,
                                tint = if (liked) glass.glow else Color.White,
                                modifier = Modifier.size(26.dp),
                            )
                            Text(
                                if (liked) "Liked" else "Like song",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                            )
                        }
                    }
                    Spacer(Modifier.height(Dimens.gap))
                }
            }
        }
    }
}
