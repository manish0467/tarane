package org.ytm.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ytm.app.core.Dimens
import org.ytm.app.core.FeedbackMessage
import org.ytm.app.core.GlassChip
import org.ytm.app.core.Links
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.PillSegmentedControl
import org.ytm.app.core.Shapes
import org.ytm.app.core.glassFill
import java.io.File
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

private const val MOTION_PREVIEW_WIDTH = 360
private const val MOTION_PREVIEW_HEIGHT = 640
private const val MOTION_PREVIEW_FRAME_NS = 33_333_333L // 30 fps matching video export

private enum class BusyAction {
    INSTAGRAM,
    WHATSAPP,
    SAVE,
    MORE,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StoryShareSheet(
    request: StoryRequest,
    onMessage: (String) -> Unit,
    close: () -> Unit,
) {
    val glass = LocalGlass.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val availability = remember(context) { StoryShare.detect(context) }
    val styles = remember { StoryBackdrop.entries }

    val hasLyrics = request.lyricLines.isNotEmpty()
    var mode by remember(request) {
        mutableStateOf(if (request.initialLyricIndex != null && hasLyrics) StoryMode.LYRICS else StoryMode.SONG)
    }
    val pagerState = rememberPagerState(initialPage = 0) { styles.size }
    val activeStyle = styles[pagerState.currentPage]
    var selection by remember(request) {
        mutableStateOf(LyricSelection.initial(request.lyricLines, request.initialLyricIndex))
    }
    var coverBitmap by remember(request.coverUrl) { mutableStateOf<Bitmap?>(null) }
    var coverLoaded by remember(request.coverUrl) { mutableStateOf(false) }
    var previews by remember { mutableStateOf<Map<StoryBackdrop, Bitmap>>(emptyMap()) }
    var busyAction by remember { mutableStateOf<BusyAction?>(null) }
    var encodeProgress by remember { mutableStateOf<Float?>(null) }
    var selectedBackground by remember(request) { mutableStateOf<StoryBackground?>(null) }
    var customBgUri by remember(request) { mutableStateOf<Uri?>(null) }
    var loadedCustomBg by remember(request) { mutableStateOf<Pair<Uri, Bitmap?>?>(null) }
    val customBgBitmap = loadedCustomBg?.takeIf { it.first == customBgUri }?.second
    var showLogo by remember(request) { mutableStateOf(false) }
    var videoDurationSec by remember(request) { mutableIntStateOf(StoryMotionTimeline.DEFAULT_DURATION_SEC) }
    var motionReplayToken by remember { mutableIntStateOf(0) }

    val sheetSnackbars = remember { SnackbarHostState() }
    val accessibility = LocalAccessibilityManager.current
    val sheetMessages = remember { MutableSharedFlow<FeedbackMessage>(extraBufferCapacity = 4) }
    LaunchedEffect(sheetMessages, sheetSnackbars, accessibility) {
        sheetMessages.collectLatest { msg ->
            sheetSnackbars.showFeedback(msg, accessibility)
        }
    }
    fun showSheetMessage(text: String) {
        sheetMessages.tryEmit(FeedbackMessage(text))
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            customBgUri = uri
            selectedBackground = StoryBackground.PHOTO
        }
    }

    val activeBackground = selectedBackground ?: activeStyle.defaultBackground
    fun backgroundFor(style: StoryBackdrop): StoryBackground = selectedBackground ?: style.defaultBackground

    val selectedLines = remember(selection, request.lyricLines) {
        val range = selection ?: return@remember emptyList()
        range.mapNotNull { request.lyricLines.getOrNull(it) }
    }

    LaunchedEffect(request.coverUrl) {
        coverLoaded = false
        coverBitmap = StoryCardRenderer.loadCover(context, request.coverUrl)
        coverLoaded = true
    }

    LaunchedEffect(customBgUri) {
        val uri = customBgUri
        loadedCustomBg = if (uri == null) {
            null
        } else {
            uri to StoryCardRenderer.loadBackgroundPhoto(context, uri)
        }
    }

    suspend fun resolveCustomBackground(bg: StoryBackground, uri: Uri?): Bitmap? {
        if (bg != StoryBackground.PHOTO || uri == null) return null
        val cached = loadedCustomBg
        if (cached != null && cached.first == uri) return cached.second
        return StoryCardRenderer.loadBackgroundPhoto(context, uri).also { decoded ->
            if (customBgUri == uri) loadedCustomBg = uri to decoded
        }
    }

    LaunchedEffect(request, coverLoaded, coverBitmap, customBgBitmap, mode, selectedLines, selectedBackground, showLogo) {
        if (!coverLoaded && !request.coverUrl.isNullOrBlank()) return@LaunchedEffect
        val staticStyles = styles.filterNot { it.isVideo }
        val current = styles[pagerState.currentPage].takeUnless { it.isVideo } ?: staticStyles.first()
        try {
            val first = StoryCardRenderer.render(
                context = context,
                request = request,
                cover = coverBitmap,
                mode = mode,
                backdrop = current,
                selectedLyrics = selectedLines,
                background = backgroundFor(current),
                customBackground = customBgBitmap,
                showLogo = showLogo,
                width = StoryCardRenderer.PREVIEW_WIDTH,
                height = StoryCardRenderer.PREVIEW_HEIGHT,
            )
            previews = previews + (current to first)

            val rest = coroutineScope {
                staticStyles.filter { it != current }.map { style ->
                    async {
                        style to StoryCardRenderer.render(
                            context = context,
                            request = request,
                            cover = coverBitmap,
                            mode = mode,
                            backdrop = style,
                            selectedLyrics = selectedLines,
                            background = backgroundFor(style),
                            customBackground = customBgBitmap,
                            showLogo = showLogo,
                            width = StoryCardRenderer.PREVIEW_WIDTH,
                            height = StoryCardRenderer.PREVIEW_HEIGHT,
                        )
                    }
                }.awaitAll()
            }
            previews = buildMap {
                put(current, first)
                rest.forEach { (style, bmp) -> put(style, bmp) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            showSheetMessage("Could not render preview.")
        } catch (_: OutOfMemoryError) {
            showSheetMessage("Could not render preview.")
        }
    }

    fun exportImageAndRun(target: BusyAction, action: suspend (Bitmap) -> Unit) {
        if (busyAction != null) return
        val style = activeStyle
        val bg = activeBackground
        val bgUri = customBgUri
        val exportMode = mode
        val exportLyrics = selectedLines
        val exportShowLogo = showLogo
        busyAction = target
        scope.launch {
            try {
                val cover = if (coverLoaded) coverBitmap else StoryCardRenderer.loadCover(context, request.coverUrl)
                val bgPhoto = resolveCustomBackground(bg, bgUri)
                val full = StoryCardRenderer.render(
                    context = context,
                    request = request,
                    cover = cover,
                    mode = exportMode,
                    backdrop = style,
                    selectedLyrics = exportLyrics,
                    background = bg,
                    customBackground = bgPhoto,
                    showLogo = exportShowLogo,
                    width = StoryCardRenderer.WIDTH,
                    height = StoryCardRenderer.HEIGHT,
                )
                try {
                    action(full)
                } finally {
                    full.recycle()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showSheetMessage("Could not prepare share image.")
            } catch (_: OutOfMemoryError) {
                showSheetMessage("Could not prepare share image.")
            } finally {
                busyAction = null
            }
        }
    }

    fun exportVideoAndRun(target: BusyAction, action: suspend (File) -> Unit) {
        if (busyAction != null) return
        val bg = activeBackground
        val bgUri = customBgUri
        val exportShowLogo = showLogo
        val exportDurationSec = videoDurationSec
        busyAction = target
        encodeProgress = 0f
        scope.launch {
            try {
                val cover = if (coverLoaded) coverBitmap else StoryCardRenderer.loadCover(context, request.coverUrl)
                val bgPhoto = resolveCustomBackground(bg, bgUri)
                val durationMs = StoryMotionTimeline.durationMs(exportDurationSec)
                val videoFile = StoryVideoEncoder.encodeToCache(
                    context = context,
                    request = request,
                    cover = cover,
                    background = bg,
                    customBackground = bgPhoto,
                    showLogo = exportShowLogo,
                    durationMs = durationMs,
                    onProgress = { progress -> encodeProgress = progress },
                )
                action(videoFile)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showSheetMessage("Could not render share video.")
            } catch (_: OutOfMemoryError) {
                showSheetMessage("Could not render share video.")
            } finally {
                encodeProgress = null
                busyAction = null
            }
        }
    }

    fun exportInstagram() {
        if (activeStyle.isVideo) {
            exportVideoAndRun(BusyAction.INSTAGRAM) { videoFile ->
                val uri = StoryShare.fileUri(context, videoFile)
                if (StoryShare.openInstagramStoryVideo(context, uri)) close()
                else showSheetMessage("Could not open Instagram Stories.")
            }
            return
        }
        if (busyAction != null) return
        val style = activeStyle
        val bg = activeBackground
        val bgUri = customBgUri
        val exportMode = mode
        val exportLyrics = selectedLines
        val exportShowLogo = showLogo
        busyAction = BusyAction.INSTAGRAM
        scope.launch {
            try {
                val cover = if (coverLoaded) coverBitmap else StoryCardRenderer.loadCover(context, request.coverUrl)
                val bgPhoto = resolveCustomBackground(bg, bgUri)
                val assets = StoryCardRenderer.renderForInstagram(
                    context = context,
                    request = request,
                    cover = cover,
                    mode = exportMode,
                    backdrop = style,
                    selectedLyrics = exportLyrics,
                    background = bg,
                    customBackground = bgPhoto,
                    showLogo = exportShowLogo,
                )
                val (stickerUri, backgroundUri) = try {
                    StoryShare.writeInstagramAssets(context, assets)
                } finally {
                    assets.sticker.recycle()
                    assets.background?.recycle()
                }
                if (StoryShare.openInstagramStory(
                        context = context,
                        stickerUri = stickerUri,
                        backgroundUri = backgroundUri,
                        topBackgroundColor = assets.topBackgroundColor,
                        bottomBackgroundColor = assets.bottomBackgroundColor,
                    )
                ) {
                    close()
                } else {
                    showSheetMessage("Could not open Instagram Stories.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showSheetMessage("Could not prepare share image.")
            } catch (_: OutOfMemoryError) {
                showSheetMessage("Could not prepare share image.")
            } finally {
                busyAction = null
            }
        }
    }

    fun saveStory() {
        if (activeStyle.isVideo) {
            exportVideoAndRun(BusyAction.SAVE) { videoFile ->
                if (StoryShare.saveVideoToGallery(context, videoFile, request.title)) {
                    onMessage("Saved to Movies/Tarane.")
                    close()
                } else {
                    showSheetMessage("Could not save share video.")
                }
            }
        } else {
            exportImageAndRun(BusyAction.SAVE) { full ->
                if (StoryShare.saveToGallery(context, full, request.title)) {
                    onMessage("Saved to Pictures/Tarane.")
                    close()
                } else {
                    showSheetMessage("Could not save share image.")
                }
            }
        }
    }

    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) saveStory()
        else showSheetMessage("Storage permission is required to save media on this Android version.")
    }

    val subtitle = remember(request.title, request.artist) {
        listOf(request.title.trim(), request.artist.trim()).filter { it.isNotEmpty() }.joinToString(" · ")
    }
    val caption = remember(request) { StoryFormatting.caption(request.title, request.artist, request.videoId) }
    val link = remember(request.videoId) { Links.song(request.videoId) }

    val isBusy by rememberUpdatedState(busyAction != null)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !isBusy || it != SheetValue.Hidden },
    )
    val scrollState = rememberScrollState()
    val sheetScrollGuard = remember(scrollState) {
        object : NestedScrollConnection {
            var startedScrolled = false

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f && scrollState.value > 0) {
                    startedScrolled = true
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                // Absorb overscroll when scrolling back to the top so a scroll-up never drags the sheet shut.
                if (available.y > 0f && (startedScrolled || source != NestedScrollSource.UserInput)) {
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                val wasScrolled = startedScrolled
                startedScrolled = false
                // Only absorb downward fling velocity when the gesture started scrolled down, so
                // scrolling back to the top doesn't dismiss, while swiping down from the top closes normally.
                return if (wasScrolled && available.y > 0f) Velocity(0f, available.y) else Velocity.Zero
            }
        }
    }

    val maxSheetHeight = (LocalConfiguration.current.screenHeightDp * 0.88f).dp

    ModalBottomSheet(
        onDismissRequest = { if (busyAction == null) close() },
        sheetState = sheetState,
        containerColor = glass.raised,
        contentColor = glass.ink,
        dragHandle = null,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight),
        ) {
        Column(
            Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawRect(
                        Brush.radialGradient(
                            listOf(glass.glow.copy(alpha = 0.22f), Color.Transparent),
                            center = Offset(size.width * 0.15f, 0f),
                            radius = size.width * 0.8f,
                        ),
                    )
                },
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(36.dp, 4.dp)
                        .background(glass.hairlineStrong, CircleShape),
                )
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.gutter)
                    .padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text("Share", style = MaterialTheme.typography.titleLarge, color = glass.ink)
                if (subtitle.isNotEmpty()) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.inkDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .pointerInput(scrollState, sheetScrollGuard) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.changes.any { it.changedToDownIgnoreConsumed() }) {
                                    sheetScrollGuard.startedScrolled = scrollState.value > 0
                                }
                            }
                        }
                    }
                    .nestedScroll(sheetScrollGuard)
                    .verticalScroll(state = scrollState, overscrollEffect = null)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val cardHeight = 296.dp
                val cardWidth = cardHeight * (9f / 16f)
                val sidePadding = ((maxWidth - cardWidth) / 2).coerceAtLeast(Dimens.gutter)
                HorizontalPager(
                    state = pagerState,
                    pageSize = PageSize.Fixed(cardWidth),
                    contentPadding = PaddingValues(horizontal = sidePadding),
                    pageSpacing = 14.dp,
                    beyondViewportPageCount = styles.size - 1,
                    modifier = Modifier.fillMaxWidth(),
                ) { page ->
                    val style = styles[page]
                    val isSelected = page == pagerState.currentPage

                    Box(
                        Modifier
                            .height(cardHeight)
                            .aspectRatio(9f / 16f)
                            .graphicsLayer {
                                val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                                    .absoluteValue.coerceIn(0f, 1f)
                                val scale = 1f - 0.10f * pageOffset
                                scaleX = scale
                                scaleY = scale
                                alpha = 1f - 0.32f * pageOffset
                            }
                            .clip(Shapes.card)
                            .background(glass.fill)
                            .border(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) glass.glow.copy(alpha = 0.55f) else glass.hairline,
                                shape = Shapes.card,
                            )
                            .then(
                                if (!isSelected || style.isVideo) {
                                    Modifier.clickable(
                                        onClickLabel = if (!isSelected) "Select ${style.label} style" else "Replay preview",
                                    ) {
                                        if (!isSelected) {
                                            scope.launch { pagerState.animateScrollToPage(page) }
                                        } else {
                                            motionReplayToken++
                                        }
                                    }
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (style.isVideo) {
                            VinylMotionPreview(
                                request = request,
                                cover = coverBitmap,
                                coverLoaded = coverLoaded,
                                background = backgroundFor(style),
                                customBackground = customBgBitmap,
                                showLogo = showLogo,
                                durationSec = videoDurationSec,
                                active = isSelected &&
                                    busyAction == null &&
                                    !pagerState.isScrollInProgress &&
                                    sheetState.targetValue != SheetValue.Hidden,
                                replayToken = motionReplayToken,
                            )
                        } else {
                            val frame = previews[style]
                            if (frame != null) {
                                Image(
                                    bitmap = frame.asImageBitmap(),
                                    contentDescription = "${style.label} share card preview",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp, color = glass.glow)
                            }
                        }
                    }
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = Dimens.gutter),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                styles.forEachIndexed { index, style ->
                    GlassChip(style.label, selected = pagerState.currentPage == index) {
                        scope.launch { pagerState.animateScrollToPage(index) }
                    }
                }
            }

            StoryAppearanceControls(
                background = activeBackground,
                showLogo = showLogo,
                enabled = busyAction == null,
                onBackgroundChange = { bg ->
                    if (bg == StoryBackground.PHOTO) {
                        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    } else {
                        selectedBackground = bg
                    }
                },
                onShowLogoChange = { showLogo = it },
            )

            if (activeStyle.isVideo) {
                VideoDurationControl(
                    durationSec = videoDurationSec,
                    enabled = busyAction == null,
                    onDurationChange = { seconds ->
                        videoDurationSec = StoryMotionTimeline.clampDurationSec(seconds)
                    },
                )
            } else if (hasLyrics) {
                PillSegmentedControl(
                    options = StoryMode.entries.map { it.label },
                    selected = mode.ordinal,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter),
                ) { index ->
                    if (busyAction == null) mode = StoryMode.entries[index]
                }
            }

            if (!activeStyle.isVideo && mode == StoryMode.LYRICS && hasLyrics) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter)
                        .glassFill(Shapes.card).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "Tap to select up to ${LyricSelection.MAX_LINES} lines",
                        style = MaterialTheme.typography.labelMedium,
                        color = glass.inkDim,
                    )
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 140.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        request.lyricLines.forEachIndexed { index, line ->
                            val picked = selection?.contains(index) == true
                            Text(
                                text = line,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (picked) glass.ink else glass.inkDim,
                                modifier = Modifier.fillMaxWidth()
                                    .clip(Shapes.small)
                                    .then(
                                        if (picked) {
                                            Modifier.background(glass.glow.copy(alpha = 0.22f))
                                                .border(1.dp, glass.glow.copy(alpha = 0.45f), Shapes.small)
                                        } else Modifier,
                                    )
                                    .semantics { selected = picked }
                                    .clickable(enabled = busyAction == null) {
                                        selection = LyricSelection.toggle(selection, index, request.lyricLines.size)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }

            encodeProgress?.let { progress ->
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Rendering video…",
                            style = MaterialTheme.typography.labelMedium,
                            color = glass.inkDim,
                        )
                        Text(
                            "${(progress * 100f).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = glass.ink,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                        color = glass.glow,
                        trackColor = glass.fillStrong,
                    )
                }
            }

            HorizontalDivider(
                Modifier.padding(horizontal = Dimens.gutter, vertical = 2.dp),
                color = glass.hairline,
            )

            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = Dimens.gutter),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.Top,
            ) {
                if (availability.instagramStories) {
                    ShareDrawableAction(
                        label = "Stories",
                        iconRes = R.drawable.ic_share_instagram,
                        backgroundBrush = Brush.linearGradient(
                            listOf(
                                Color(0xFFF58529).copy(alpha = 0.28f),
                                Color(0xFFDD2A7B).copy(alpha = 0.28f),
                                Color(0xFF8134AF).copy(alpha = 0.28f),
                            ),
                        ),
                        borderColor = Color(0xFFDD2A7B).copy(alpha = 0.45f),
                        loading = busyAction == BusyAction.INSTAGRAM,
                        enabled = busyAction == null,
                        onClick = ::exportInstagram,
                    )
                }

                val waPkg = availability.whatsAppPackage
                if (waPkg != null) {
                    ShareDrawableAction(
                        label = "WhatsApp",
                        iconRes = R.drawable.ic_share_whatsapp,
                        backgroundColor = Color(0xFF25D366).copy(alpha = 0.22f),
                        borderColor = Color(0xFF25D366).copy(alpha = 0.45f),
                        loading = busyAction == BusyAction.WHATSAPP,
                        enabled = busyAction == null,
                    ) {
                        if (activeStyle.isVideo) {
                            exportVideoAndRun(BusyAction.WHATSAPP) { videoFile ->
                                val uri = StoryShare.fileUri(context, videoFile)
                                if (StoryShare.openWhatsAppVideo(context, waPkg, uri, caption)) close()
                                else showSheetMessage("Could not open WhatsApp.")
                            }
                        } else {
                            exportImageAndRun(BusyAction.WHATSAPP) { full ->
                                val uri = StoryShare.writeCachePng(context, full)
                                if (StoryShare.openWhatsApp(context, waPkg, uri, caption)) close()
                                else showSheetMessage("Could not open WhatsApp.")
                            }
                        }
                    }
                }

                ShareVectorAction(
                    label = "Copy link",
                    icon = Icons.Filled.Link,
                    loading = false,
                    enabled = busyAction == null,
                ) {
                    StoryShare.copyLink(context, request.title, link)
                    onMessage("Link copied.")
                    close()
                }

                ShareVectorAction(
                    label = "Save",
                    icon = Icons.Filled.Download,
                    loading = busyAction == BusyAction.SAVE,
                    enabled = busyAction == null,
                ) {
                    if (Build.VERSION.SDK_INT < 29 &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED
                    ) {
                        storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    } else {
                        saveStory()
                    }
                }

                ShareVectorAction(
                    label = "More",
                    icon = Icons.Filled.Share,
                    loading = busyAction == BusyAction.MORE,
                    enabled = busyAction == null,
                ) {
                    if (activeStyle.isVideo) {
                        exportVideoAndRun(BusyAction.MORE) { videoFile ->
                            val uri = StoryShare.fileUri(context, videoFile)
                            StoryShare.openSystemChooserVideo(context, uri, request.title, caption)
                            close()
                        }
                    } else {
                        exportImageAndRun(BusyAction.MORE) { full ->
                            val uri = StoryShare.writeCachePng(context, full)
                            StoryShare.openSystemChooser(context, uri, request.title, caption)
                            close()
                        }
                    }
                }
            }
            }
        }
        SnackbarHost(
            hostState = sheetSnackbars,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(12.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                shape = Shapes.small,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
                actionColor = MaterialTheme.colorScheme.primary,
            )
        }
        }
    }
}

@Composable
private fun StoryAppearanceControls(
    background: StoryBackground,
    showLogo: Boolean,
    enabled: Boolean,
    onBackgroundChange: (StoryBackground) -> Unit,
    onShowLogoChange: (Boolean) -> Unit,
) {
    val glass = LocalGlass.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.gutter)
            .glassFill(Shapes.card)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Background",
                style = MaterialTheme.typography.labelLarge,
                color = glass.ink,
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StoryBackground.entries.forEach { bg ->
                    GlassChip(bg.label, selected = background == bg) {
                        if (enabled) onBackgroundChange(bg)
                    }
                }
            }
        }

        HorizontalDivider(color = glass.hairline)

        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(Shapes.small)
                .toggleable(
                    value = showLogo,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = onShowLogoChange,
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    "Show logo",
                    style = MaterialTheme.typography.labelLarge,
                    color = glass.ink,
                )
                Text(
                    "Include Tarane watermark",
                    style = MaterialTheme.typography.labelSmall,
                    color = glass.inkDim,
                )
            }
            Switch(
                checked = showLogo,
                onCheckedChange = null,
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = glass.ink,
                    checkedTrackColor = glass.glow.copy(alpha = 0.65f),
                    uncheckedThumbColor = glass.inkDim,
                    uncheckedTrackColor = glass.fillStrong,
                    uncheckedBorderColor = glass.hairlineStrong,
                ),
            )
        }
    }
}

@Composable
private fun VinylMotionPreview(
    request: StoryRequest,
    cover: Bitmap?,
    coverLoaded: Boolean,
    background: StoryBackground,
    customBackground: Bitmap?,
    showLogo: Boolean,
    durationSec: Int,
    active: Boolean,
    replayToken: Int,
) {
    val context = LocalContext.current
    val glass = LocalGlass.current
    val reducedMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }

    var scene by remember { mutableStateOf<StoryMotionScene?>(null) }
    // Triple-buffered ring so off-main-thread writes never collide with HWUI RenderThread uploads.
    val buffers = remember {
        Array(3) {
            Bitmap.createBitmap(
                MOTION_PREVIEW_WIDTH,
                MOTION_PREVIEW_HEIGHT,
                Bitmap.Config.ARGB_8888,
            )
        }
    }
    val canvases = remember(buffers) { Array(3) { Canvas(buffers[it]) } }
    val imageBitmaps = remember(buffers) { Array(3) { buffers[it].asImageBitmap() } }
    var displayedIndex by remember { mutableIntStateOf(-1) }
    var badgeTenths by remember { mutableIntStateOf((StoryMotionTimeline.INTRO_END_MS / 100f).toInt()) }
    var frameVersion by remember { mutableIntStateOf(0) }

    fun recycleOffMain(target: StoryMotionScene?) {
        if (target == null) return
        Dispatchers.Default.dispatch(EmptyCoroutineContext) {
            target.recycle()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            displayedIndex = -1
            val old = scene
            scene = null
            recycleOffMain(old)
            // Leave preview buffers to NativeAllocationRegistry GC; recycling them synchronously
            // on dispose can crash HWUI RenderThread if a closing transition still references them.
        }
    }

    LaunchedEffect(request, coverLoaded, cover, background, customBackground, showLogo) {
        if (!coverLoaded && !request.coverUrl.isNullOrBlank()) return@LaunchedEffect
        var built: StoryMotionScene? = null
        try {
            withContext(Dispatchers.Default) {
                built = StoryMotionScene.create(
                    context = context,
                    request = request,
                    cover = cover,
                    background = background,
                    customBackground = customBackground,
                    showLogo = showLogo,
                    width = MOTION_PREVIEW_WIDTH,
                    height = MOTION_PREVIEW_HEIGHT,
                )
            }
        } catch (e: CancellationException) {
            recycleOffMain(built)
            throw e
        } catch (_: Exception) {
            recycleOffMain(built)
            return@LaunchedEffect
        } catch (_: OutOfMemoryError) {
            recycleOffMain(built)
            return@LaunchedEffect
        }
        val next = built ?: return@LaunchedEffect
        val previous = scene
        scene = next
        recycleOffMain(previous)
    }

    LaunchedEffect(scene, active, durationSec, replayToken, reducedMotion) {
        val currentScene = scene ?: return@LaunchedEffect
        val totalDurationMs = StoryMotionTimeline.durationMs(durationSec).toFloat()
        if (!active || reducedMotion) {
            val nextIdx = (displayedIndex + 1) % buffers.size
            withContext(Dispatchers.Default) {
                currentScene.drawFrame(canvases[nextIdx], StoryMotionTimeline.INTRO_END_MS)
            }
            displayedIndex = nextIdx
            badgeTenths = (StoryMotionTimeline.INTRO_END_MS / 100f).toInt()
            frameVersion++
            return@LaunchedEffect
        }

        var startNanos = -1L
        var lastDrawNanos = -1L
        while (true) {
            val elapsedMs = withFrameNanos { frameNanos ->
                if (startNanos < 0L) startNanos = frameNanos
                if (lastDrawNanos >= 0L && frameNanos - lastDrawNanos < MOTION_PREVIEW_FRAME_NS) {
                    -1f
                } else {
                    lastDrawNanos = frameNanos
                    ((frameNanos - startNanos) / 1_000_000.0).toFloat() % totalDurationMs
                }
            }
            if (elapsedMs < 0f) continue
            val nextIdx = (displayedIndex + 1) % buffers.size
            withContext(Dispatchers.Default) {
                currentScene.drawFrame(canvases[nextIdx], elapsedMs)
            }
            displayedIndex = nextIdx
            val tenths = (elapsedMs / 100f).toInt()
            if (tenths != badgeTenths) badgeTenths = tenths
            frameVersion++
        }
    }

    if (displayedIndex >= 0 && scene != null) {
        Box(Modifier.fillMaxSize()) {
            ComposeCanvas(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = "Vinyl motion story preview" },
            ) {
                val idx = displayedIndex
                @Suppress("UNUSED_EXPRESSION")
                frameVersion
                if (idx in imageBitmaps.indices) {
                    drawImage(
                        image = imageBitmaps[idx],
                        dstSize = IntSize(
                            size.width.roundToInt().coerceAtLeast(1),
                            size.height.roundToInt().coerceAtLeast(1),
                        ),
                        filterQuality = FilterQuality.Medium,
                    )
                }
            }
            VinylPreviewTimeBadge(
                active = active && !reducedMotion,
                tenths = badgeTenths,
                durationSec = durationSec,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp),
            )
        }
    } else {
        CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp, color = glass.glow)
    }
}

@Composable
private fun VinylPreviewTimeBadge(
    active: Boolean,
    tenths: Int,
    durationSec: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .clearAndSetSemantics {}
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.56f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            Icons.Filled.Replay,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.85f),
            modifier = Modifier.size(12.dp),
        )
        val badge = if (active) {
            "${tenths / 10}.${tenths % 10}s / ${durationSec}s"
        } else {
            "${durationSec}s"
        }
        Text(
            text = badge,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
        )
    }
}

@Composable
private fun VideoDurationControl(
    durationSec: Int,
    enabled: Boolean,
    onDurationChange: (Int) -> Unit,
) {
    val glass = LocalGlass.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.gutter)
            .glassFill(Shapes.card)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    "Video duration",
                    style = MaterialTheme.typography.labelLarge,
                    color = glass.ink,
                )
                Text(
                    "Intro 3.2s · static hold after",
                    style = MaterialTheme.typography.labelSmall,
                    color = glass.inkDim,
                )
            }
            Text(
                "${durationSec}s",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = glass.ink,
            )
        }

        Slider(
            value = durationSec.toFloat(),
            onValueChange = { onDurationChange(it.roundToInt()) },
            valueRange = StoryMotionTimeline.MIN_DURATION_SEC.toFloat()..StoryMotionTimeline.MAX_DURATION_SEC.toFloat(),
            steps = StoryMotionTimeline.MAX_DURATION_SEC - StoryMotionTimeline.MIN_DURATION_SEC - 1,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = glass.ink,
                activeTrackColor = glass.glow,
                inactiveTrackColor = glass.fillStrong,
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StoryMotionTimeline.DURATION_PRESETS_SEC.forEach { preset ->
                GlassChip("${preset}s", selected = durationSec == preset) {
                    if (enabled) onDurationChange(preset)
                }
            }
        }
    }
}

@Composable
private fun ShareVectorAction(
    label: String,
    icon: ImageVector,
    loading: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val glass = LocalGlass.current
    ShareActionShell(
        label = label,
        backgroundModifier = Modifier.glassFill(CircleShape, strong = true),
        loading = loading,
        enabled = enabled,
        onClick = onClick,
    ) {
        Icon(icon, contentDescription = null, tint = glass.ink, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun ShareDrawableAction(
    label: String,
    @DrawableRes iconRes: Int,
    backgroundColor: Color? = null,
    backgroundBrush: Brush? = null,
    borderColor: Color,
    loading: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val glass = LocalGlass.current
    val bgMod = Modifier
        .clip(CircleShape)
        .then(
            when {
                backgroundBrush != null -> Modifier.background(backgroundBrush)
                backgroundColor != null -> Modifier.background(backgroundColor)
                else -> Modifier.background(glass.fillStrong)
            },
        )
        .border(1.dp, borderColor, CircleShape)
    ShareActionShell(
        label = label,
        backgroundModifier = bgMod,
        loading = loading,
        enabled = enabled,
        onClick = onClick,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = glass.ink,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun ShareActionShell(
    label: String,
    backgroundModifier: Modifier,
    loading: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val glass = LocalGlass.current
    Column(
        modifier = Modifier
            .width(68.dp)
            .alpha(if (enabled || loading) 1f else 0.45f)
            .clip(Shapes.small)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier.size(52.dp).then(backgroundModifier),
            contentAlignment = Alignment.Center,
        ) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = glass.ink)
            } else {
                icon()
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = glass.inkDim,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
