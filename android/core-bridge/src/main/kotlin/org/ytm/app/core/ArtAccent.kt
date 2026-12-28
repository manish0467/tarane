package org.ytm.app.core

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The accent colour of an album cover, picked the way the desktop does it
 * (crates/ytm-desktop/src/art.rs `analyse`, `lift` and `readable`).
 *
 * Vividness only counts where colour is actually visible, the pick is the strongest hue
 * sector of every scoring pixel rather than one pixel, and a greyscale cover keeps a
 * neutral accent instead of inventing a hue.
 */
object ArtAccent {
    /** Covers are analysed at this size, like the desktop. */
    const val SIZE = 64

    /** The desktop's default accent until a cover provides one (YouTube Music red, slightly warm). */
    const val DEFAULT = 0xFFFF3048.toInt()

    private const val VIVID_SCORE = 0.05f
    private const val VIVID_SHARE = 0.015f
    private const val HUE_BINS = 12
    private const val ACCENT_LUMA = 90f
    private const val GREYSCALE = 0.05f

    /** The accent as an ARGB int, readable on dark surfaces. */
    fun of(bitmap: Bitmap): Int {
        val cropped = if (bitmap.width == SIZE && bitmap.height == SIZE) bitmap else squareCrop(bitmap)
        val small = if (cropped.width == SIZE && cropped.height == SIZE) cropped
        else Bitmap.createScaledBitmap(cropped, SIZE, SIZE, true)
        val pixels = IntArray(SIZE * SIZE)
        try {
            small.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        } finally {
            if (small !== cropped && small !== bitmap) small.recycle()
            if (cropped !== bitmap) cropped.recycle()
        }
        return readable(analyse(pixels))
    }

    /**
     * Four colours for Now Playing's mesh backdrop: the means of the cover's quadrants
     * (top-left, top-right, bottom-left, bottom-right), lifted so they glow on a dark
     * page without inventing brightness a near-black sleeve doesn't have.
     */
    fun mesh(bitmap: Bitmap): IntArray {
        val cropped = squareCrop(bitmap)
        val small = if (cropped.width == SIZE && cropped.height == SIZE) cropped
        else Bitmap.createScaledBitmap(cropped, SIZE, SIZE, true)
        val pixels = IntArray(SIZE * SIZE)
        try {
            small.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        } finally {
            if (small !== cropped && small !== bitmap) small.recycle()
            if (cropped !== bitmap) cropped.recycle()
        }
        val half = SIZE / 2
        return IntArray(4) { q ->
            val x0 = (q % 2) * half
            val y0 = (q / 2) * half
            val sum = FloatArray(3)
            for (y in y0 until y0 + half) for (x in x0 until x0 + half) {
                val p = pixels[y * SIZE + x]
                sum[0] += (p shr 16 and 0xFF); sum[1] += (p shr 8 and 0xFF); sum[2] += (p and 0xFF)
            }
            val n = (half * half).toFloat()
            lift(floatArrayOf(sum[0] / n, sum[1] / n, sum[2] / n), 2.2f)
        }
    }

    /** The middle square, as the sleeve shows it (video thumbnails are often letterboxed 4:3). */
    private fun squareCrop(bitmap: Bitmap): Bitmap {
        val side = min(bitmap.width, bitmap.height)
        if (bitmap.width == bitmap.height) return bitmap
        return Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
    }

    internal fun analyse(pixels: IntArray): Int {
        val sum = FloatArray(3)
        val n = pixels.size.toFloat()
        var chroma = 0f
        var bucketN = 0f
        // Score-weighted RGB, the weight and the count, per hue sector.
        val bins = Array(HUE_BINS) { FloatArray(5) }
        for (p in pixels) {
            val rgb = floatArrayOf((p shr 16 and 0xFF) / 255f, (p shr 8 and 0xFF) / 255f, (p and 0xFF) / 255f)
            for (c in 0..2) sum[c] += rgb[c]
            val hi = max(rgb[0], max(rgb[1], rgb[2]))
            val lo = min(rgb[0], min(rgb[1], rgb[2]))
            chroma += hi - lo
            // Only colour bright enough to be seen at a glance.
            if (hi <= 0.45f) continue
            val sat = (hi - lo) / hi
            val score = sat * sat * (1f - abs(hi - 0.75f)) * smoothstep(0.45f, 0.6f, hi)
            if (score > VIVID_SCORE) {
                val bin = bins[hueBin(rgb, hi, lo)]
                for (c in 0..2) bin[c] += rgb[c] * score
                bin[3] += score
                bin[4] += 1f
                bucketN += 1f
            }
        }
        val mean = FloatArray(3) { sum[it] / n }
        val raw = (chroma / n + bucketN / n * 0.35f).coerceIn(0f, 1f)
        val colour = smoothstep(GREYSCALE, 0.26f, raw)
        val luma = 0.299f * mean[0] + 0.587f * mean[1] + 0.114f * mean[2]
        val neutral = if (luma > 0.6f) 140f else 210f

        fun group(i: Int): FloatArray {
            val g = FloatArray(5)
            for (d in intArrayOf(HUE_BINS - 1, 0, 1)) {
                val bin = bins[(i + d) % HUE_BINS]
                for (c in 0..4) g[c] += bin[c]
            }
            return g
        }
        // A hue with its neighbours, but only where the middle bin is a real part of the window.
        val vivid = (0 until HUE_BINS)
            .filter { bins[it][3] * 4f >= group(it)[3] }
            .map(::group)
            .filter { it[4] / n >= VIVID_SHARE }
            .maxByOrNull { it[3] }
        return when {
            vivid != null -> lift(floatArrayOf(vivid[0] / vivid[3] * 255f, vivid[1] / vivid[3] * 255f, vivid[2] / vivid[3] * 255f), 3.5f)
            colour <= 0f -> grey(neutral)
            else -> {
                // Colourful overall but nothing bright and vivid: the mean, lifted gently,
                // fading toward the neutral accent as the colour drains.
                val c = lift(floatArrayOf(mean[0] * 255f, mean[1] * 255f, mean[2] * 255f), 3f)
                val keep = min(colour * 2f, 1f)
                if (keep >= 1f) c
                else {
                    fun fade(v: Int) = (neutral + (v - neutral) * keep).toInt()
                    rgb(fade(c shr 16 and 0xFF), fade(c shr 8 and 0xFF), fade(c and 0xFF))
                }
            }
        }
    }

    private fun hueBin(rgb: FloatArray, hi: Float, lo: Float): Int {
        val d = hi - lo
        val h = when (hi) {
            rgb[0] -> ((rgb[1] - rgb[2]) / d).mod(6f)
            rgb[1] -> (rgb[2] - rgb[0]) / d + 2f
            else -> (rgb[0] - rgb[1]) / d + 4f
        }
        return min((h / 6f * HUE_BINS).toInt(), HUE_BINS - 1)
    }

    /** Raise brightness so the colour reads on a dark UI, but no further than [cap]. */
    private fun lift(c: FloatArray, cap: Float): Int {
        val hi = max(max(c[0], c[1]), max(c[2], 1f))
        val k = (220f / hi).coerceIn(1f, cap)
        return rgb(min(c[0] * k, 255f).toInt(), min(c[1] * k, 255f).toInt(), min(c[2] * k, 255f).toInt())
    }

    /** Washed toward white until it reaches [ACCENT_LUMA], so even pure blue reads on dark surfaces. */
    private fun readable(color: Int): Int {
        val c = floatArrayOf((color shr 16 and 0xFF).toFloat(), (color shr 8 and 0xFF).toFloat(), (color and 0xFF).toFloat())
        val l = 0.299f * c[0] + 0.587f * c[1] + 0.114f * c[2]
        val t = ((ACCENT_LUMA - l) / (255f - l)).coerceIn(0f, 1f)
        return rgb((c[0] + (255f - c[0]) * t).toInt(), (c[1] + (255f - c[1]) * t).toInt(), (c[2] + (255f - c[2]) * t).toInt())
    }

    /** The accent darkened until it reads on light surfaces (about 4.5:1 on near-white). */
    fun forLight(color: Int): Int {
        var r = (color shr 16 and 0xFF).toFloat()
        var g = (color shr 8 and 0xFF).toFloat()
        var b = (color and 0xFF).toFloat()
        val l = 0.299f * r + 0.587f * g + 0.114f * b
        if (l > 105f) {
            val k = 105f / l
            r *= k; g *= k; b *= k
        }
        return rgb(r.toInt(), g.toInt(), b.toInt())
    }

    private fun smoothstep(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun grey(v: Float) = rgb(v.toInt(), v.toInt(), v.toInt())
    private fun rgb(r: Int, g: Int, b: Int) =
        (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
}
