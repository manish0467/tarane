package org.ytm.app.playback

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-Android CPU widget artwork composer inspired by BitChord's progressive-blur art cards and
 * Spotishit's adaptive color contrast engine.
 *
 * Because Android [android.widget.RemoteViews] cannot run live GPU shaders or Compose `RenderEffect`,
 * each widget's backdrop (edge-to-edge poster with progressive bottom blur, liquid-blurred glass
 * capsule, circular vinyl disc, and dreamy blurred lyrics card) is baked cleanly on CPU once per
 * track and cached in memory so Play/Pause and live lyric ticks are instantaneous.
 */
internal object WidgetArtRenderer {

    private val cache = object : LruCache<String, Bitmap>(16) {
        override fun entryRemoved(evicted: Boolean, key: String?, oldValue: Bitmap?, newValue: Bitmap?) {
            // Let GC reclaim evicted bitmaps safely; RemoteViews may still hold a parcelled reference.
        }
    }

    fun clear() {
        cache.evictAll()
    }

    /**
     * Renders an edge-to-edge album artwork poster with a multi-pass progressive blur dissolving
     * smoothly across the bottom band so floating title and glass transport controls read cleanly.
     */
    fun renderPoster(
        cover: Bitmap?,
        widthPx: Int,
        heightPx: Int,
        bandPx: Int,
        cornerRadiusPx: Float,
        cacheKey: String?,
        accentArgb: Int? = null,
    ): Bitmap {
        val w = widthPx.coerceIn(120, 720)
        val h = heightPx.coerceIn(120, 720)
        val key = cacheKey?.let { "poster|$it|${w}x$h|$bandPx" }
        key?.let { cache.get(it) }?.takeIf { !it.isRecycled }?.let { return it }

        val composed = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(composed)
        if (cover != null && !cover.isRecycled) {
            canvas.drawCenterCropped(cover, w, h)
        } else {
            canvas.drawRichPlaceholder(w, h, accentArgb)
        }

        // Progressive bottom blur (2.2x taller than transport band so the onset stays seamless)
        val blurRegion = (bandPx * 2.2f).roundToInt().coerceIn(24, h)
        drawProgressiveBottomBlur(canvas, composed, w, h, blurRegion)

        // Soft bottom gradient scrim for crisp white typography over bright album sleeves
        val scrimTop = (h - blurRegion * 1.08f).coerceAtLeast(0f)
        val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, scrimTop, 0f, h.toFloat(),
                intArrayOf(0x00000000, 0x38000000, 0x99000000.toInt(), 0xCC0A0A0E.toInt()),
                floatArrayOf(0f, 0.35f, 0.72f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, scrimTop, w.toFloat(), h.toFloat(), scrimPaint)

        // Subtle glass inner hairline around the poster edge
        val rounded = applyRoundedMask(composed, cornerRadiusPx, 255)
        composed.recycle()
        drawSubtleGlassBorder(rounded, cornerRadiusPx, 0x2EFFFFFF)

        if (key != null) cache.put(key, rounded)
        return rounded
    }

    /**
     * Renders a sleek translucent full-pill capsule whose body is the album cover blurred into
     * liquid ambient colour, letting a hint of home-screen wallpaper show through.
     */
    fun renderGlassCapsule(
        cover: Bitmap?,
        widthPx: Int,
        heightPx: Int,
        cacheKey: String?,
        accentArgb: Int? = null,
    ): Bitmap {
        val w = widthPx.coerceIn(200, 900)
        val h = heightPx.coerceIn(80, 260)
        val key = cacheKey?.let { "capsule|$it|${w}x$h" }
        key?.let { cache.get(it) }?.takeIf { !it.isRecycled }?.let { return it }

        val composed = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(composed)
        if (cover != null && !cover.isRecycled) {
            drawHeavyBlurredBackdrop(canvas, cover, w, h, blurFraction = 0.20f)
        } else {
            canvas.drawRichPlaceholder(w, h, accentArgb)
        }

        // Smooth dark readability veil so white title & controls stay legible on bright covers
        val veil = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                0x520B0B10, 0x8208080D.toInt(), Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), veil)

        val radius = h / 2f
        val rounded = applyRoundedMask(composed, radius, 226)
        composed.recycle()
        drawSubtleGlassBorder(rounded, radius, 0x38FFFFFF)

        if (key != null) cache.put(key, rounded)
        return rounded
    }

    /**
     * Renders a circular vinyl-style artwork disc with a subtle glass rim for the Glass Capsule widget.
     */
    fun renderCircleDisc(cover: Bitmap?, sizePx: Int, cacheKey: String?): Bitmap? {
        if (cover == null || cover.isRecycled) return null
        val size = sizePx.coerceIn(48, 220)
        val key = cacheKey?.let { "disc|$it|$size" }
        key?.let { cache.get(it) }?.takeIf { !it.isRecycled }?.let { return it }

        val square = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(square).drawCenterCropped(cover, size, size)
        val round = applyRoundedMask(square, size / 2f, 255)
        square.recycle()

        // Crisp subtle rim highlight
        val rimCanvas = Canvas(round)
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1.5f, size * 0.025f)
            color = 0x4DFFFFFF
        }
        rimCanvas.drawCircle(size / 2f, size / 2f, size / 2f - rimPaint.strokeWidth / 2f, rimPaint)

        if (key != null) cache.put(key, round)
        return round
    }

    /**
     * Renders a deep, dreamy heavily-blurred album-art glass card with a subtle radial accent glow
     * for the dedicated Live Lyrics home-screen widget.
     */
    fun renderLyricsBackdrop(
        cover: Bitmap?,
        widthPx: Int,
        heightPx: Int,
        cornerRadiusPx: Float,
        cacheKey: String?,
        accentArgb: Int? = null,
    ): Bitmap {
        val w = widthPx.coerceIn(220, 820)
        val h = heightPx.coerceIn(140, 560)
        val key = cacheKey?.let { "lyrics|$it|${w}x$h" }
        key?.let { cache.get(it) }?.takeIf { !it.isRecycled }?.let { return it }

        val composed = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(composed)
        if (cover != null && !cover.isRecycled) {
            drawHeavyBlurredBackdrop(canvas, cover, w, h, blurFraction = 0.24f)
        } else {
            canvas.drawRichPlaceholder(w, h, accentArgb)
        }

        // Deep dark frosted veil so 3-line lyrics maintain >= 7:1 contrast
        val darkWash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                0xA609090F.toInt(), 0xCC0D0C14.toInt(), Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), darkWash)

        // Soft corner accent bloom
        val glowColor = vividAccent(accentArgb)
        val glowAlpha = (0x33 shl 24) or (glowColor and 0x00FFFFFF)
        val bloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.18f, h * 0.16f, max(w, h) * 0.72f,
                intArrayOf(glowAlpha, 0x00000000),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bloomPaint)

        val rounded = applyRoundedMask(composed, cornerRadiusPx, 238)
        composed.recycle()
        drawSubtleGlassBorder(rounded, cornerRadiusPx, 0x33FFFFFF)

        if (key != null) cache.put(key, rounded)
        return rounded
    }

    /** Produces a vibrant saturated version of [accentArgb] (or Tarane coral if dull/null). */
    internal fun vividAccent(accentArgb: Int?): Int {
        val fallback = 0xFFE54D66.toInt()
        if (accentArgb == null) return fallback
        val r = ((accentArgb ushr 16) and 0xFF) / 255f
        val g = ((accentArgb ushr 8) and 0xFF) / 255f
        val b = (accentArgb and 0xFF) / 255f
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val sat = if (maxC <= 0.001f) 0f else (maxC - minC) / maxC
        if (sat < 0.18f) return fallback
        // Boost brightness slightly for dark glass surfaces
        val boost = if (maxC < 0.65f) 0.75f / maxC.coerceAtLeast(0.15f) else 1f
        val nr = (r * boost * 255f).roundToInt().coerceIn(0, 255)
        val ng = (g * boost * 255f).roundToInt().coerceIn(0, 255)
        val nb = (b * boost * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
    }

    /** Pure fast 2-pass separable box blur on ARGB pixels (unit-testable on JVM). */
    internal fun boxBlurInPlace(pixels: IntArray, scratch: IntArray, width: Int, height: Int, radius: Int) {
        if (radius <= 0 || width <= 1 || height <= 1) return
        val r = radius.coerceAtMost(max(width, height) / 2).coerceAtLeast(1)
        val window = r * 2 + 1
        // Horizontal pass
        for (y in 0 until height) {
            val row = y * width
            var rSum = 0
            var gSum = 0
            var bSum = 0
            for (k in -r..r) {
                val p = pixels[row + k.coerceIn(0, width - 1)]
                rSum += (p ushr 16) and 0xFF
                gSum += (p ushr 8) and 0xFF
                bSum += p and 0xFF
            }
            for (x in 0 until width) {
                scratch[row + x] = (0xFF shl 24) or ((rSum / window) shl 16) or ((gSum / window) shl 8) or (bSum / window)
                val outP = pixels[row + (x - r).coerceAtLeast(0)]
                val inP = pixels[row + (x + r + 1).coerceAtMost(width - 1)]
                rSum += ((inP ushr 16) and 0xFF) - ((outP ushr 16) and 0xFF)
                gSum += ((inP ushr 8) and 0xFF) - ((outP ushr 8) and 0xFF)
                bSum += (inP and 0xFF) - (outP and 0xFF)
            }
        }
        // Vertical pass
        for (x in 0 until width) {
            var rSum = 0
            var gSum = 0
            var bSum = 0
            for (k in -r..r) {
                val p = scratch[k.coerceIn(0, height - 1) * width + x]
                rSum += (p ushr 16) and 0xFF
                gSum += (p ushr 8) and 0xFF
                bSum += p and 0xFF
            }
            for (y in 0 until height) {
                pixels[y * width + x] = (0xFF shl 24) or ((rSum / window) shl 16) or ((gSum / window) shl 8) or (bSum / window)
                val outP = scratch[(y - r).coerceAtLeast(0) * width + x]
                val inP = scratch[(y + r + 1).coerceAtMost(height - 1) * width + x]
                rSum += ((inP ushr 16) and 0xFF) - ((outP ushr 16) and 0xFF)
                gSum += ((inP ushr 8) and 0xFF) - ((outP ushr 8) and 0xFF)
                bSum += (inP and 0xFF) - (outP and 0xFF)
            }
        }
    }

    private fun drawProgressiveBottomBlur(canvas: Canvas, source: Bitmap, w: Int, h: Int, blurRegion: Int) {
        val top = (h - blurRegion).coerceAtLeast(0)
        val regionH = (h - top).coerceAtLeast(4)
        val workW = (w / 4).coerceIn(24, 140)
        val workH = (regionH / 4).coerceIn(12, 120)
        val strip = Bitmap.createBitmap(workW, workH, Bitmap.Config.ARGB_8888)
        Canvas(strip).drawBitmap(
            source,
            Rect(0, top, w, h),
            Rect(0, 0, workW, workH),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        val pixels = IntArray(workW * workH)
        val scratch = IntArray(workW * workH)
        strip.getPixels(pixels, 0, workW, 0, 0, workW, workH)
        // Two passes of separable box blur approximate a smooth Gaussian without blocky artifacts
        val radius = (min(workW, workH) / 5).coerceIn(2, 12)
        boxBlurInPlace(pixels, scratch, workW, workH, radius)
        boxBlurInPlace(pixels, scratch, workW, workH, radius)
        strip.setPixels(pixels, 0, workW, 0, 0, workW, workH)

        // Mask blurred strip with a smooth vertical alpha ramp (0% at top -> 100% at bottom)
        val masked = Bitmap.createBitmap(w, regionH, Bitmap.Config.ARGB_8888)
        val mCanvas = Canvas(masked)
        mCanvas.drawBitmap(strip, Rect(0, 0, workW, workH), Rect(0, 0, w, regionH), Paint(Paint.FILTER_BITMAP_FLAG))
        strip.recycle()
        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            shader = LinearGradient(
                0f, 0f, 0f, regionH.toFloat(),
                intArrayOf(0x00000000, 0x33FFFFFF, 0xCCFFFFFF.toInt(), 0xFFFFFFFF.toInt()),
                floatArrayOf(0f, 0.28f, 0.65f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        mCanvas.drawRect(0f, 0f, w.toFloat(), regionH.toFloat(), maskPaint)
        canvas.drawBitmap(masked, 0f, top.toFloat(), null)
        masked.recycle()
    }

    private fun drawHeavyBlurredBackdrop(canvas: Canvas, cover: Bitmap, w: Int, h: Int, blurFraction: Float) {
        val workW = 56
        val workH = (workW * h / w.coerceAtLeast(1)).coerceIn(14, 72)
        val small = Bitmap.createBitmap(workW, workH, Bitmap.Config.ARGB_8888)
        Canvas(small).drawCenterCropped(cover, workW, workH)
        val pixels = IntArray(workW * workH)
        val scratch = IntArray(workW * workH)
        small.getPixels(pixels, 0, workW, 0, 0, workW, workH)
        val radius = (workW * blurFraction).roundToInt().coerceIn(3, 14)
        boxBlurInPlace(pixels, scratch, workW, workH, radius)
        boxBlurInPlace(pixels, scratch, workW, workH, radius)
        small.setPixels(pixels, 0, workW, 0, 0, workW, workH)
        canvas.drawBitmap(small, Rect(0, 0, workW, workH), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        small.recycle()
    }

    private fun Canvas.drawCenterCropped(src: Bitmap, dstW: Int, dstH: Int) {
        val sw = src.width.coerceAtLeast(1)
        val sh = src.height.coerceAtLeast(1)
        val srcRatio = sw.toFloat() / sh
        val dstRatio = dstW.toFloat() / dstH
        val srcRect = if (srcRatio > dstRatio) {
            val cropW = (sh * dstRatio).roundToInt().coerceIn(1, sw)
            val left = (sw - cropW) / 2
            Rect(left, 0, left + cropW, sh)
        } else {
            val cropH = (sw / dstRatio).roundToInt().coerceIn(1, sh)
            val top = (sh - cropH) / 2
            Rect(0, top, sw, top + cropH)
        }
        drawBitmap(src, srcRect, Rect(0, 0, dstW, dstH), Paint(Paint.FILTER_BITMAP_FLAG))
    }

    private fun Canvas.drawRichPlaceholder(w: Int, h: Int, accentArgb: Int?) {
        val accent = vividAccent(accentArgb)
        val top = mixColor(0xFF1A1622.toInt(), accent, 0.25f)
        val bottom = 0xFF0C0B10.toInt()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        }
        drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    }

    private fun applyRoundedMask(src: Bitmap, radiusPx: Float, alpha: Int): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            this.alpha = alpha.coerceIn(0, 255)
        }
        canvas.drawRoundRect(RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()), radiusPx, radiusPx, paint)
        return out
    }

    private fun drawSubtleGlassBorder(target: Bitmap, radiusPx: Float, strokeArgb: Int) {
        val canvas = Canvas(target)
        val stroke = 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            color = strokeArgb
        }
        val half = stroke / 2f
        canvas.drawRoundRect(
            RectF(half, half, target.width - half, target.height - half),
            radiusPx,
            radiusPx,
            paint,
        )
    }

    internal fun mixColor(a: Int, b: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val keep = 1f - t
        val r = (((a ushr 16) and 0xFF) * keep + ((b ushr 16) and 0xFF) * t).roundToInt()
        val g = (((a ushr 8) and 0xFF) * keep + ((b ushr 8) and 0xFF) * t).roundToInt()
        val bl = ((a and 0xFF) * keep + (b and 0xFF) * t).roundToInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
    }
}
