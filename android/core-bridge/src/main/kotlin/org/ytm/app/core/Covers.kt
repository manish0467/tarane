package org.ytm.app.core

import android.graphics.Bitmap
import coil.size.Size
import coil.transform.Transformation
import uniffi.ytm_ffi.Thumb

/**
 * Cover URLs and cropping, as the desktop does them (crates/ytm-core/src/model.rs `pick`,
 * `sized` and `square_crop_px`). Without them the phone drew the widest thumbnail it was
 * given, which on YouTube Music is often 120 px across (blurry once enlarged), and video
 * thumbnails with their black letterbox bars.
 */
object Covers {
    /** Sizes covers are asked for, so the same image is cached for nearby uses. */
    const val SMALL = 226
    const val LARGE = 544
    const val HUGE = 1080

    /** The smallest thumbnail at least [px] wide (else the largest), asked for at [px]. */
    fun url(thumbs: List<Thumb>, px: Int): String? {
        val thumb = thumbs.filter { it.width.toInt() >= px }.minByOrNull { it.width }
            ?: thumbs.maxByOrNull { it.width } ?: return null
        return sized(thumb.url, px)
    }

    /**
     * Asks Google's image CDN for a [px] square (`=w…-h…` / `=s…` suffixes). A thumbnail
     * that asked to be cropped to fill (`-p`, `-c`, as artist photos do) keeps asking,
     * or it comes back in its own shape and is drawn stretched into the square.
     */
    fun sized(url: String, px: Int): String {
        if (!url.contains("googleusercontent.com") && !url.contains("ggpht.com")) return url
        val i = url.lastIndexOf('=')
        if (i < 0) return url
        val crop = squareCrop(url.substring(i + 1))
        return url.substring(0, i) + "=w$px-h$px" + (if (crop) "-p" else "") + "-l90-rj"
    }

    private fun squareCrop(options: String): Boolean {
        val parts = options.split('-')
        if (parts.none { it == "p" || it == "c" }) return false
        fun num(prefix: Char) = parts.firstNotNullOfOrNull { p -> p.takeIf { it.startsWith(prefix) }?.drop(1)?.toIntOrNull() }
        return parts.any { it.startsWith('s') && it.drop(1).toIntOrNull() != null } ||
            (num('w') != null && num('w') == num('h'))
    }
}

/**
 * Crops a video thumbnail to the square the sleeve shows: a 16:9 picture's middle, or the
 * picture inside a 4:3 frame without its letterbox bars. Square covers pass through.
 */
object SquareCrop : Transformation {
    override val cacheKey = "ytm-square-crop"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val w = input.width
        val h = input.height
        val ratio = if (h > 0) w.toFloat() / h else 1f
        val side = when {
            ratio > 1.6f -> h
            ratio > 1.2f -> (h * 0.75f).toInt()
            else -> return input
        }.coerceAtLeast(1)
        return Bitmap.createBitmap(input, (w - side) / 2, (h - side) / 2, side, side)
    }
}
