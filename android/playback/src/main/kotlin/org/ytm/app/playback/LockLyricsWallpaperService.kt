package org.ytm.app.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.service.wallpaper.WallpaperService
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.SurfaceHolder
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min

/** State rendered by [LockLyricsWallpaperService] and StandBy Desk Clock Mode. */
data class LockLyricsSnapshot(
    val videoId: String,
    val title: String,
    val artist: String,
    val artwork: Uri?,
    val prevLine: String? = null,
    val line: String?,
    val nextLine: String?,
    val sung: Float,
    val playing: Boolean,
)

/** Shared live state bridge between [PlaybackService]/[LiveLyrics], [LockLyricsWallpaperService], and StandBy Mode. */
object LockLyricsState {
    private val mutable = MutableStateFlow<LockLyricsSnapshot?>(null)
    val state: StateFlow<LockLyricsSnapshot?> = mutable.asStateFlow()

    private val activeEngines = AtomicInteger(0)

    fun hasActiveEngine(): Boolean = activeEngines.get() > 0

    fun acquireObserver() { activeEngines.incrementAndGet() }

    fun releaseObserver() { activeEngines.decrementAndGet().coerceAtLeast(0) }

    internal fun engineCreated() { activeEngines.incrementAndGet() }

    internal fun engineDestroyed() { activeEngines.decrementAndGet().coerceAtLeast(0) }

    fun update(snapshot: LockLyricsSnapshot?) {
        mutable.value = snapshot
    }
}

/**
 * Private store for the user's optional default/idle lock-screen wallpaper photo.
 * Because Android does not let a live wallpaper read the user's previous system wallpaper photo,
 * picking a fallback image once in Settings lets [LockLyricsWallpaperService] smoothly return to
 * that exact wallpaper whenever playback stops or pauses.
 */
object LockWallpaperDefaults {
    private const val FILE_NAME = "lock_idle_wallpaper.jpg"
    private const val MAX_EDGE_PX = 1600
    private val rev = MutableStateFlow(0L)
    val revision: StateFlow<Long> = rev.asStateFlow()

    fun file(context: Context): File = File(context.applicationContext.filesDir, FILE_NAME)

    fun hasCustom(context: Context): Boolean = file(context).let { it.isFile && it.length() > 0L }

    suspend fun saveFromUri(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val cr = context.applicationContext.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching false

            var sample = 1
            while (max(bounds.outWidth / sample, bounds.outHeight / sample) > MAX_EDGE_PX * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return@runCatching false
            val maxDim = max(decoded.width, decoded.height)
            val finalBmp = if (maxDim > MAX_EDGE_PX) {
                val scale = MAX_EDGE_PX.toFloat() / maxDim
                val scaled = Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).toInt().coerceAtLeast(1),
                    (decoded.height * scale).toInt().coerceAtLeast(1),
                    true,
                )
                if (scaled !== decoded) decoded.recycle()
                scaled
            } else {
                decoded
            }
            val tmp = File(context.applicationContext.filesDir, "$FILE_NAME.tmp")
            FileOutputStream(tmp).use { out ->
                finalBmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
            finalBmp.recycle()
            val target = file(context)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            rev.value = System.currentTimeMillis()
            true
        }.getOrDefault(false)
    }

    fun clear(context: Context) {
        runCatching { file(context).delete() }
        rev.value = System.currentTimeMillis()
    }
}

/**
 * Optional Android live wallpaper that renders a prominent frosted-glass album cover backdrop with
 * spacious full-width synced lyrics (active line + upcoming line only — no confining box) while
 * music is playing, and automatically reverts to the user's chosen default wallpaper (or a clean
 * minimal dark backdrop) whenever music pauses or stops.
 */
class LockLyricsWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = LyricsEngine()

    private inner class LyricsEngine : Engine() {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var collector: Job? = null
        private var idleRevCollector: Job? = null
        private var artJob: Job? = null
        private var idlePhotoJob: Job? = null
        private var pauseClearJob: Job? = null
        private var visible = false
        private var showMusic = false
        private var latest: LockLyricsSnapshot? = null
        private var cachedArtUri: Uri? = null
        private var cachedArt: Bitmap? = null
        private var cachedBlurred: Bitmap? = null
        private var idleWallpaper: Bitmap? = null
        private var grainBitmap: Bitmap? = null
        private var primaryAccent: Int = Color.rgb(196, 98, 146)
        private var secondaryAccent: Int = Color.rgb(92, 118, 210)

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val backdropArtPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { alpha = 18 }
        private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glassFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glassBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.4f
        }
        private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val artShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val artBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
        }
        private val progressTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(56, 255, 255, 255)
        }
        private val progressFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val lyricPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val nextLyricPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(182, 255, 255, 255)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(248, 255, 255, 255)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(198, 255, 255, 255)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            LockLyricsState.engineCreated()
            grainBitmap = createFrostedGrainTile().also { tile ->
                grainPaint.shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            }
            loadIdleWallpaper()
            idleRevCollector = scope.launch {
                LockWallpaperDefaults.revision.collect {
                    loadIdleWallpaper()
                }
            }
            collector = scope.launch {
                LockLyricsState.state.collect { snap ->
                    latest = snap
                    when {
                        snap == null -> {
                            pauseClearJob?.cancel()
                            pauseClearJob = null
                            showMusic = false
                            if (visible) drawFrame()
                        }
                        snap.playing -> {
                            pauseClearJob?.cancel()
                            pauseClearJob = null
                            showMusic = true
                            maybeLoadArt(snap.artwork)
                            if (visible) drawFrame()
                        }
                        else -> {
                            // Gracefully revert to the default wallpaper shortly after playback pauses
                            // so the lock screen never stays stuck on a frozen lyric.
                            if (showMusic && pauseClearJob == null) {
                                pauseClearJob = scope.launch {
                                    delay(PAUSE_REVERT_DELAY_MS)
                                    showMusic = false
                                    pauseClearJob = null
                                    if (visible) drawFrame()
                                }
                            }
                        }
                    }
                }
            }
        }

        override fun onDestroy() {
            pauseClearJob?.cancel()
            collector?.cancel()
            idleRevCollector?.cancel()
            artJob?.cancel()
            idlePhotoJob?.cancel()
            scope.cancel()
            cachedArt?.takeIf { !it.isRecycled }?.recycle()
            cachedBlurred?.takeIf { !it.isRecycled }?.recycle()
            idleWallpaper?.takeIf { !it.isRecycled }?.recycle()
            grainBitmap?.takeIf { !it.isRecycled }?.recycle()
            cachedArt = null
            cachedBlurred = null
            idleWallpaper = null
            grainBitmap = null
            cachedArtUri = null
            LockLyricsState.engineDestroyed()
            super.onDestroy()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            this.visible = visible
            if (visible) {
                val snap = latest
                if (snap == null || (!snap.playing && pauseClearJob == null)) {
                    showMusic = false
                }
                drawFrame()
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            if (visible) drawFrame()
        }

        private fun loadIdleWallpaper() {
            idlePhotoJob?.cancel()
            idlePhotoJob = scope.launch(Dispatchers.IO) {
                val f = LockWallpaperDefaults.file(applicationContext)
                val decoded = if (f.isFile && f.length() > 0L) {
                    runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()
                } else {
                    null
                }
                launch(Dispatchers.Main.immediate) {
                    val old = idleWallpaper
                    idleWallpaper = decoded
                    if (old != null && old !== decoded && !old.isRecycled) old.recycle()
                    if (visible && !showMusic) drawFrame()
                }
            }
        }

        private fun maybeLoadArt(uri: Uri?) {
            if (uri == cachedArtUri) return
            cachedArtUri = uri
            artJob?.cancel()
            if (uri == null) {
                cachedArt = null
                cachedBlurred = null
                primaryAccent = Color.rgb(196, 98, 146)
                secondaryAccent = Color.rgb(92, 118, 210)
                return
            }
            artJob = scope.launch(Dispatchers.IO) {
                val request = ImageRequest.Builder(applicationContext)
                    .data(uri)
                    .size(512, 512)
                    .allowHardware(false)
                    .build()
                val result = applicationContext.imageLoader.execute(request)
                if (result is SuccessResult) {
                    val bmp = result.drawable.toBitmap()
                    val small = Bitmap.createScaledBitmap(bmp, 180, 180, true)
                    val vibrant = boostSaturation(small, 1.55f)
                    if (small !== bmp) small.recycle()
                    // Three-pass separable blur creates a silky backlit frosted-glass backdrop.
                    val blurred = fastBoxBlur(vibrant, radius = 9, passes = 3)
                    if (vibrant !== blurred) vibrant.recycle()
                    val (topTint, bottomTint) = sampleDualTints(bmp)
                    cachedArt = bmp
                    cachedBlurred = blurred
                    primaryAccent = topTint
                    secondaryAccent = bottomTint
                    launch(Dispatchers.Main.immediate) {
                        if (visible && showMusic) drawFrame()
                    }
                }
            }
        }

        private fun drawFrame() {
            val holder = surfaceHolder ?: return
            val canvas: Canvas = try {
                holder.lockHardwareCanvas()
            } catch (_: Throwable) {
                try { holder.lockCanvas() } catch (_: Throwable) { null }
            } ?: return
            try {
                render(canvas)
            } finally {
                try { holder.unlockCanvasAndPost(canvas) } catch (_: Throwable) {}
            }
        }

        private fun render(canvas: Canvas) {
            val w = canvas.width.toFloat()
            val h = canvas.height.toFloat()
            val snap = latest?.takeIf { showMusic }

            if (snap == null) {
                renderIdleWallpaper(canvas, w, h)
                return
            }

            // 1. Deep luminous jewel-toned base
            bgPaint.shader = LinearGradient(
                0f, 0f, w * 0.4f, h,
                intArrayOf(
                    blendDark(primaryAccent, 0.52f),
                    blendDark(secondaryAccent, 0.36f),
                    Color.rgb(10, 11, 18),
                ),
                floatArrayOf(0f, 0.56f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, bgPaint)

            // 2. Vibrant full-bleed blurred album cover backdrop (center-crop)
            val blurred = cachedBlurred
            if (blurred != null && !blurred.isRecycled) {
                backdropArtPaint.alpha = 242
                val scale = max(w / blurred.width, h / blurred.height) * 1.10f
                val drawW = blurred.width * scale
                val drawH = blurred.height * scale
                val left = (w - drawW) / 2f
                val top = (h - drawH) / 2f
                canvas.drawBitmap(blurred, null, RectF(left, top, left + drawW, top + drawH), backdropArtPaint)
            }

            // 3. Prominent frosted-glass ambient light blooms
            glowPaint.shader = RadialGradient(
                w * 0.20f,
                h * 0.42f,
                min(w, h) * 0.90f,
                Color.argb(118, Color.red(primaryAccent), Color.green(primaryAccent), Color.blue(primaryAccent)),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, glowPaint)

            glowPaint.shader = RadialGradient(
                w * 0.82f,
                h * 0.70f,
                min(w, h) * 0.85f,
                Color.argb(104, Color.red(secondaryAccent), Color.green(secondaryAccent), Color.blue(secondaryAccent)),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, glowPaint)

            // 4. Frosted-glass specular veil + tactile fine grain across the entire screen
            glossPaint.shader = LinearGradient(
                0f, 0f, w, h * 0.92f,
                intArrayOf(
                    Color.argb(58, 255, 255, 255),
                    Color.argb(18, 255, 255, 255),
                    Color.TRANSPARENT,
                    Color.argb(34, 255, 255, 255),
                ),
                floatArrayOf(0f, 0.28f, 0.62f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, glossPaint)
            if (grainBitmap != null) {
                canvas.drawRect(0f, 0f, w, h, grainPaint)
            }

            // 5. Light, balanced top/bottom readability vignette (keeps middle luminous & glassy)
            scrimPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(
                    Color.argb(96, 6, 6, 12),
                    Color.argb(26, 8, 8, 16),
                    Color.argb(42, 8, 8, 16),
                    Color.argb(148, 5, 5, 10),
                ),
                floatArrayOf(0f, 0.34f, 0.74f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, scrimPaint)

            val activeLyric = snap.line?.takeIf { it.isNotBlank() && it != "♪" }
            if (activeLyric != null) {
                renderFullWidthLyrics(canvas, w, h, snap, activeLyric)
            } else {
                renderGlassAlbumShowcase(canvas, w, h, snap)
            }
        }

        /**
         * Clean default/idle lock screen when playback is stopped or paused:
         * renders the user's chosen wallpaper photo edge-to-edge with zero Tarane text or boxes,
         * or a clean minimal obsidian ambient gradient if no photo was selected.
         */
        private fun renderIdleWallpaper(canvas: Canvas, w: Float, h: Float) {
            val photo = idleWallpaper?.takeIf { !it.isRecycled }
            if (photo != null) {
                backdropArtPaint.alpha = 255
                val sw = photo.width.coerceAtLeast(1)
                val sh = photo.height.coerceAtLeast(1)
                val srcRatio = sw.toFloat() / sh
                val dstRatio = w / h.coerceAtLeast(1f)
                val srcRect = if (srcRatio > dstRatio) {
                    val cropW = (sh * dstRatio).toInt().coerceIn(1, sw)
                    val left = (sw - cropW) / 2
                    Rect(left, 0, left + cropW, sh)
                } else {
                    val cropH = (sw / dstRatio).toInt().coerceIn(1, sh)
                    val top = (sh - cropH) / 2
                    Rect(0, top, sw, top + cropH)
                }
                canvas.drawBitmap(photo, srcRect, RectF(0f, 0f, w, h), backdropArtPaint)
                return
            }
            bgPaint.shader = LinearGradient(
                0f, 0f, w * 0.4f, h,
                intArrayOf(Color.rgb(16, 16, 24), Color.rgb(9, 10, 16), Color.rgb(5, 6, 10)),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, bgPaint)
        }

        /**
         * Full-width, box-free lyrics floating cleanly over the frosted-glass album backdrop:
         * shows ONLY the active line being sung (large bold white) and the next upcoming line
         * underneath — no confining card and no clutter.
         */
        private fun renderFullWidthLyrics(
            canvas: Canvas,
            w: Float,
            h: Float,
            snap: LockLyricsSnapshot,
            activeLyric: String,
        ) {
            val sidePad = w * 0.065f
            val textW = (w - sidePad * 2f).toInt().coerceAtLeast(180)

            lyricPaint.textSize = w * 0.074f
            lyricPaint.setShadowLayer(24f, 0f, 5f, Color.argb(150, 0, 0, 0))
            val mainLayout = StaticLayout.Builder.obtain(activeLyric, 0, activeLyric.length, lyricPaint, textW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(0f, 1.12f)
                .setMaxLines(3)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()

            val nextText = snap.nextLine?.takeIf { it.isNotBlank() && it != "♪" }
            nextLyricPaint.textSize = w * 0.047f
            nextLyricPaint.setShadowLayer(12f, 0f, 3f, Color.argb(115, 0, 0, 0))
            val nextLayout = nextText?.let {
                StaticLayout.Builder.obtain(it, 0, it.length, nextLyricPaint, textW)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setLineSpacing(0f, 1.10f)
                    .setMaxLines(2)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .build()
            }

            val shimmerGap = h * 0.022f
            val shimmerH = 5.5f
            val nextGap = if (nextLayout != null) h * 0.022f else 0f
            val totalH = mainLayout.height + shimmerGap + shimmerH + nextGap + (nextLayout?.height ?: 0)

            // Sit comfortably in the open area below the lock-screen clock/media widget (h * 0.48 .. 0.79)
            val zoneTop = h * 0.48f
            val zoneBottom = h * 0.79f
            var cursorY = (zoneTop + (zoneBottom - zoneTop - totalH) * 0.48f)
                .coerceIn(h * 0.46f, zoneBottom - totalH)

            // Soft backlit glass halo behind the active lyric (no hard rectangular box!)
            glowPaint.shader = RadialGradient(
                w * 0.5f,
                cursorY + mainLayout.height * 0.5f,
                w * 0.58f,
                Color.argb(54, 255, 255, 255),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(w * 0.5f, cursorY + mainLayout.height * 0.5f, w * 0.58f, glowPaint)

            canvas.save()
            canvas.translate(sidePad, cursorY)
            mainLayout.draw(canvas)
            canvas.restore()
            cursorY += mainLayout.height + shimmerGap

            // Crisp centered sung-progress glass shimmer pill
            val barW = w * 0.30f
            val barLeft = (w - barW) / 2f
            val barRect = RectF(barLeft, cursorY, barLeft + barW, cursorY + shimmerH)
            canvas.drawRoundRect(barRect, shimmerH / 2f, shimmerH / 2f, progressTrackPaint)
            val fillW = barW * snap.sung.coerceIn(0.06f, 1f)
            progressFillPaint.color = liftForGlow(primaryAccent)
            canvas.drawRoundRect(
                RectF(barRect.left, barRect.top, barRect.left + fillW, barRect.bottom),
                shimmerH / 2f,
                shimmerH / 2f,
                progressFillPaint,
            )
            cursorY += shimmerH + nextGap

            if (nextLayout != null) {
                canvas.save()
                canvas.translate(sidePad, cursorY)
                nextLayout.draw(canvas)
                canvas.restore()
            }

            // Sleek luminous frosted-glass track pill above bottom lock-screen shortcuts
            drawBottomTrackPill(canvas, w, h, snap)
        }

        private fun drawBottomTrackPill(canvas: Canvas, w: Float, h: Float, snap: LockLyricsSnapshot) {
            val pillH = w * 0.122f
            val artSize = pillH * 0.74f
            val padX = pillH * 0.22f
            val textGap = w * 0.028f

            titlePaint.textSize = w * 0.036f
            titlePaint.textAlign = Paint.Align.LEFT
            titlePaint.setShadowLayer(6f, 0f, 1f, Color.argb(95, 0, 0, 0))
            artistPaint.textSize = w * 0.029f
            artistPaint.textAlign = Paint.Align.LEFT

            val maxPillW = w * 0.82f
            val maxTextW = (maxPillW - padX * 2f - artSize - textGap - padX * 0.6f).coerceAtLeast(80f)
            val titleTrunc = TextUtils.ellipsize(snap.title, titlePaint, maxTextW, TextUtils.TruncateAt.END).toString()
            val artistTrunc = TextUtils.ellipsize(snap.artist, artistPaint, maxTextW, TextUtils.TruncateAt.END).toString()
            val textW = max(titlePaint.measureText(titleTrunc), artistPaint.measureText(artistTrunc))
            val pillW = (padX + artSize + textGap + textW + padX * 1.4f).coerceIn(w * 0.44f, maxPillW)

            val pillLeft = (w - pillW) / 2f
            val pillTop = h * 0.812f
            val pillRect = RectF(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH)
            drawFrostedGlassPanel(canvas, pillRect, radius = pillH / 2f)

            val artTop = pillRect.top + (pillH - artSize) / 2f
            val artRect = RectF(pillRect.left + padX, artTop, pillRect.left + padX + artSize, artTop + artSize)
            drawGlassArt(canvas, artRect, radius = artSize * 0.28f)

            val textX = artRect.right + textGap
            if (artistTrunc.isNotBlank()) {
                canvas.drawText(titleTrunc, textX, pillRect.centerY() - pillH * 0.06f, titlePaint)
                canvas.drawText(artistTrunc, textX, pillRect.centerY() + pillH * 0.27f, artistPaint)
            } else {
                canvas.drawText(titleTrunc, textX, pillRect.centerY() + titlePaint.textSize * 0.34f, titlePaint)
            }
        }

        /**
         * Hero frosted-glass album cover showcase when a song has no synced lyrics (or during intro).
         */
        private fun renderGlassAlbumShowcase(canvas: Canvas, w: Float, h: Float, snap: LockLyricsSnapshot) {
            val artSize = min(w * 0.48f, h * 0.24f)
            val artLeft = (w - artSize) / 2f
            val artTop = h * 0.49f
            val artRect = RectF(artLeft, artTop, artLeft + artSize, artTop + artSize)
            val artRadius = artSize * 0.14f

            artShadowPaint.shader = RadialGradient(
                artRect.centerX(),
                artRect.centerY() + artSize * 0.06f,
                artSize * 0.82f,
                Color.argb(145, Color.red(primaryAccent), Color.green(primaryAccent), Color.blue(primaryAccent)),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(artRect.centerX(), artRect.centerY() + artSize * 0.06f, artSize * 0.82f, artShadowPaint)

            val framePad = artSize * 0.036f
            val frameRect = RectF(
                artRect.left - framePad,
                artRect.top - framePad,
                artRect.right + framePad,
                artRect.bottom + framePad,
            )
            drawFrostedGlassPanel(canvas, frameRect, radius = artRadius + framePad * 0.8f)
            drawGlassArt(canvas, artRect, radius = artRadius)

            val maxTextW = w * 0.86f
            titlePaint.textSize = w * 0.054f
            titlePaint.textAlign = Paint.Align.CENTER
            titlePaint.setShadowLayer(14f, 0f, 3f, Color.argb(135, 0, 0, 0))
            val titleTrunc = TextUtils.ellipsize(snap.title, titlePaint, maxTextW, TextUtils.TruncateAt.END).toString()
            canvas.drawText(titleTrunc, w * 0.5f, frameRect.bottom + h * 0.046f, titlePaint)

            if (snap.artist.isNotBlank()) {
                artistPaint.textSize = w * 0.037f
                artistPaint.textAlign = Paint.Align.CENTER
                artistPaint.setShadowLayer(10f, 0f, 2f, Color.argb(105, 0, 0, 0))
                val artistTrunc = TextUtils.ellipsize(snap.artist, artistPaint, maxTextW, TextUtils.TruncateAt.END).toString()
                canvas.drawText(artistTrunc, w * 0.5f, frameRect.bottom + h * 0.078f, artistPaint)
            }
            titlePaint.textAlign = Paint.Align.LEFT
            artistPaint.textAlign = Paint.Align.LEFT
        }

        private fun drawGlassArt(canvas: Canvas, rect: RectF, radius: Float) {
            val art = cachedArt
            if (art != null && !art.isRecycled) {
                canvas.save()
                val clip = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
                canvas.clipPath(clip)
                canvas.drawBitmap(art, null, rect, artPaint)
                glossPaint.shader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    intArrayOf(Color.argb(64, 255, 255, 255), Color.TRANSPARENT, Color.argb(24, 0, 0, 0)),
                    floatArrayOf(0f, 0.42f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(rect, glossPaint)
                canvas.restore()
            } else {
                val placeholder = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(55, 255, 255, 255) }
                canvas.drawRoundRect(rect, radius, radius, placeholder)
            }
            artBorderPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.bottom,
                intArrayOf(Color.argb(165, 255, 255, 255), Color.argb(48, 255, 255, 255)),
                null,
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(rect, radius, radius, artBorderPaint)
        }

        private fun drawFrostedGlassPanel(
            canvas: Canvas,
            rect: RectF,
            radius: Float,
        ) {
            // Prominent luminous frosted glass: bright top-left refraction + translucent frost body
            glassFillPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(
                    Color.argb(92, 255, 255, 255),
                    Color.argb(46, 255, 255, 255),
                    Color.argb(54, 18, 18, 28),
                ),
                floatArrayOf(0f, 0.38f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(rect, radius, radius, glassFillPaint)

            glassBorderPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(
                    Color.argb(178, 255, 255, 255),
                    Color.argb(56, 255, 255, 255),
                    Color.argb(122, 255, 255, 255),
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(rect, radius, radius, glassBorderPaint)
        }
    }

    private companion object {
        const val PAUSE_REVERT_DELAY_MS = 4_000L
    }
}

/** Generates a tiny repeatable monochrome frosted-glass grain tile (128x128). */
private fun createFrostedGrainTile(size: Int = 128): Bitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val pixels = IntArray(size * size)
    var seed = 0x517CC1B7
    for (i in pixels.indices) {
        seed = seed * 1664525 + 1013904223
        val v = (seed ushr 24) and 0xFF
        pixels[i] = Color.argb(255, v, v, v)
    }
    bmp.setPixels(pixels, 0, size, 0, 0, size, size)
    return bmp
}

private fun liftForGlow(color: Int): Int {
    val r = (Color.red(color) + (255 - Color.red(color)) * 0.56f).toInt().coerceIn(0, 255)
    val g = (Color.green(color) + (255 - Color.green(color)) * 0.56f).toInt().coerceIn(0, 255)
    val b = (Color.blue(color) + (255 - Color.blue(color)) * 0.56f).toInt().coerceIn(0, 255)
    return Color.rgb(r, g, b)
}

internal fun blendDark(color: Int, factor: Float): Int {
    val f = factor.coerceIn(0f, 1f)
    val r = (Color.red(color) * f).toInt().coerceIn(8, 255)
    val g = (Color.green(color) * f).toInt().coerceIn(8, 255)
    val b = (Color.blue(color) * f).toInt().coerceIn(14, 255)
    return Color.rgb(r, g, b)
}

/** Boosts color saturation before blurring so album backdrops stay jewel-toned instead of muddy. */
private fun boostSaturation(source: Bitmap, saturation: Float): Bitmap {
    val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val matrix = ColorMatrix().apply { setSaturation(saturation) }
    paint.colorFilter = ColorMatrixColorFilter(matrix)
    canvas.drawBitmap(source, 0f, 0f, paint)
    return out
}

/** Samples vibrant top and bottom accents from album artwork, preferring saturated pixels over greys. */
private fun sampleDualTints(bitmap: Bitmap): Pair<Int, Int> {
    val top = sampleRegionTint(bitmap, 0, bitmap.height / 2)
    val bottom = sampleRegionTint(bitmap, bitmap.height / 2, bitmap.height)
    return top to bottom
}

private fun sampleRegionTint(bitmap: Bitmap, yStart: Int, yEnd: Int): Int {
    val stepX = (bitmap.width / 16).coerceAtLeast(1)
    val stepY = ((yEnd - yStart) / 10).coerceAtLeast(1)
    var rSum = 0.0
    var gSum = 0.0
    var bSum = 0.0
    var weightSum = 0.0
    val hsv = FloatArray(3)
    var y = yStart
    while (y < yEnd) {
        var x = 0
        while (x < bitmap.width) {
            val c = bitmap.getPixel(x, y)
            Color.colorToHSV(c, hsv)
            val sat = hsv[1]
            val bri = hsv[2]
            if (bri > 0.12f) {
                val w = (0.15 + sat * sat * 2.5) * (if (bri in 0.25f..0.90f) 1.2 else 0.7)
                rSum += Color.red(c) * w
                gSum += Color.green(c) * w
                bSum += Color.blue(c) * w
                weightSum += w
            }
            x += stepX
        }
        y += stepY
    }
    if (weightSum <= 0.0) return Color.rgb(164, 92, 140)
    return Color.rgb(
        (rSum / weightSum).toInt().coerceIn(24, 240),
        (gSum / weightSum).toInt().coerceIn(24, 240),
        (bSum / weightSum).toInt().coerceIn(30, 245),
    )
}

/** Pure-Android multi-pass separable box blur approximating a silky Gaussian blur on downscaled covers. */
private fun fastBoxBlur(source: Bitmap, radius: Int, passes: Int = 2): Bitmap {
    val w = source.width
    val h = source.height
    if (w <= 2 || h <= 2 || radius <= 0) return source
    val src = IntArray(w * h)
    val dst = IntArray(w * h)
    source.getPixels(src, 0, w, 0, 0, w, h)
    val r = radius.coerceIn(1, min(w, h) / 2)
    val div = r * 2 + 1

    repeat(passes.coerceIn(1, 3)) {
        for (y in 0 until h) {
            val row = y * w
            var rSum = 0
            var gSum = 0
            var bSum = 0
            for (i in -r..r) {
                val px = src[row + i.coerceIn(0, w - 1)]
                rSum += (px shr 16) and 0xFF
                gSum += (px shr 8) and 0xFF
                bSum += px and 0xFF
            }
            for (x in 0 until w) {
                dst[row + x] = Color.rgb(rSum / div, gSum / div, bSum / div)
                val outPx = src[row + (x - r).coerceAtLeast(0)]
                val inPx = src[row + (x + r + 1).coerceAtMost(w - 1)]
                rSum += ((inPx shr 16) and 0xFF) - ((outPx shr 16) and 0xFF)
                gSum += ((inPx shr 8) and 0xFF) - ((outPx shr 8) and 0xFF)
                bSum += (inPx and 0xFF) - (outPx and 0xFF)
            }
        }
        for (x in 0 until w) {
            var rSum = 0
            var gSum = 0
            var bSum = 0
            for (i in -r..r) {
                val px = dst[i.coerceIn(0, h - 1) * w + x]
                rSum += (px shr 16) and 0xFF
                gSum += (px shr 8) and 0xFF
                bSum += px and 0xFF
            }
            for (y in 0 until h) {
                src[y * w + x] = Color.rgb(rSum / div, gSum / div, bSum / div)
                val outPx = dst[(y - r).coerceAtLeast(0) * w + x]
                val inPx = dst[(y + r + 1).coerceAtMost(h - 1) * w + x]
                rSum += ((inPx shr 16) and 0xFF) - ((outPx shr 16) and 0xFF)
                gSum += ((inPx shr 8) and 0xFF) - ((outPx shr 8) and 0xFF)
                bSum += (inPx and 0xFF) - (outPx and 0xFF)
            }
        }
    }
    return Bitmap.createBitmap(src, w, h, Bitmap.Config.ARGB_8888)
}
