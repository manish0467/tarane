package org.ytm.app

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.widget.VideoView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import org.ytm.app.core.ArtistClip
import org.ytm.app.core.ArtistClipSource
import org.ytm.app.core.ArtistReelsFeed
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassChip
import org.ytm.app.core.InstagramReelResolver
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MusicRepository

/** Full-screen inline Reel dialog using Media3 ExoPlayer (resolves `/embed/` MP4 without leaving Tarane). */
@Composable
fun InlineReelPlayerDialog(
    urlOrShortcode: String,
    title: String = "Instagram Reel",
    directVideoUrl: String? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var mp4Url by remember(urlOrShortcode, directVideoUrl) { mutableStateOf<String?>(null) }
    var failed by remember(urlOrShortcode, directVideoUrl) { mutableStateOf(false) }
    var attempt by remember(urlOrShortcode, directVideoUrl) { mutableStateOf(0) }
    var muted by remember { mutableStateOf(false) }
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var mediaPlayerRef by remember { mutableStateOf<android.media.MediaPlayer?>(null) }

    LaunchedEffect(urlOrShortcode, directVideoUrl, attempt) {
        failed = false
        mp4Url = null
        val preResolved = directVideoUrl?.takeIf { attempt == 0 && InstagramReelResolver.isAllowedCdnUrl(it) }
        val resolved = preResolved ?: InstagramReelResolver.resolveMp4(urlOrShortcode)
        if (resolved == null) {
            failed = true
        } else {
            mp4Url = resolved
        }
    }
    LaunchedEffect(muted, mediaPlayerRef) {
        val v = if (muted) 0f else 1f
        runCatching { mediaPlayerRef?.setVolume(v, v) }
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
            mediaPlayerRef = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val activeUrl = mp4Url
            if (activeUrl != null) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            videoViewRef = this
                            setVideoURI(Uri.parse(activeUrl))
                            setOnPreparedListener { mp ->
                                mediaPlayerRef = mp
                                mp.isLooping = true
                                val v = if (muted) 0f else 1f
                                mp.setVolume(v, v)
                                start()
                            }
                            setOnErrorListener { _, _, _ ->
                                failed = true
                                true
                            }
                        }
                    },
                    update = { view ->
                        videoViewRef = view
                    },
                    modifier = Modifier.fillMaxSize().clickable {
                        val view = videoViewRef ?: return@clickable
                        if (view.isPlaying) view.pause() else view.start()
                    },
                )
            } else if (failed) {
                Column(
                    Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Couldn't load Reel video inline.", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassButton("Retry", Icons.Filled.Refresh) { attempt++ }
                        GlassButton("Open on Instagram", Icons.AutoMirrored.Filled.OpenInNew) {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(urlOrShortcode)))
                            }
                        }
                    }
                }
            } else {
                CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
            }

            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row {
                    IconButton(onClick = { muted = !muted }) {
                        Icon(
                            if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            "Toggle mute",
                            tint = Color.White,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, "Close", tint = Color.White)
                    }
                }
            }
        }
    }
}

private enum class ClipFilter(val label: String) {
    FOR_YOU("For You"),
    REELS("Instagram Reels"),
    YOUTUBE("YouTube Clips"),
}

/**
 * Opt-in vertical swipeable feed of Instagram Reels & YouTube Shorts strictly from artists
 * the listener follows or plays.
 */
@Composable
fun ArtistReelsScreen(
    music: MusicRepository,
    artists: List<Pair<String, String?>>,
    onOpenArtist: (String) -> Unit,
    onPlayArtist: (String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val glass = LocalGlass.current
    val feed = remember(music) { ArtistReelsFeed(music) }
    var allClips by remember { mutableStateOf<List<ArtistClip>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var filter by remember { mutableStateOf(ClipFilter.FOR_YOU) }
    var inlineReel by remember { mutableStateOf<ArtistClip?>(null) }

    LaunchedEffect(artists) {
        loading = true
        allClips = runCatching { feed.load(artists) }.getOrDefault(emptyList())
        loading = false
    }

    inlineReel?.let { clip ->
        InlineReelPlayerDialog(
            urlOrShortcode = clip.externalUrl,
            title = clip.artistName,
            directVideoUrl = clip.videoUrl,
            onDismiss = { inlineReel = null },
        )
    }

    val clips = remember(allClips, filter) {
        when (filter) {
            ClipFilter.FOR_YOU -> allClips
            ClipFilter.REELS -> allClips.filter { it.source == ArtistClipSource.INSTAGRAM_REEL }
            ClipFilter.YOUTUBE -> allClips.filter { it.source == ArtistClipSource.YOUTUBE_SHORT }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (loading) {
            CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
        } else if (clips.isEmpty()) {
            Column(
                Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("No artist clips right now", style = MaterialTheme.typography.titleMedium, color = Color.White)
                Text(
                    "Follow artists or connect Instagram in Settings to see Reels & Shorts from artists you play.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.7f),
                )
            }
        } else {
            val pager = rememberPagerState(pageCount = { clips.size })
            LaunchedEffect(pager.currentPage, clips) {
                clips.getOrNull(pager.currentPage)?.let { feed.markWatched(it.id) }
            }
            VerticalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                val clip = clips[page]
                Box(Modifier.fillMaxSize()) {
                    AsyncImage(
                        model = clip.thumbnailUrl,
                        contentDescription = clip.caption,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().clickable {
                            if (clip.source == ArtistClipSource.INSTAGRAM_REEL) {
                                inlineReel = clip
                            } else {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(clip.externalUrl)))
                                }
                            }
                        },
                    )
                    // Subtle scrim for legibility
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.45f),
                                0.3f to Color.Transparent,
                                0.6f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.85f),
                            ),
                        ),
                    )
                    Icon(
                        Icons.Filled.PlayArrow,
                        "Play clip",
                        Modifier.align(Alignment.Center).size(72.dp)
                            .clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(14.dp),
                        tint = Color.White,
                    )
                    // Bottom frosted overlay
                    Column(
                        Modifier.align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            clip.artistName + (clip.handle?.let { " · @$it" }.orEmpty()),
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                        )
                        if (clip.caption.isNotBlank()) {
                            Text(
                                clip.caption,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.88f),
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassChip("Play top song", selected = true) { onPlayArtist(clip.artistName) }
                            clip.artistId?.let { id ->
                                GlassChip("Open artist", selected = false) { onOpenArtist(id) }
                            }
                            GlassChip(
                                if (clip.source == ArtistClipSource.INSTAGRAM_REEL) "Instagram" else "YouTube",
                                selected = false,
                            ) {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(clip.externalUrl)))
                                }
                            }
                        }
                    }
                }
            }
        }

        // Top bar with Back and filter pills
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
            }
            ClipFilter.entries.forEach { option ->
                GlassChip(option.label, selected = filter == option) { filter = option }
            }
        }
    }
}
