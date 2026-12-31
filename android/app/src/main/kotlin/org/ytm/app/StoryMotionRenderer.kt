package org.ytm.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import android.icu.text.BreakIterator as IcuBreakIterator
import java.text.Bidi
import java.text.BreakIterator as JavaBreakIterator
import kotlin.math.roundToInt

/**
 * Reusable offscreen scene for rendering frames of Figma "Instagram story - 3" at any timestamp.
 *
 * Heavy work (scaling cover/vinyl, preparing backdrop, computing StaticLayout + glyph positions)
 * is performed once on creation so per-frame [drawFrame] runs fast for both 60fps preview and
 * 30fps MP4 encoding.
 */
internal class StoryMotionScene private constructor(
    val width: Int,
    val height: Int,
    private val scale: Float,
    private val background: StoryBackground,
    private val backdropBitmap: Bitmap,
    private val coverBitmap: Bitmap,
    private val vinylBitmap: Bitmap,
    private val brandMarkBitmap: Bitmap?,
    private val brandMarkTop: Float,
    private val titleBlock: AnimatedTextBlock,
    private val artistBlock: AnimatedTextBlock,
) {
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val brandMarkPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val scrimPaint = Paint()
    private val charPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val blurCache = HashMap<Int, BlurMaskFilter>()

    private val groupX = StoryMotionTimeline.GROUP_X * scale
    private val groupY = StoryMotionTimeline.GROUP_Y * scale
    private val groupSize = StoryMotionTimeline.GROUP_SIZE * scale
    private val groupCenterX = groupX + groupSize * 0.5f
    private val groupCenterY = groupY + groupSize * 0.5f

    @Volatile
    private var recycled = false

    @Synchronized
    fun drawFrame(canvas: Canvas, timeMs: Float) {
        if (recycled || backdropBitmap.isRecycled || coverBitmap.isRecycled) return
        val state = StoryMotionTimeline.evaluate(timeMs)

        // 1. Full-bleed backdrop + Figma Rectangle 1 (#2A2A2A) opacity scrim reveal.
        canvas.drawBitmap(backdropBitmap, 0f, 0f, null)
        drawScrim(canvas, state.scrimOpacity)

        // Optional watermark fades in with the backdrop reveal and sits behind the rising cover.
        if (brandMarkBitmap != null && !brandMarkBitmap.isRecycled) {
            val range = StoryMotionTimeline.SCRIM_START_OPACITY - StoryMotionTimeline.SCRIM_END_OPACITY
            val introFraction = ((state.scrimOpacity - StoryMotionTimeline.SCRIM_END_OPACITY) / range).coerceIn(0f, 1f)
            val markAlpha = ((1f - introFraction) * 255f).roundToInt().coerceIn(0, 255)
            if (markAlpha > 0) {
                brandMarkPaint.alpha = markAlpha
                canvas.drawBitmap(brandMarkBitmap, 0f, brandMarkTop, brandMarkPaint)
            }
        }

        // 2. Group 1 (vinyl disc behind album cover), sliding up from bottom then shifting left.
        val groupSave = canvas.save()
        canvas.translate(state.groupTranslateX * scale, state.groupTranslateY * scale)

        if (!vinylBitmap.isRecycled) {
            val vinylSave = canvas.save()
            canvas.translate(state.vinylTranslateX * scale, 0f)
            canvas.rotate(state.vinylRotationDeg, groupCenterX, groupCenterY)
            canvas.drawBitmap(vinylBitmap, groupX, groupY, bitmapPaint)
            canvas.restoreToCount(vinylSave)
        }

        canvas.drawBitmap(coverBitmap, groupX, groupY, bitmapPaint)
        canvas.restoreToCount(groupSave)

        // 3. Title and artist character-stagger reveal animations.
        drawAnimatedText(
            canvas = canvas,
            block = titleBlock,
            timeMs = timeMs,
            startMs = StoryMotionTimeline.TITLE_START_MS,
            presetDurationMs = StoryMotionTimeline.TITLE_DURATION_MS,
        )
        drawAnimatedText(
            canvas = canvas,
            block = artistBlock,
            timeMs = timeMs,
            startMs = StoryMotionTimeline.ARTIST_START_MS,
            presetDurationMs = StoryMotionTimeline.ARTIST_DURATION_MS,
        )
    }

    private fun drawScrim(canvas: Canvas, scrimOpacity: Float) {
        if (background == StoryBackground.COVER) {
            val alphaInt = (scrimOpacity * 255f).roundToInt().coerceIn(0, 255)
            if (alphaInt > 0) {
                scrimPaint.color = (alphaInt shl 24) or (StoryMotionTimeline.SCRIM_COLOR and 0x00FFFFFF)
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
            }
        } else {
            // Non-cover styles already carry dark palettes/scrims; keep the intro reveal without greying rest state.
            val range = StoryMotionTimeline.SCRIM_START_OPACITY - StoryMotionTimeline.SCRIM_END_OPACITY
            val introFraction = ((scrimOpacity - StoryMotionTimeline.SCRIM_END_OPACITY) / range).coerceIn(0f, 1f)
            val alphaInt = (introFraction * StoryMotionTimeline.SCRIM_START_OPACITY * 255f).roundToInt().coerceIn(0, 255)
            if (alphaInt > 0) {
                scrimPaint.color = (alphaInt shl 24) or 0x0B0707
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
            }
        }
    }

    private fun drawAnimatedText(
        canvas: Canvas,
        block: AnimatedTextBlock,
        timeMs: Float,
        startMs: Float,
        presetDurationMs: Float,
    ) {
        if (block.glyphs.isEmpty() || timeMs < startMs) return

        // Fast path: once the entire text reveal finishes, draw the precomputed layout statically.
        if (timeMs >= startMs + presetDurationMs) {
            val save = canvas.save()
            canvas.translate(block.x, block.y)
            block.layout.draw(canvas)
            canvas.restoreToCount(save)
            return
        }

        val total = block.glyphs.size
        charPaint.typeface = block.paint.typeface
        charPaint.textSize = block.paint.textSize
        charPaint.letterSpacing = block.paint.letterSpacing
        val baseRgb = block.paint.color and 0x00FFFFFF

        for (i in 0 until total) {
            val glyph = block.glyphs[i]
            val cState = StoryMotionTimeline.evaluateCharacter(
                timeMs = timeMs,
                charIndex = i,
                totalChars = total,
                startMs = startMs,
                presetDurationMs = presetDurationMs,
            )
            if (cState.alpha <= 0.004f) continue

            val alphaInt = (cState.alpha * 255f).roundToInt().coerceIn(0, 255)
            charPaint.color = (alphaInt shl 24) or baseRgb

            val blurPx = cState.blurPx * scale
            charPaint.maskFilter = if (blurPx >= 0.75f) {
                val key = (blurPx * 2f).roundToInt().coerceIn(1, 120)
                blurCache.getOrPut(key) {
                    BlurMaskFilter(key / 2f, BlurMaskFilter.Blur.NORMAL)
                }
            } else {
                null
            }

            canvas.drawTextRun(
                glyph.text,
                glyph.start,
                glyph.end,
                glyph.contextStart,
                glyph.contextEnd,
                block.x + glyph.x,
                block.y + glyph.baselineY + cState.offsetYPx * scale,
                glyph.isRtl,
                charPaint,
            )
        }
        charPaint.maskFilter = null
    }

    @Synchronized
    fun recycle() {
        if (recycled) return
        recycled = true
        backdropBitmap.recycle()
        coverBitmap.recycle()
        vinylBitmap.recycle()
        brandMarkBitmap?.recycle()
    }

    companion object {
        fun create(
            context: Context,
            request: StoryRequest,
            cover: Bitmap?,
            background: StoryBackground = StoryBackground.COVER,
            customBackground: Bitmap? = null,
            showLogo: Boolean = false,
            width: Int = StoryCardRenderer.WIDTH,
            height: Int = StoryCardRenderer.HEIGHT,
        ): StoryMotionScene {
            val s = width / StoryMotionTimeline.CANVAS_WIDTH
            val groupSizePx = (StoryMotionTimeline.GROUP_SIZE * s).roundToInt().coerceAtLeast(1)

            var backdrop: Bitmap? = null
            var coverBmp: Bitmap? = null
            var vinylBmp: Bitmap? = null
            var brandMarkBmp: Bitmap? = null
            try {
                backdrop = buildBackdrop(width, height, cover, background, customBackground)
                coverBmp = buildCover(context, cover, groupSizePx)
                vinylBmp = buildVinyl(groupSizePx)
                val brandMarkTop = 1750f * s
                if (showLogo) {
                    brandMarkBmp = buildVinylBrandMark(context, width, s)
                }

                val displayFont = loadDisplayFont(context)
                val titleText = request.title.ifBlank { "Untitled" }
                val artistText = request.artist.trim()

                val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    typeface = displayFont
                    textSize = StoryMotionTimeline.TITLE_FONT_PX * s
                    color = Color.WHITE
                }
                val titleBlock = buildTextBlock(
                    text = titleText,
                    paint = titlePaint,
                    x = StoryMotionTimeline.TITLE_X * s,
                    y = StoryMotionTimeline.TITLE_Y * s,
                    maxWidth = (StoryMotionTimeline.TITLE_WIDTH * s).roundToInt().coerceAtLeast(1),
                    maxLines = 3,
                )

                val artistY = StoryMotionTimeline.artistTop(titleBlock.y + titleBlock.layout.height, s)
                val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    typeface = displayFont
                    textSize = StoryMotionTimeline.ARTIST_FONT_PX * s
                    color = StoryMotionTimeline.ARTIST_COLOR
                }
                val artistBlock = buildTextBlock(
                    text = artistText,
                    paint = artistPaint,
                    x = StoryMotionTimeline.ARTIST_X * s,
                    y = artistY,
                    maxWidth = (StoryMotionTimeline.ARTIST_WIDTH * s).roundToInt().coerceAtLeast(1),
                    maxLines = 2,
                )

                return StoryMotionScene(
                    width = width,
                    height = height,
                    scale = s,
                    background = background,
                    backdropBitmap = backdrop,
                    coverBitmap = coverBmp,
                    vinylBitmap = vinylBmp,
                    brandMarkBitmap = brandMarkBmp,
                    brandMarkTop = brandMarkTop,
                    titleBlock = titleBlock,
                    artistBlock = artistBlock,
                )
            } catch (t: Throwable) {
                brandMarkBmp?.recycle()
                vinylBmp?.recycle()
                coverBmp?.recycle()
                backdrop?.recycle()
                throw t
            }
        }

        private fun buildBackdrop(
            width: Int,
            height: Int,
            cover: Bitmap?,
            background: StoryBackground,
            customBackground: Bitmap?,
        ): Bitmap {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            // Cover backdrop renders at full opacity here; Figma's animated Rectangle 1 scrim dims it per-frame.
            val coverAlpha = if (background == StoryBackground.COVER) 255 else StoryMotionTimeline.BACKDROP_COVER_ALPHA
            StoryCardRenderer.drawStoryBackground(canvas, width.toFloat(), height.toFloat(), background, cover, customBackground, coverAlpha)
            return bitmap
        }

        private fun buildVinylBrandMark(context: Context, width: Int, s: Float): Bitmap {
            val bandH = (56f * s).roundToInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(width, bandH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val left = StoryMotionTimeline.TITLE_X * s
            val iconSize = 40f * s
            val top = 6f * s
            val radius = iconSize * 0.5f
            val tint = 0xCCFFFFFF.toInt()
            val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint }
            canvas.drawCircle(left + radius, top + radius, radius, circlePaint)

            ContextCompat.getDrawable(context, R.drawable.tarane_icon_monochrome)?.mutate()?.let { mark ->
                mark.setTint(0xFF141016.toInt())
                val pad = (-4f * s).roundToInt()
                mark.setBounds(
                    (left + pad).roundToInt(),
                    (top + pad).roundToInt(),
                    (left + iconSize - pad).roundToInt(),
                    (top + iconSize - pad).roundToInt(),
                )
                mark.draw(canvas)
            }

            val semiBold = try {
                ResourcesCompat.getFont(context, R.font.inter_semibold) ?: Typeface.DEFAULT_BOLD
            } catch (_: Exception) {
                Typeface.DEFAULT_BOLD
            }
            val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                typeface = semiBold
                textSize = 30f * s
                color = tint
                letterSpacing = -0.02f
            }
            val baseline = top + radius - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText("Tarane", left + iconSize + 12f * s, baseline, textPaint)
            return bitmap
        }

        private fun buildCover(context: Context, cover: Bitmap?, sizePx: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            if (cover != null && !cover.isRecycled) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(cover, null, RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), paint)
            } else {
                canvas.drawColor(0xFF1A1214.toInt())
                ContextCompat.getDrawable(context, R.drawable.tarane_icon_foreground)?.let { mark ->
                    val pad = (sizePx * 0.2f).roundToInt()
                    mark.setBounds(pad, pad, sizePx - pad, sizePx - pad)
                    mark.draw(canvas)
                }
            }
            return bitmap
        }

        /**
         * Procedurally renders a vinyl LP record onto a transparent square [Bitmap] so the app
         * requires no external raster asset and scales cleanly across preview and export resolutions.
         */
        private fun buildVinyl(sizePx: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val cx = sizePx * 0.5f
            val cy = sizePx * 0.5f
            val outerR = sizePx * 0.492f
            val grooveOuterR = outerR * 0.955f
            val grooveInnerR = outerR * 0.415f
            val labelR = outerR * 0.325f
            val holeR = outerR * 0.042f

            // 1. Base vinyl disc with subtle rim bevel.
            val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx, cy, outerR,
                    intArrayOf(0xFF0A0A0D.toInt(), 0xFF121216.toInt(), 0xFF0A0A0D.toInt(), 0xFF23232A.toInt(), 0xFF09090B.toInt()),
                    floatArrayOf(0f, 0.42f, 0.94f, 0.985f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawCircle(cx, cy, outerR, bodyPaint)

            // 2. Grooved area specular light sweep (diagonal studio reflection).
            val grooveRing = Path().apply {
                fillType = Path.FillType.EVEN_ODD
                addCircle(cx, cy, grooveOuterR, Path.Direction.CW)
                addCircle(cx, cy, grooveInnerR, Path.Direction.CCW)
            }
            val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = SweepGradient(
                    cx, cy,
                    intArrayOf(
                        0x00000000,
                        0x38A7C4DC,
                        0x10FFFFFF,
                        0x00000000,
                        0x00000000,
                        0x30C8D6E2,
                        0x0CFFFFFF,
                        0x00000000,
                    ),
                    floatArrayOf(0.0f, 0.11f, 0.17f, 0.28f, 0.50f, 0.61f, 0.68f, 0.80f),
                )
            }
            canvas.save()
            canvas.rotate(-28f, cx, cy)
            canvas.drawPath(grooveRing, sheenPaint)
            canvas.restore()

            // 3. Concentric micro-grooves and LP track-separator bands.
            val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (sizePx / 640f).coerceAtLeast(0.75f)
            }
            val grooveCount = 46
            for (i in 0..grooveCount) {
                val frac = i / grooveCount.toFloat()
                val r = grooveInnerR + (grooveOuterR - grooveInnerR) * frac
                val isTrackGap = i == 14 || i == 29
                groovePaint.color = when {
                    isTrackGap -> 0x45000000
                    i % 3 == 0 -> 0x1EFFFFFF
                    else -> 0x14000000
                }
                groovePaint.strokeWidth = if (isTrackGap) (sizePx / 240f).coerceAtLeast(1.5f) else (sizePx / 640f).coerceAtLeast(0.75f)
                canvas.drawCircle(cx, cy, r, groovePaint)
            }

            // Outer rim specular hairline + glossy dead-wax boundary ring.
            val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (sizePx / 320f).coerceAtLeast(1f)
                color = 0x2CFFFFFF
            }
            canvas.drawCircle(cx, cy, outerR * 0.985f, rimPaint)
            rimPaint.color = 0x22FFFFFF
            canvas.drawCircle(cx, cy, grooveInnerR, rimPaint)

            // 4. Warm classic center record label with embossed rings & subtle registration arc.
            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx - labelR * 0.22f, cy - labelR * 0.22f, labelR * 1.3f,
                    intArrayOf(0xFFFFD36B.toInt(), 0xFFF7AE33.toInt(), 0xFFD9851A.toInt()),
                    floatArrayOf(0f, 0.65f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawCircle(cx, cy, labelR, labelPaint)

            val labelDetailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (sizePx / 400f).coerceAtLeast(0.9f)
                color = 0x337A4300
            }
            canvas.drawCircle(cx, cy, labelR * 0.88f, labelDetailPaint)
            canvas.drawCircle(cx, cy, labelR * 0.56f, labelDetailPaint)
            val arcRect = RectF(cx - labelR * 0.72f, cy - labelR * 0.72f, cx + labelR * 0.72f, cy + labelR * 0.72f)
            labelDetailPaint.strokeWidth = (sizePx / 220f).coerceAtLeast(1.4f)
            labelDetailPaint.strokeCap = Paint.Cap.ROUND
            labelDetailPaint.color = 0x557A4300
            canvas.drawArc(arcRect, -50f, 75f, false, labelDetailPaint)
            canvas.drawArc(arcRect, 130f, 35f, false, labelDetailPaint)

            // 5. Punched transparent center spindle hole + crisp inner bevel.
            val holeClearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            }
            canvas.drawCircle(cx, cy, holeR, holeClearPaint)

            val holeRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (sizePx / 320f).coerceAtLeast(1f)
                color = 0x77000000
            }
            canvas.drawCircle(cx, cy, holeR, holeRimPaint)

            return bitmap
        }

        private fun loadDisplayFont(context: Context): Typeface = try {
            ResourcesCompat.getFont(context, R.font.gasoek_one_regular)
                ?: ResourcesCompat.getFont(context, R.font.inter_extrabold)
                ?: Typeface.DEFAULT_BOLD
        } catch (_: Exception) {
            Typeface.DEFAULT_BOLD
        }

        private fun buildTextBlock(
            text: String,
            paint: TextPaint,
            x: Float,
            y: Float,
            maxWidth: Int,
            maxLines: Int,
        ): AnimatedTextBlock {
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setMaxLines(maxLines)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()

            if (text.isEmpty()) {
                return AnimatedTextBlock(x, y, paint, layout, emptyList())
            }

            val glyphs = ArrayList<GlyphPlacement>(text.length)
            for (line in 0 until layout.lineCount) {
                val lineStart = layout.getLineStart(line)
                val lineEnd = layout.getLineEnd(line)
                val ellipsisCount = layout.getEllipsisCount(line)
                val visibleEnd = if (ellipsisCount > 0) {
                    (lineStart + layout.getEllipsisStart(line)).coerceAtMost(lineEnd)
                } else {
                    layout.getLineVisibleEnd(line)
                }
                val baseline = layout.getLineBaseline(line).toFloat()
                val rawLine = text.substring(lineStart, visibleEnd).trimEnd('\n', '\r')
                val displayLine = if (ellipsisCount > 0) "$rawLine…" else rawLine
                if (displayLine.isEmpty()) continue

                val paragraphRtl = layout.getParagraphDirection(line) == Layout.DIR_RIGHT_TO_LEFT
                val lineLeft = layout.getLineLeft(line)
                glyphs.addAll(
                    layoutLineRuns(
                        displayLine = displayLine,
                        paragraphRtl = paragraphRtl,
                        lineLeft = lineLeft,
                        baselineY = baseline,
                    ) { runStart, runEnd, isRtl, offset ->
                        paint.getRunAdvance(displayLine, runStart, runEnd, runStart, runEnd, isRtl, offset)
                    },
                )
            }

            return AnimatedTextBlock(x, y, paint, layout, glyphs)
        }

        internal fun layoutLineRuns(
            displayLine: String,
            paragraphRtl: Boolean,
            lineLeft: Float,
            baselineY: Float,
            measureAdvance: (runStart: Int, runEnd: Int, isRtl: Boolean, offset: Int) -> Float,
        ): List<GlyphPlacement> {
            if (displayLine.isEmpty()) return emptyList()

            val baseDir = if (paragraphRtl) Bidi.DIRECTION_RIGHT_TO_LEFT else Bidi.DIRECTION_LEFT_TO_RIGHT
            val bidi = Bidi(displayLine, baseDir)
            val runCount = bidi.runCount.coerceAtLeast(1)

            class RunSpan(
                val start: Int,
                val end: Int,
                val level: Byte,
                val isRtl: Boolean,
                val width: Float,
                var left: Float = 0f,
            )

            val logicalRuns = Array(runCount) { index ->
                val start = bidi.getRunStart(index)
                val end = bidi.getRunLimit(index)
                val level = bidi.getRunLevel(index)
                val isRtl = (level and 1) == 1
                val width = measureAdvance(start, end, isRtl, end)
                RunSpan(start, end, level.toByte(), isRtl, width)
            }

            val levels = ByteArray(runCount) { logicalRuns[it].level }
            val visualRuns = logicalRuns.copyOf()
            if (runCount > 1) {
                Bidi.reorderVisually(levels, 0, visualRuns, 0, runCount)
            }

            var cursorX = lineLeft
            for (run in visualRuns) {
                run.left = cursorX
                cursorX += run.width
            }

            val clusterBounds = graphemeBoundaries(displayLine)

            val result = ArrayList<GlyphPlacement>(displayLine.length)
            for (run in logicalRuns) {
                if (run.start >= run.end) continue
                for (i in 0 until clusterBounds.size - 1) {
                    val segStart = clusterBounds[i].coerceAtLeast(run.start)
                    val segEnd = clusterBounds[i + 1].coerceAtMost(run.end)
                    if (segStart >= segEnd) continue

                    val segX = if (run.isRtl) {
                        val advEnd = measureAdvance(run.start, run.end, true, segEnd)
                        run.left + (run.width - advEnd)
                    } else {
                        val advStart = measureAdvance(run.start, run.end, false, segStart)
                        run.left + advStart
                    }

                    result.add(
                        GlyphPlacement(
                            text = displayLine,
                            start = segStart,
                            end = segEnd,
                            contextStart = run.start,
                            contextEnd = run.end,
                            isRtl = run.isRtl,
                            x = segX,
                            baselineY = baselineY,
                        ),
                    )
                }
            }
            return result
        }

        /**
         * Splits [text] into extended grapheme cluster boundaries using ICU BreakIterator (API 24+)
         * so ZWJ emoji sequences stay intact, falling back to java.text.BreakIterator only in JVM
         * host tests where android.icu is stubbed.
         */
        private fun graphemeBoundaries(text: String): List<Int> {
            val bounds = ArrayList<Int>(text.length + 1)
            val usedIcu = try {
                val iterator = IcuBreakIterator.getCharacterInstance()
                iterator.setText(text)
                var boundary = iterator.first()
                while (boundary != IcuBreakIterator.DONE) {
                    bounds.add(boundary)
                    boundary = iterator.next()
                }
                true
            } catch (_: RuntimeException) {
                bounds.clear()
                false
            }
            if (!usedIcu) {
                val iterator = JavaBreakIterator.getCharacterInstance()
                iterator.setText(text)
                var boundary = iterator.first()
                while (boundary != JavaBreakIterator.DONE) {
                    bounds.add(boundary)
                    boundary = iterator.next()
                }
            }
            return bounds
        }
    }
}

internal data class GlyphPlacement(
    val text: String,
    val start: Int,
    val end: Int,
    val contextStart: Int,
    val contextEnd: Int,
    val isRtl: Boolean,
    val x: Float,
    val baselineY: Float,
)

private data class AnimatedTextBlock(
    val x: Float,
    val y: Float,
    val paint: TextPaint,
    val layout: StaticLayout,
    val glyphs: List<GlyphPlacement>,
)
