package org.ytm.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ytm.app.core.ArtAccent
import org.ytm.app.core.Covers
import org.ytm.app.core.Links
import org.ytm.app.core.SquareCrop
import org.ytm.app.core.vivid
import uniffi.ytm_ffi.Lyrics
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

internal enum class StoryBackground(val label: String) {
    GRADIENT("Gradient"),
    MESH("Mesh"),
    DARK("Dark"),
    COVER("Cover"),
    PHOTO("Photo"),
}

internal enum class StoryBackdrop(
    val label: String,
    val defaultBackground: StoryBackground,
) {
    MINIMAL("Minimal", StoryBackground.GRADIENT),
    MESH("Mesh", StoryBackground.MESH),
    VINYL("Vinyl", StoryBackground.COVER),
    ;

    val isMinimal: Boolean get() = this == MINIMAL
    val isVideo: Boolean get() = this == VINYL
}

internal data class MinimalPalette(
    val bgTop: Int,
    val bgMid: Int,
    val bgBottom: Int,
    val headerTint: Int,
    val subtitleTint: Int,
) {
    companion object {
        fun fromColor(argb: Int): MinimalPalette {
            val (h, s, _) = rgbToHsv(argb)
            if (s < 0.08f) {
                return MinimalPalette(
                    bgTop = hsvToArgb(0f, 0f, 0.20f),
                    bgMid = hsvToArgb(0f, 0f, 0.12f),
                    bgBottom = hsvToArgb(0f, 0f, 0.05f),
                    headerTint = hsvToArgb(0f, 0f, 0.60f),
                    subtitleTint = hsvToArgb(0f, 0f, 0.85f),
                )
            }
            return MinimalPalette(
                bgTop = hsvToArgb(h, (s * 1.15f).coerceIn(0.25f, 0.82f), 0.20f),
                bgMid = hsvToArgb(h, (s * 1.05f).coerceIn(0.22f, 0.75f), 0.12f),
                bgBottom = hsvToArgb(h, (s * 1.15f).coerceIn(0.25f, 0.82f), 0.05f),
                headerTint = hsvToArgb(h, (s * 0.16f).coerceIn(0f, 0.12f), 0.60f),
                subtitleTint = hsvToArgb(h, (s * 0.38f).coerceIn(0.16f, 0.30f), 0.91f),
            )
        }

        fun toHexRgb(argb: Int): String = String.format(java.util.Locale.US, "#%06X", argb and 0x00FFFFFF)

        internal fun rgbToHsv(argb: Int): Triple<Float, Float, Float> {
            val r = ((argb shr 16) and 0xFF) / 255f
            val g = ((argb shr 8) and 0xFF) / 255f
            val b = (argb and 0xFF) / 255f
            val hi = max(r, max(g, b))
            val lo = min(r, min(g, b))
            val d = hi - lo
            val h = when {
                d <= 1e-5f -> 0f
                hi == r -> 60f * (((g - b) / d) % 6f)
                hi == g -> 60f * (((b - r) / d) + 2f)
                else -> 60f * (((r - g) / d) + 4f)
            }.let { if (it < 0f) it + 360f else it }
            val s = if (hi <= 1e-5f) 0f else d / hi
            return Triple(h, s, hi)
        }

        internal fun hsvToArgb(h: Float, s: Float, v: Float): Int {
            val c = v * s
            val hue = ((h % 360f) + 360f) % 360f
            val x = c * (1f - kotlin.math.abs((hue / 60f) % 2f - 1f))
            val m = v - c
            val (r1, g1, b1) = when {
                hue < 60f -> Triple(c, x, 0f)
                hue < 120f -> Triple(x, c, 0f)
                hue < 180f -> Triple(0f, c, x)
                hue < 240f -> Triple(0f, x, c)
                hue < 300f -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }
            val r = ((r1 + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
            val g = ((g1 + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
            val b = ((b1 + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}

internal enum class StoryMode(val label: String) {
    SONG("Song"),
    LYRICS("Lyrics"),
}

internal data class StoryRequest(
    val videoId: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val coverUrl: String? = null,
    val lyricLines: List<String> = emptyList(),
    val initialLyricIndex: Int? = null,
)

/** Contiguous selection of up to [MAX_LINES] lyric lines for a Story card. */
internal object LyricSelection {
    const val MAX_LINES = 10

    fun initial(lines: List<String>, index: Int?): IntRange? {
        if (index != null && index in lines.indices && lines[index].isNotBlank()) return index..index
        val first = lines.indexOfFirst { it.isNotBlank() }
        return if (first >= 0) first..first else null
    }

    fun toggle(current: IntRange?, tapped: Int, totalLines: Int): IntRange? {
        if (tapped !in 0 until totalLines) return current
        if (current == null) return tapped..tapped
        if (tapped == current.first && tapped == current.last) return current
        if (tapped == current.first) return (current.first + 1)..current.last
        if (tapped == current.last) return current.first..(current.last - 1)
        if (tapped in current) return tapped..tapped
        val expanded = min(current.first, tapped)..max(current.last, tapped)
        return if (expanded.last - expanded.first + 1 <= MAX_LINES) expanded else tapped..tapped
    }

    fun extractLines(lyrics: Lyrics?): List<String> {
        if (lyrics == null) return emptyList()
        if (lyrics.lines.isNotEmpty()) {
            return lyrics.lines.sortedBy { it.startMs }.map { it.text.trim() }.filter { it.isNotEmpty() }
        }
        return lyrics.plainText.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun mapRawIndex(lyrics: Lyrics?, rawIndex: Int?): Int? {
        if (lyrics == null || rawIndex == null || rawIndex < 0) return null
        val raw = if (lyrics.lines.isNotEmpty()) {
            lyrics.lines.sortedBy { it.startMs }.map { it.text }
        } else {
            lyrics.plainText.orEmpty().lines()
        }
        return mapNonBlankIndex(raw, rawIndex)
    }

    internal fun mapNonBlankIndex(rawLines: List<String>, rawIndex: Int?): Int? {
        if (rawIndex == null || rawIndex !in rawLines.indices) return null
        if (rawLines[rawIndex].trim().isEmpty()) return null
        var mapped = 0
        for (i in 0 until rawIndex) {
            if (rawLines[i].trim().isNotEmpty()) mapped++
        }
        return mapped
    }
}

internal object StoryFormatting {
    fun quoteFontPx(lines: List<String>, canvasWidth: Int): Float {
        val scale = canvasWidth / 1080f
        val chars = lines.sumOf { it.length }
        val base = when {
            lines.size <= 2 && chars <= 48 -> 52f
            lines.size <= 4 && chars <= 100 -> 46f
            lines.size <= 5 && chars <= 170 -> 40f
            lines.size <= 7 && chars <= 280 -> 34f
            else -> 28f
        }
        return base * scale
    }

    fun caption(title: String, artist: String, videoId: String): String {
        val header = listOf(title.trim(), artist.trim()).filter { it.isNotEmpty() }.joinToString(" — ")
        val link = Links.song(videoId)
        return if (header.isEmpty()) link else "$header\n$link"
    }

    fun safeFileName(title: String): String {
        val slug = title.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(40)
        return if (slug.isEmpty()) "tarane-story.png" else "tarane-$slug.png"
    }

    fun safeVideoFileName(title: String): String {
        val slug = title.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(40)
        return if (slug.isEmpty()) "tarane-story.mp4" else "tarane-$slug.mp4"
    }
}

internal data class InstagramStoryAssets(
    val sticker: Bitmap,
    val background: Bitmap? = null,
    val topBackgroundColor: String? = null,
    val bottomBackgroundColor: String? = null,
)

/**
 * Renders 9:16 PNG Story/Status cards off the main thread in Tarane's glass & dusk visual style.
 */
internal object StoryCardRenderer {
    const val WIDTH = 1080
    const val HEIGHT = 1920
    const val PREVIEW_WIDTH = 540
    const val PREVIEW_HEIGHT = 960

    private val MESH_ANCHORS = listOf(0.15f to 0.12f, 0.88f to 0.22f, 0.18f to 0.78f, 0.85f to 0.90f)

    private const val INK = 0xFFF6EFE9.toInt()
    private const val INK_DIM = 0xFFC9BCB3.toInt()
    private const val INK_FAINT = 0xFF8F8079.toInt()

    private val grainBitmap: Bitmap by lazy {
        val n = 96
        val random = Random(7)
        val pixels = IntArray(n * n) {
            val v = random.nextInt(256)
            (random.nextInt(40, 90) shl 24) or (v shl 16) or (v shl 8) or v
        }
        Bitmap.createBitmap(pixels, n, n, Bitmap.Config.ARGB_8888)
    }

    private fun Drawable.toSoftwareBitmap(width: Int, height: Int): Bitmap {
        val existing = (this as? BitmapDrawable)?.bitmap
        if (existing != null && !existing.isRecycled && existing.config != Bitmap.Config.HARDWARE) {
            return existing
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        setBounds(0, 0, width, height)
        draw(canvas)
        return bitmap
    }

    suspend fun loadCover(context: Context, coverUrl: String?): Bitmap? {
        if (coverUrl.isNullOrBlank()) return null
        val request = ImageRequest.Builder(context)
            .data(coverUrl)
            .size(Covers.HUGE)
            .transformations(SquareCrop)
            .allowHardware(false)
            .build()
        return try {
            val result = context.imageLoader.execute(request) as? SuccessResult ?: return null
            val drawable = result.drawable
            val side = max(drawable.intrinsicWidth, drawable.intrinsicHeight).coerceAtLeast(1)
            drawable.toSoftwareBitmap(side, side)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    suspend fun loadBackgroundPhoto(context: Context, uri: Uri?): Bitmap? {
        if (uri == null) return null
        val request = ImageRequest.Builder(context)
            .data(uri)
            .size(WIDTH, HEIGHT)
            .allowHardware(false)
            .build()
        return try {
            val result = context.imageLoader.execute(request) as? SuccessResult ?: return null
            val drawable = result.drawable
            val w = drawable.intrinsicWidth.coerceAtLeast(1)
            val h = drawable.intrinsicHeight.coerceAtLeast(1)
            drawable.toSoftwareBitmap(w, h)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    suspend fun render(
        context: Context,
        request: StoryRequest,
        cover: Bitmap?,
        mode: StoryMode,
        backdrop: StoryBackdrop,
        selectedLyrics: List<String>,
        background: StoryBackground = backdrop.defaultBackground,
        customBackground: Bitmap? = null,
        showLogo: Boolean = false,
        width: Int = WIDTH,
        height: Int = HEIGHT,
    ): Bitmap = withContext(Dispatchers.Default) {
        val safeCover = cover?.takeUnless { it.isRecycled }
        val safeCustomBg = customBackground?.takeUnless { it.isRecycled }
        if (backdrop.isVideo) {
            val scene = StoryMotionScene.create(
                context = context,
                request = request,
                cover = safeCover,
                background = background,
                customBackground = safeCustomBg,
                showLogo = showLogo,
                width = width,
                height = height,
            )
            var bitmap: Bitmap? = null
            return@withContext try {
                val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap = out
                scene.drawFrame(Canvas(out), StoryMotionTimeline.INTRO_END_MS)
                out
            } catch (t: Throwable) {
                bitmap?.recycle()
                throw t
            } finally {
                scene.recycle()
            }
        }
        val s = width / 1080f
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val extraBold = loadFont(context, R.font.inter_extrabold, Typeface.DEFAULT_BOLD)
        val semiBold = loadFont(context, R.font.inter_semibold, Typeface.DEFAULT_BOLD)
        val medium = loadFont(context, R.font.inter_medium, Typeface.DEFAULT)

        val coverAccent = safeCover?.let(ArtAccent::of)
        val accentInt = coverAccent ?: ArtAccent.DEFAULT
        val vividAccent = vivid(androidx.compose.ui.graphics.Color(accentInt)).toArgb()
        val meshInts = safeCover?.let(ArtAccent::mesh) ?: IntArray(4) { vividAccent }
        val minimalPalette = minimalPaletteFor(background, coverAccent)

        drawBackdrop(canvas, width.toFloat(), height.toFloat(), background, safeCover, safeCustomBg, vividAccent, meshInts, minimalPalette)

        val useLyrics = mode == StoryMode.LYRICS && selectedLyrics.isNotEmpty()
        if (backdrop.isMinimal) {
            if (useLyrics) {
                drawMinimalLyrics(
                    context, canvas, request, safeCover, minimalPalette,
                    selectedLyrics, extraBold, semiBold, medium,
                    width, height.toFloat(), s, showLogo,
                )
            } else {
                drawMinimalSong(
                    context, canvas, request, safeCover, minimalPalette,
                    extraBold, semiBold, medium,
                    width.toFloat(), height.toFloat(), s, showLogo,
                )
            }
            return@withContext bitmap
        }

        val cardW = 864f * s
        val cardLeft = (width - cardW) / 2f
        val cardPad = 68f * s
        val contentW = (cardW - cardPad * 2f).toInt().coerceAtLeast(1)

        if (useLyrics) {
            drawLyricsCard(
                context, canvas, request, safeCover, vividAccent,
                selectedLyrics, extraBold, semiBold, medium,
                cardLeft, cardW, cardPad, contentW, height.toFloat(), width, s, showLogo,
            )
        } else {
            drawSongCard(
                context, canvas, request, safeCover, vividAccent,
                extraBold, semiBold, medium,
                cardLeft, cardW, cardPad, contentW, height.toFloat(), s, showLogo,
            )
        }
        bitmap
    }

    /**
     * Renders separate sticker + background assets for Instagram Stories so the card can be
     * pinched, dragged, and rotated freely inside Instagram's composer.
     */
    suspend fun renderForInstagram(
        context: Context,
        request: StoryRequest,
        cover: Bitmap?,
        mode: StoryMode,
        backdrop: StoryBackdrop,
        selectedLyrics: List<String>,
        background: StoryBackground = backdrop.defaultBackground,
        customBackground: Bitmap? = null,
        showLogo: Boolean = false,
    ): InstagramStoryAssets = withContext(Dispatchers.Default) {
        val safeCover = cover?.takeUnless { it.isRecycled }
        val safeCustomBg = customBackground?.takeUnless { it.isRecycled }
        val extraBold = loadFont(context, R.font.inter_extrabold, Typeface.DEFAULT_BOLD)
        val semiBold = loadFont(context, R.font.inter_semibold, Typeface.DEFAULT_BOLD)
        val medium = loadFont(context, R.font.inter_medium, Typeface.DEFAULT)

        val coverAccent = safeCover?.let(ArtAccent::of)
        val accentInt = coverAccent ?: ArtAccent.DEFAULT
        val vividAccent = vivid(androidx.compose.ui.graphics.Color(accentInt)).toArgb()
        val meshInts = safeCover?.let(ArtAccent::mesh) ?: IntArray(4) { vividAccent }
        val minimalPalette = minimalPaletteFor(background, coverAccent)

        val useLyrics = mode == StoryMode.LYRICS && selectedLyrics.isNotEmpty()
        if (backdrop.isMinimal && background == StoryBackground.GRADIENT) {
            val sticker = if (useLyrics) {
                renderMinimalLyricsSticker(
                    context, request, safeCover, minimalPalette,
                    selectedLyrics, extraBold, semiBold, medium, showLogo,
                )
            } else {
                renderMinimalSongSticker(
                    context, request, safeCover, minimalPalette,
                    extraBold, semiBold, medium, showLogo,
                )
            }
            return@withContext InstagramStoryAssets(
                sticker = sticker,
                background = null,
                topBackgroundColor = MinimalPalette.toHexRgb(minimalPalette.bgTop),
                bottomBackgroundColor = MinimalPalette.toHexRgb(minimalPalette.bgBottom),
            )
        }

        val backgroundBmp = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val sticker = try {
            drawBackdrop(
                Canvas(backgroundBmp), WIDTH.toFloat(), HEIGHT.toFloat(),
                background, safeCover, safeCustomBg, vividAccent, meshInts, minimalPalette,
            )
            if (backdrop.isMinimal) {
                if (useLyrics) {
                    renderMinimalLyricsSticker(
                        context, request, safeCover, minimalPalette,
                        selectedLyrics, extraBold, semiBold, medium, showLogo,
                    )
                } else {
                    renderMinimalSongSticker(
                        context, request, safeCover, minimalPalette,
                        extraBold, semiBold, medium, showLogo,
                    )
                }
            } else if (useLyrics) {
                renderLyricsCardSticker(
                    context, request, safeCover, vividAccent,
                    selectedLyrics, extraBold, semiBold, medium, showLogo,
                )
            } else {
                renderSongCardSticker(
                    context, request, safeCover, vividAccent,
                    extraBold, semiBold, medium, showLogo,
                )
            }
        } catch (t: Throwable) {
            backgroundBmp.recycle()
            throw t
        }
        InstagramStoryAssets(sticker = sticker, background = backgroundBmp)
    }

    internal fun drawStoryBackground(
        canvas: Canvas,
        width: Float,
        height: Float,
        background: StoryBackground,
        cover: Bitmap?,
        customBackground: Bitmap? = null,
        coverAlpha: Int = StoryMotionTimeline.BACKDROP_COVER_ALPHA,
    ) {
        val safeCover = cover?.takeUnless { it.isRecycled }
        val safeCustomBg = customBackground?.takeUnless { it.isRecycled }
        val coverAccent = safeCover?.let(ArtAccent::of)
        val accentInt = coverAccent ?: ArtAccent.DEFAULT
        val vividAccent = vivid(androidx.compose.ui.graphics.Color(accentInt)).toArgb()
        val meshInts = safeCover?.let(ArtAccent::mesh) ?: IntArray(4) { vividAccent }
        val minimalPalette = minimalPaletteFor(background, coverAccent)
        drawBackdrop(canvas, width, height, background, safeCover, safeCustomBg, vividAccent, meshInts, minimalPalette, coverAlpha)
    }

    private fun minimalPaletteFor(background: StoryBackground, coverAccent: Int?): MinimalPalette {
        val base = MinimalPalette.fromColor(coverAccent ?: 0xFF666666.toInt())
        if (background == StoryBackground.GRADIENT) return base
        // Over brighter mesh/cover or dark backdrops, lift the header tint so the brand mark reads cleanly.
        val (h, s, _) = MinimalPalette.rgbToHsv(base.headerTint)
        return base.copy(
            bgMid = 0xFF141016.toInt(),
            headerTint = MinimalPalette.hsvToArgb(h, s, 0.80f),
        )
    }

    private fun renderMinimalSongSticker(
        context: Context,
        request: StoryRequest,
        cover: Bitmap?,
        palette: MinimalPalette,
        extraBold: Typeface,
        semiBold: Typeface,
        medium: Typeface,
        showLogo: Boolean,
    ): Bitmap {
        val s = 1.5f
        val artSize = 406f * s
        val contentW = artSize.toInt().coerceAtLeast(1)
        val titleText = request.title.ifBlank { "Untitled" }
        val artistText = request.artist.trim()
        val subtitleText = if (artistText.isNotEmpty()) "$artistText • Song" else "Song"

        val titlePaint = textPaint(extraBold, 50f * s, Color.WHITE, -0.03f)
        val subtitlePaint = textPaint(medium, 25f * s, palette.subtitleTint, -0.005f)
        val titleLayout = staticLayout(titleText, titlePaint, contentW, maxLines = 2, lineSpacingMult = 1.06f)
        val subtitleLayout = staticLayout(subtitleText, subtitlePaint, contentW, maxLines = 1)

        val headerH = 34f * s
        val gapHeaderToCover = 27f * s
        val gapCoverToTitle = 34f * s
        val gapTitleToSubtitle = 18f * s
        val headerBlockH = if (showLogo) headerH + gapHeaderToCover else 0f
        val blockH = headerBlockH + artSize + gapCoverToTitle +
            titleLayout.height + gapTitleToSubtitle + subtitleLayout.height

        val pad = 24f * s
        val bmpW = (artSize + pad * 2f).toInt().coerceAtLeast(1)
        val bmpH = (blockH + pad * 2f).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        var y = pad
        if (showLogo) {
            drawMinimalBrandHeader(context, canvas, pad, y, headerH, palette, semiBold, s)
            y += headerH + gapHeaderToCover
        }
        drawCover(context, canvas, cover, pad, y, artSize, 10f * s, s, drawBorder = false)
        y += artSize + gapCoverToTitle
        drawLayout(canvas, titleLayout, pad, y)
        y += titleLayout.height + gapTitleToSubtitle
        drawLayout(canvas, subtitleLayout, pad, y)
        return bitmap
    }

    private fun renderMinimalLyricsSticker(
        context: Context,
        request: StoryRequest,
        cover: Bitmap?,
        palette: MinimalPalette,
        selectedLyrics: List<String>,
        extraBold: Typeface,
        semiBold: Typeface,
        medium: Typeface,
        showLogo: Boolean,
    ): Bitmap {
        val s = 1.2f
        val virtualW = (WIDTH * s).toInt()
        val colW = 740f * s
        val contentW = colW.toInt().coerceAtLeast(1)

        val headerH = 34f * s
        val thumbSize = 96f * s
        val trackGap = 22f * s
        val trackTextW = (contentW - thumbSize - trackGap).toInt().coerceAtLeast(1)

        val titlePaint = textPaint(extraBold, 32f * s, Color.WHITE, -0.02f)
        val artistText = request.artist.trim()
        val subtitleText = if (artistText.isNotEmpty()) "$artistText • Lyrics" else "Lyrics"
        val subtitlePaint = textPaint(medium, 24f * s, palette.subtitleTint, 0f)

        val titleLayout = staticLayout(request.title.ifBlank { "Untitled" }, titlePaint, trackTextW, maxLines = 2, lineSpacingMult = 1.08f)
        val subtitleLayout = staticLayout(subtitleText, subtitlePaint, trackTextW, maxLines = 1)
        val trackTextH = titleLayout.height + 8f * s + subtitleLayout.height
        val trackRowH = max(thumbSize, trackTextH)

        val barW = 6f * s
        val barGap = 24f * s
        val quoteW = (contentW - barW - barGap).toInt().coerceAtLeast(1)
        val gapHeaderToTrack = 36f * s
        val gapTrackToQuote = 44f * s
        val headerBlockH = if (showLogo) headerH + gapHeaderToTrack else 0f
        val maxQuoteH = (1600f * s - headerBlockH - trackRowH - gapTrackToQuote).coerceAtLeast(320f * s)
        val (quoteLayouts, lineGap) = fitQuoteLayouts(
            selectedLyrics = selectedLyrics,
            extraBold = extraBold,
            color = Color.WHITE,
            quoteW = quoteW,
            canvasWidth = virtualW,
            s = s,
            maxQuoteHeight = maxQuoteH,
        )
        val quoteBlockH = quoteLayouts.sumOf { it.height } + lineGap * (quoteLayouts.size - 1).coerceAtLeast(0)
        val blockH = headerBlockH + trackRowH + gapTrackToQuote + quoteBlockH

        val pad = 24f * s
        val bmpW = (colW + pad * 2f).toInt().coerceAtLeast(1)
        val bmpH = (blockH + pad * 2f).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        var y = pad
        if (showLogo) {
            drawMinimalBrandHeader(context, canvas, pad, y, headerH, palette, semiBold, s)
            y += headerH + gapHeaderToTrack
        }

        drawCover(context, canvas, cover, pad, y + (trackRowH - thumbSize) / 2f, thumbSize, 10f * s, s, drawBorder = false)
        val textTop = y + (trackRowH - trackTextH) / 2f
        drawLayout(canvas, titleLayout, pad + thumbSize + trackGap, textTop)
        drawLayout(canvas, subtitleLayout, pad + thumbSize + trackGap, textTop + titleLayout.height + 8f * s)
        y += trackRowH + gapTrackToQuote

        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.subtitleTint }
        canvas.drawRoundRect(RectF(pad, y + 4f * s, pad + barW, y + quoteBlockH - 4f * s), barW / 2f, barW / 2f, barPaint)

        var lineY = y
        val quoteX = pad + barW + barGap
        quoteLayouts.forEachIndexed { idx, layout ->
            drawLayout(canvas, layout, quoteX, lineY)
            lineY += layout.height
            if (idx < quoteLayouts.lastIndex) lineY += lineGap
        }
        return bitmap
    }

    private fun renderSongCardSticker(
        context: Context,
        request: StoryRequest,
        cover: Bitmap?,
        vividAccent: Int,
        extraBold: Typeface,
        semiBold: Typeface,
        medium: Typeface,
        showLogo: Boolean,
    ): Bitmap {
        val s = 1f
        val cardW = 864f
        val cardPad = 68f
        val contentW = (cardW - cardPad * 2f).toInt().coerceAtLeast(1)
        val artSize = cardW - cardPad * 2f
        val titleText = request.title.ifBlank { "Untitled" }
        val artistText = request.artist
        val albumText = request.album?.trim()?.takeIf { it.isNotEmpty() && it != titleText }

        val titleLayout = staticLayout(titleText, textPaint(extraBold, 48f, INK, -0.03f), contentW, maxLines = 2, lineSpacingMult = 1.08f)
        val artistLayout = if (artistText.isNotBlank()) staticLayout(artistText, textPaint(semiBold, 33f, INK_DIM, -0.01f), contentW, maxLines = 1) else null
        val albumLayout = albumText?.let { staticLayout(it, textPaint(medium, 25f, INK_FAINT, 0f), contentW, maxLines = 1) }

        var contentH = artSize + 48f + titleLayout.height
        if (artistLayout != null) contentH += 14f + artistLayout.height
        if (albumLayout != null) contentH += 10f + albumLayout.height
        if (showLogo) contentH += 42f + 34f + 48f
        val minCardH = if (showLogo) 920f else 820f
        val cardH = (contentH + cardPad * 2f).coerceIn(minCardH, 1460f)

        val shadowPad = 68f
        val bmpW = (cardW + shadowPad * 2f).toInt()
        val bmpH = (cardH + shadowPad * 2f).toInt()
        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        drawSongCard(
            context, Canvas(bitmap), request, cover, vividAccent,
            extraBold, semiBold, medium,
            shadowPad, cardW, cardPad, contentW, bmpH.toFloat(), s, showLogo,
        )
        return bitmap
    }

    private fun renderLyricsCardSticker(
        context: Context,
        request: StoryRequest,
        cover: Bitmap?,
        vividAccent: Int,
        selectedLyrics: List<String>,
        extraBold: Typeface,
        semiBold: Typeface,
        medium: Typeface,
        showLogo: Boolean,
    ): Bitmap {
        val s = 1f
        val cardW = 864f
        val cardPad = 68f
        val contentW = (cardW - cardPad * 2f).toInt().coerceAtLeast(1)

        val thumbSize = 124f
        val headerTextW = (contentW - thumbSize - 28f).toInt().coerceAtLeast(1)
        val headerTitle = staticLayout(request.title.ifBlank { "Untitled" }, textPaint(extraBold, 33f, INK, -0.02f), headerTextW, maxLines = 2, lineSpacingMult = 1.08f)
        val headerArtist = if (request.artist.isNotBlank()) staticLayout(request.artist, textPaint(medium, 26f, INK_DIM, 0f), headerTextW, maxLines = 1) else null
        val headerH = max(thumbSize, headerTitle.height + (headerArtist?.let { 8f + it.height } ?: 0f))

        val quoteW = (contentW - 7f - 28f).toInt().coerceAtLeast(1)
        val footerReserve = if (showLogo) 48f + 34f + 48f else 0f
        val maxQuoteH = (1480f - cardPad * 2f - headerH - 36f - 44f - footerReserve).coerceAtLeast(240f)
        val (quoteLayouts, lineGap) = fitQuoteLayouts(
            selectedLyrics = selectedLyrics,
            extraBold = extraBold,
            color = INK,
            quoteW = quoteW,
            canvasWidth = WIDTH,
            s = s,
            maxQuoteHeight = maxQuoteH,
        )
        val quoteBlockH = quoteLayouts.sumOf { it.height } + lineGap * (quoteLayouts.size - 1).coerceAtLeast(0)

        var contentH = headerH + 36f + 44f + quoteBlockH
        if (showLogo) contentH += 48f + 34f + 48f
        val minCardH = if (showLogo) 760f else 620f
        val cardH = (contentH + cardPad * 2f).coerceIn(minCardH, 1480f)

        val shadowPad = 68f
        val bmpW = (cardW + shadowPad * 2f).toInt()
        val bmpH = (cardH + shadowPad * 2f).toInt()
        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        drawLyricsCard(
            context, Canvas(bitmap), request, cover, vividAccent,
            selectedLyrics, extraBold, semiBold, medium,
            shadowPad, cardW, cardPad, contentW, bmpH.toFloat(), WIDTH, s, showLogo,
        )
        return bitmap
    }

    private fun drawBackdrop(
        canvas: Canvas,
        w: Float,
        h: Float,
        background: StoryBackground,
        cover: Bitmap?,
        customBackground: Bitmap?,
        vividAccent: Int,
        meshInts: IntArray,
        minimalPalette: MinimalPalette,
        coverAlpha: Int = StoryMotionTimeline.BACKDROP_COVER_ALPHA,
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        when (background) {
            StoryBackground.GRADIENT -> {
                paint.shader = LinearGradient(
                    0f, 0f, 0f, h,
                    intArrayOf(minimalPalette.bgTop, minimalPalette.bgMid, minimalPalette.bgBottom),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(0f, 0f, w, h, paint)
                return
            }
            StoryBackground.COVER -> {
                canvas.drawColor(StoryMotionTimeline.BACKDROP_BASE_COLOR)
                if (cover != null && cover.width > 0 && cover.height > 0) {
                    drawCenterCroppedBitmap(canvas, cover, w, h, alpha = coverAlpha)
                }
                return
            }
            StoryBackground.PHOTO -> {
                canvas.drawColor(0xFF0B0707.toInt())
                if (customBackground != null && !customBackground.isRecycled &&
                    customBackground.width > 0 && customBackground.height > 0
                ) {
                    drawCenterCroppedBitmap(canvas, customBackground, w, h, alpha = 255)
                    paint.shader = LinearGradient(
                        0f, 0f, 0f, h,
                        intArrayOf(0x73000000, 0x80000000.toInt(), 0x99000000.toInt()),
                        floatArrayOf(0f, 0.5f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                    canvas.drawRect(0f, 0f, w, h, paint)
                    return
                }
                paint.shader = RadialGradient(
                    w * 0.5f, h * 0.36f, w * 0.88f,
                    withAlpha(vividAccent, 64), withAlpha(vividAccent, 0),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(0f, 0f, w, h, paint)
            }
            StoryBackground.MESH -> {
                canvas.drawColor(0xFF07050A.toInt())
                val reach = max(w, h) * 0.75f
                meshInts.forEachIndexed { i, color ->
                    val (ax, ay) = MESH_ANCHORS[i]
                    val cx = w * ax
                    val cy = h * ay
                    paint.shader = RadialGradient(
                        cx, cy, reach,
                        withAlpha(color, 217), withAlpha(color, 0),
                        Shader.TileMode.CLAMP,
                    )
                    canvas.drawRect(0f, 0f, w, h, paint)
                }
                paint.shader = LinearGradient(
                    0f, 0f, 0f, h,
                    intArrayOf(0x2E000000, 0x4D000000, 0x94000000.toInt()),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(0f, 0f, w, h, paint)
            }
            StoryBackground.DARK -> {
                canvas.drawColor(0xFF0B0707.toInt())
                paint.shader = RadialGradient(
                    w * 0.5f, h * 0.36f, w * 0.88f,
                    withAlpha(vividAccent, 64), withAlpha(vividAccent, 0),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(0f, 0f, w, h, paint)
            }
        }
        val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(grainBitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            alpha = 26
        }
        canvas.drawRect(0f, 0f, w, h, grainPaint)
    }

    private fun drawCenterCroppedBitmap(
        canvas: Canvas,
        source: Bitmap,
        w: Float,
        h: Float,
        alpha: Int,
    ) {
        val dstRatio = w / h
        val srcRatio = source.width.toFloat() / source.height.toFloat()
        val srcRect = if (srcRatio > dstRatio) {
            val cropW = (source.height * dstRatio).roundToInt().coerceIn(1, source.width)
            val left = (source.width - cropW) / 2
            Rect(left, 0, left + cropW, source.height)
        } else {
            val cropH = (source.width / dstRatio).roundToInt().coerceIn(1, source.height)
            val top = (source.height - cropH) / 2
            Rect(0, top, source.width, top + cropH)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.alpha = alpha
        }
        canvas.drawBitmap(source, srcRect, RectF(0f, 0f, w, h), paint)
    }

    private fun drawMinimalBrandHeader(
        context: Context,
        canvas: Canvas,
        left: Float,
        top: Float,
        iconSize: Float,
        palette: MinimalPalette,
        semiBold: Typeface,
        s: Float,
    ) {
        val radius = iconSize / 2f
        val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.headerTint }
        canvas.drawCircle(left + radius, top + radius, radius, circlePaint)

        ContextCompat.getDrawable(context, R.drawable.tarane_icon_monochrome)?.mutate()?.let { mark ->
            mark.setTint(palette.bgMid)
            val pad = (-4f * s).toInt()
            mark.setBounds(
                (left + pad).toInt(),
                (top + pad).toInt(),
                (left + iconSize - pad).toInt(),
                (top + iconSize - pad).toInt(),
            )
            mark.draw(canvas)
        }

        val brandPaint = textPaint(semiBold, 27f * s, palette.headerTint, -0.02f)
        val baseline = top + radius - (brandPaint.descent() + brandPaint.ascent()) / 2f
        canvas.drawText("Tarane", left + iconSize + 10f * s, baseline, brandPaint)
    }

    private fun drawMinimalSong(
        context: Context,
        canvas: Canvas,
        request: StoryRequest,
        cover: Bitmap?,
        palette: MinimalPalette,
        extraBold: Typeface,
        semiBold: Typeface,
        medium: Typeface,
        totalW: Float,
        totalH: Float,
        s: Float,
        showLogo: Boolean,
    ) {
        val artSize = 406f * s
        val left = (totalW - artSize) / 2f
        val contentW = artSize.toInt().coerceAtLeast(1)

        val titleText = request.title.ifBlank { "Untitled" }
        val artistText = request.artist.trim()
        val subtitleText = if (artistText.isNotEmpty()) "$artistText • Song" else "Song"

        val titlePaint = textPaint(extraBold, 50f * s, Color.WHITE, -0.03f)
        val subtitlePaint = textPaint(medium, 25f * s, palette.subtitleTint, -0.005f)

        val titleLayout = staticLayout(titleText, titlePaint, contentW, maxLines = 2, lineSpacingMult = 1.06f)
        val subtitleLayout = staticLayout(subtitleText, subtitlePaint, contentW, maxLines = 1)

        val headerH = 34f * s
        val gapHeaderToCover = 27f * s
        val gapCoverToTitle = 34f * s
        val gapTitleToSubtitle = 18f * s

        val headerBlockH = if (showLogo) headerH + gapHeaderToCover else 0f
        val blockH = headerBlockH + artSize + gapCoverToTitle +
            titleLayout.height + gapTitleToSubtitle + subtitleLayout.height
        var y = (totalH - blockH) * 0.465f

        if (showLogo) {
            drawMinimalBrandHeader(context, canvas, left, y, headerH, palette, semiBold, s)
            y += headerH + gapHeaderToCover
        }

        drawCover(context, canvas, cover, left, y, artSize, 10f * s, s, drawBorder = false)
        y += artSize + gapCoverToTitle

        drawLayout(canvas, titleLayout, left, y)
        y += titleLayout.height + gapTitleToSubtitle

        drawLayout(canvas, subtitleLayout, left, y)
    }

    private fun drawMinimalLyrics(
        context: Context,
        canvas: Canvas,
        request: StoryRequest,
        cover: Bitmap?,
        palette: MinimalPalette,
        selectedLyrics: List<String>,
        extraBold: Typeface,
        semiBold: Typeface,
        medium: Typeface,
        canvasWidth: Int,
        totalH: Float,
        s: Float,
        showLogo: Boolean,
    ) {
        val colW = 740f * s
        val left = (canvasWidth - colW) / 2f
        val contentW = colW.toInt().coerceAtLeast(1)

        val headerH = 34f * s
        val thumbSize = 96f * s
        val trackGap = 22f * s
        val trackTextW = (contentW - thumbSize - trackGap).toInt().coerceAtLeast(1)

        val titlePaint = textPaint(extraBold, 32f * s, Color.WHITE, -0.02f)
        val artistText = request.artist.trim()
        val subtitleText = if (artistText.isNotEmpty()) "$artistText • Lyrics" else "Lyrics"
        val subtitlePaint = textPaint(medium, 24f * s, palette.subtitleTint, 0f)

        val titleLayout = staticLayout(request.title.ifBlank { "Untitled" }, titlePaint, trackTextW, maxLines = 2, lineSpacingMult = 1.08f)
        val subtitleLayout = staticLayout(subtitleText, subtitlePaint, trackTextW, maxLines = 1)
        val trackTextH = titleLayout.height + 8f * s + subtitleLayout.height
        val trackRowH = max(thumbSize, trackTextH)

        val barW = 6f * s
        val barGap = 24f * s
        val quoteW = (contentW - barW - barGap).toInt().coerceAtLeast(1)
        val gapHeaderToTrack = 36f * s
        val gapTrackToQuote = 44f * s
        val headerBlockH = if (showLogo) headerH + gapHeaderToTrack else 0f
        val maxQuoteH = (totalH - 240f * s - headerBlockH - trackRowH - gapTrackToQuote).coerceAtLeast(320f * s)
        val (quoteLayouts, lineGap) = fitQuoteLayouts(
            selectedLyrics = selectedLyrics,
            extraBold = extraBold,
            color = Color.WHITE,
            quoteW = quoteW,
            canvasWidth = canvasWidth,
            s = s,
            maxQuoteHeight = maxQuoteH,
        )
        val quoteBlockH = quoteLayouts.sumOf { it.height } + lineGap * (quoteLayouts.size - 1).coerceAtLeast(0)

        val blockH = headerBlockH + trackRowH + gapTrackToQuote + quoteBlockH
        var y = ((totalH - blockH) * 0.47f).coerceAtLeast(96f * s)

        if (showLogo) {
            drawMinimalBrandHeader(context, canvas, left, y, headerH, palette, semiBold, s)
            y += headerH + gapHeaderToTrack
        }

        drawCover(context, canvas, cover, left, y + (trackRowH - thumbSize) / 2f, thumbSize, 10f * s, s, drawBorder = false)
        val textTop = y + (trackRowH - trackTextH) / 2f
        drawLayout(canvas, titleLayout, left + thumbSize + trackGap, textTop)
        drawLayout(canvas, subtitleLayout, left + thumbSize + trackGap, textTop + titleLayout.height + 8f * s)
        y += trackRowH + gapTrackToQuote

        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.subtitleTint }
        canvas.drawRoundRect(RectF(left, y + 4f * s, left + barW, y + quoteBlockH - 4f * s), barW / 2f, barW / 2f, barPaint)

        var lineY = y
        val quoteX = left + barW + barGap
        quoteLayouts.forEachIndexed { idx, layout ->
            drawLayout(canvas, layout, quoteX, lineY)
            lineY += layout.height
            if (idx < quoteLayouts.lastIndex) lineY += lineGap
        }
    }

    private fun drawSongCard(
        context: Context,
        canvas: Canvas,
        request: StoryRequest,
        cover: Bitmap?,
        vividAccent: Int,
        extraBold: Typeface,
        semiBold: Typeface,
        medium: Typeface,
        cardLeft: Float,
        cardW: Float,
        cardPad: Float,
        contentW: Int,
        totalH: Float,
        s: Float,
        showLogo: Boolean,
    ) {
        val artSize = cardW - cardPad * 2f
        val titleText = request.title.ifBlank { "Untitled" }
        val artistText = request.artist
        val albumText = request.album?.trim()?.takeIf { it.isNotEmpty() && it != titleText }

        val titlePaint = textPaint(extraBold, 48f * s, INK, -0.03f)
        val artistPaint = textPaint(semiBold, 33f * s, INK_DIM, -0.01f)
        val albumPaint = textPaint(medium, 25f * s, INK_FAINT, 0f)

        val titleLayout = staticLayout(titleText, titlePaint, contentW, maxLines = 2, lineSpacingMult = 1.08f)
        val artistLayout = if (artistText.isNotBlank()) staticLayout(artistText, artistPaint, contentW, maxLines = 1) else null
        val albumLayout = albumText?.let { staticLayout(it, albumPaint, contentW, maxLines = 1) }

        val gapArtToText = 48f * s
        val gapTitleToArtist = 14f * s
        val gapArtistToAlbum = 10f * s
        val gapTextToDivider = 42f * s
        val dividerToFooter = 34f * s
        val footerH = 48f * s

        var contentH = artSize + gapArtToText + titleLayout.height
        if (artistLayout != null) contentH += gapTitleToArtist + artistLayout.height
        if (albumLayout != null) contentH += gapArtistToAlbum + albumLayout.height
        if (showLogo) contentH += gapTextToDivider + dividerToFooter + footerH

        val minCardH = if (showLogo) 920f * s else 820f * s
        val cardH = (contentH + cardPad * 2f).coerceIn(minCardH, 1460f * s)
        val cardTop = (totalH - cardH) / 2f
        val cardBottom = cardTop + cardH
        val cardRight = cardLeft + cardW

        drawGlassCard(canvas, cardLeft, cardTop, cardRight, cardBottom, 52f * s, s)

        val x = cardLeft + cardPad
        var y = cardTop + cardPad

        drawCover(context, canvas, cover, x, y, artSize, 34f * s, s)
        y += artSize + gapArtToText

        drawLayout(canvas, titleLayout, x, y)
        y += titleLayout.height
        if (artistLayout != null) {
            y += gapTitleToArtist
            drawLayout(canvas, artistLayout, x, y)
            y += artistLayout.height
        }
        if (albumLayout != null) {
            y += gapArtistToAlbum
            drawLayout(canvas, albumLayout, x, y)
        }

        if (showLogo) {
            val dividerY = cardBottom - cardPad - footerH - dividerToFooter
            drawDivider(canvas, x, cardRight - cardPad, dividerY, s)
            drawFooter(context, canvas, x, cardRight - cardPad, dividerY + dividerToFooter, footerH, vividAccent, semiBold, medium, s, rightLabel = "Listening on Tarane")
        }
    }

    private fun drawLyricsCard(
        context: Context,
        canvas: Canvas,
        request: StoryRequest,
        cover: Bitmap?,
        vividAccent: Int,
        selectedLyrics: List<String>,
        extraBold: Typeface,
        semiBold: Typeface,
        medium: Typeface,
        cardLeft: Float,
        cardW: Float,
        cardPad: Float,
        contentW: Int,
        totalH: Float,
        canvasWidth: Int,
        s: Float,
        showLogo: Boolean,
    ) {
        val thumbSize = 124f * s
        val headerGap = 28f * s
        val headerTextW = (contentW - thumbSize - headerGap).toInt().coerceAtLeast(1)

        val headerTitlePaint = textPaint(extraBold, 33f * s, INK, -0.02f)
        val headerArtistPaint = textPaint(medium, 26f * s, INK_DIM, 0f)
        val headerTitle = staticLayout(request.title.ifBlank { "Untitled" }, headerTitlePaint, headerTextW, maxLines = 2, lineSpacingMult = 1.08f)
        val headerArtist = if (request.artist.isNotBlank()) staticLayout(request.artist, headerArtistPaint, headerTextW, maxLines = 1) else null
        val headerTextH = headerTitle.height + (headerArtist?.let { 8f * s + it.height } ?: 0f)
        val headerH = max(thumbSize, headerTextH)

        val barW = 7f * s
        val barGap = 28f * s
        val quoteW = (contentW - barW - barGap).toInt().coerceAtLeast(1)

        val gapHeaderToDivider = 36f * s
        val gapDividerToQuote = 44f * s
        val gapQuoteToDivider = 48f * s
        val dividerToFooter = 34f * s
        val footerH = 48f * s
        val footerReserve = if (showLogo) gapQuoteToDivider + dividerToFooter + footerH else 0f
        val maxQuoteH = (1480f * s - cardPad * 2f - headerH - gapHeaderToDivider - gapDividerToQuote - footerReserve)
            .coerceAtLeast(240f * s)
        val (quoteLayouts, lineGap) = fitQuoteLayouts(
            selectedLyrics = selectedLyrics,
            extraBold = extraBold,
            color = INK,
            quoteW = quoteW,
            canvasWidth = canvasWidth,
            s = s,
            maxQuoteHeight = maxQuoteH,
        )
        val quoteBlockH = quoteLayouts.sumOf { it.height } + lineGap * (quoteLayouts.size - 1).coerceAtLeast(0)

        var contentH = headerH + gapHeaderToDivider + gapDividerToQuote + quoteBlockH
        if (showLogo) contentH += gapQuoteToDivider + dividerToFooter + footerH
        val minCardH = if (showLogo) 760f * s else 620f * s
        val cardH = (contentH + cardPad * 2f).coerceIn(minCardH, 1480f * s)
        val cardTop = (totalH - cardH) / 2f
        val cardBottom = cardTop + cardH
        val cardRight = cardLeft + cardW

        drawGlassCard(canvas, cardLeft, cardTop, cardRight, cardBottom, 52f * s, s)

        val x = cardLeft + cardPad
        var y = cardTop + cardPad

        drawCover(context, canvas, cover, x, y + (headerH - thumbSize) / 2f, thumbSize, 22f * s, s)
        val textStartY = y + (headerH - headerTextH) / 2f
        drawLayout(canvas, headerTitle, x + thumbSize + headerGap, textStartY)
        if (headerArtist != null) {
            drawLayout(canvas, headerArtist, x + thumbSize + headerGap, textStartY + headerTitle.height + 8f * s)
        }

        y += headerH + gapHeaderToDivider
        drawDivider(canvas, x, cardRight - cardPad, y, s)
        y += gapDividerToQuote

        val quoteTop = y
        val quoteBottom = quoteTop + quoteBlockH
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = vividAccent }
        canvas.drawRoundRect(RectF(x, quoteTop + 4f * s, x + barW, quoteBottom - 4f * s), barW / 2f, barW / 2f, barPaint)

        var lineY = quoteTop
        val quoteX = x + barW + barGap
        quoteLayouts.forEachIndexed { idx, layout ->
            drawLayout(canvas, layout, quoteX, lineY)
            lineY += layout.height
            if (idx < quoteLayouts.lastIndex) lineY += lineGap
        }

        if (showLogo) {
            val footerDividerY = cardBottom - cardPad - footerH - dividerToFooter
            drawDivider(canvas, x, cardRight - cardPad, footerDividerY, s)
            drawFooter(context, canvas, x, cardRight - cardPad, footerDividerY + dividerToFooter, footerH, vividAccent, semiBold, medium, s, rightLabel = "Lyrics")
        }
    }

    private fun drawGlassCard(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        radius: Float,
        s: Float,
    ) {
        val path = smoothRoundedRectPath(left, top, right, bottom, radius)

        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x55000000
            setShadowLayer(42f * s, 0f, 24f * s, 0x99000000.toInt())
        }
        canvas.drawPath(path, shadowPaint)

        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x96120B0B.toInt()
        }
        canvas.drawPath(path, basePaint)

        val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                left, top, right, bottom,
                0x1AFFF0E6, 0x0AFFF0E6,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawPath(path, tintPaint)

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * s
            shader = LinearGradient(
                left, top, left, bottom,
                0x3BFFECE1, 0x1CFFECE1,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawPath(path, strokePaint)
    }

    private fun drawCover(
        context: Context,
        canvas: Canvas,
        cover: Bitmap?,
        left: Float,
        top: Float,
        size: Float,
        radius: Float,
        s: Float,
        drawBorder: Boolean = true,
    ) {
        val path = smoothRoundedRectPath(left, top, left + size, top + size, radius)
        val save = canvas.save()
        canvas.clipPath(path)
        if (cover != null) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(cover, null, RectF(left, top, left + size, top + size), paint)
        } else {
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1A1214.toInt() }
            canvas.drawRect(left, top, left + size, top + size, bg)
            ContextCompat.getDrawable(context, R.drawable.tarane_icon_foreground)?.let { mark ->
                val pad = (size * 0.2f).toInt()
                mark.setBounds(
                    (left + pad).toInt(),
                    (top + pad).toInt(),
                    (left + size - pad).toInt(),
                    (top + size - pad).toInt(),
                )
                mark.draw(canvas)
            }
        }
        canvas.restoreToCount(save)

        if (drawBorder) {
            val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.5f * s
                color = 0x24FFECE1
            }
            canvas.drawPath(path, border)
        }
    }

    private fun drawDivider(canvas: Canvas, left: Float, right: Float, y: Float, s: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x1FFFECF0
            strokeWidth = 1.5f * s
        }
        canvas.drawLine(left, y, right, y, paint)
    }

    private fun drawFooter(
        context: Context,
        canvas: Canvas,
        left: Float,
        right: Float,
        top: Float,
        height: Float,
        vividAccent: Int,
        semiBold: Typeface,
        medium: Typeface,
        s: Float,
        rightLabel: String,
    ) {
        val iconSize = 46f * s
        val iconTop = top + (height - iconSize) / 2f
        val badgePath = smoothRoundedRectPath(left, iconTop, left + iconSize, iconTop + iconSize, 13f * s)
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1A1214.toInt() }
        canvas.drawPath(badgePath, badgePaint)
        val badgeBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f * s
            color = 0x26FFECE1
        }
        canvas.drawPath(badgePath, badgeBorder)

        ContextCompat.getDrawable(context, R.drawable.tarane_icon_foreground)?.let { mark ->
            val pad = (-4f * s).toInt()
            mark.setBounds(
                (left + pad).toInt(),
                (iconTop + pad).toInt(),
                (left + iconSize - pad).toInt(),
                (iconTop + iconSize - pad).toInt(),
            )
            mark.draw(canvas)
        }

        val brandPaint = textPaint(semiBold, 27f * s, withAlpha(INK, 230), -0.02f)
        val brandY = top + height / 2f - (brandPaint.descent() + brandPaint.ascent()) / 2f
        canvas.drawText("Tarane", left + iconSize + 14f * s, brandY, brandPaint)

        val tagPaint = textPaint(medium, 22f * s, withAlpha(INK_DIM, 190), 0f)
        val tagW = tagPaint.measureText(rightLabel)
        val tagY = top + height / 2f - (tagPaint.descent() + tagPaint.ascent()) / 2f
        canvas.drawText(rightLabel, right - tagW, tagY, tagPaint)

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = vividAccent }
        canvas.drawCircle(right - tagW - 14f * s, top + height / 2f, 4.5f * s, dotPaint)
    }

    private fun smoothRoundedRectPath(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        radius: Float,
        smoothing: Float = 0.6f,
    ): Path {
        val w = right - left
        val h = bottom - top
        val half = min(w, h) / 2f
        val r = min(radius, half)
        val p = min(r * (1f + smoothing), half)
        val c = p * (0.5523f + 0.25f * smoothing)
        return Path().apply {
            moveTo(left + p, top)
            lineTo(right - p, top)
            cubicTo(right - p + c, top, right, top + p - c, right, top + p)
            lineTo(right, bottom - p)
            cubicTo(right, bottom - p + c, right - p + c, bottom, right - p, bottom)
            lineTo(left + p, bottom)
            cubicTo(left + p - c, bottom, left, bottom - p + c, left, bottom - p)
            lineTo(left, top + p)
            cubicTo(left, top + p - c, left + p - c, top, left + p, top)
            close()
        }
    }

    private fun fitQuoteLayouts(
        selectedLyrics: List<String>,
        extraBold: Typeface,
        color: Int,
        quoteW: Int,
        canvasWidth: Int,
        s: Float,
        maxQuoteHeight: Float,
    ): Pair<List<StaticLayout>, Float> {
        var fontPx = StoryFormatting.quoteFontPx(selectedLyrics, canvasWidth)
        val minFontPx = 18f * s
        val maxLinesPerLyric = if (selectedLyrics.size > 6) 2 else 3
        var lineGap = (if (selectedLyrics.size > 6) 12f else 18f) * s

        while (true) {
            val paint = textPaint(extraBold, fontPx, color, -0.025f)
            val layouts = selectedLyrics.map {
                staticLayout(it, paint, quoteW, maxLines = maxLinesPerLyric, lineSpacingMult = 1.15f)
            }
            val totalH = layouts.sumOf { it.height } + lineGap * (layouts.size - 1).coerceAtLeast(0)
            if (totalH <= maxQuoteHeight || fontPx <= minFontPx) {
                return layouts to lineGap
            }
            fontPx = (fontPx * 0.88f).coerceAtLeast(minFontPx)
            lineGap = (lineGap * 0.9f).coerceAtLeast(8f * s)
        }
    }

    private fun textPaint(typeface: Typeface, sizePx: Float, color: Int, letterSpacingEm: Float) =
        TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.typeface = typeface
            textSize = sizePx
            this.color = color
            letterSpacing = letterSpacingEm
        }

    private fun staticLayout(
        text: String,
        paint: TextPaint,
        width: Int,
        maxLines: Int,
        lineSpacingMult: Float = 1f,
    ): StaticLayout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(0f, lineSpacingMult)
        .setIncludePad(false)
        .setMaxLines(maxLines)
        .setEllipsize(TextUtils.TruncateAt.END)
        .build()

    private fun drawLayout(canvas: Canvas, layout: StaticLayout, x: Float, y: Float) {
        val save = canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restoreToCount(save)
    }

    private fun loadFont(context: Context, id: Int, fallback: Typeface): Typeface = try {
        ResourcesCompat.getFont(context, id) ?: fallback
    } catch (_: Exception) {
        fallback
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)
}
