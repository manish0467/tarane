package org.ytm.app.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetLayoutBucketTest {
    @Test
    fun selectsCompactBarExpandedAndVerticalBucketsBySize() {
        assertEquals(WidgetBucket.COMPACT, NowPlayingWidget.selectBucket(widthDp = 160, heightDp = 64))
        assertEquals(WidgetBucket.COMPACT, NowPlayingWidget.selectBucket(widthDp = 299, heightDp = 110))
        assertEquals(WidgetBucket.COMPACT, NowPlayingWidget.selectBucket(widthDp = 180, heightDp = 160))
        assertEquals(WidgetBucket.BAR, NowPlayingWidget.selectBucket(widthDp = 300, heightDp = 64))
        assertEquals(WidgetBucket.BAR, NowPlayingWidget.selectBucket(widthDp = 320, heightDp = 111))
        assertEquals(WidgetBucket.EXPANDED, NowPlayingWidget.selectBucket(widthDp = 200, heightDp = 112))
        assertEquals(WidgetBucket.EXPANDED, NowPlayingWidget.selectBucket(widthDp = 320, heightDp = 120))
        assertEquals(WidgetBucket.EXPANDED, NowPlayingWidget.selectBucket(widthDp = 375, heightDp = 214))
        assertEquals(WidgetBucket.EXPANDED, NowPlayingWidget.selectBucket(widthDp = 473, heightDp = 214))
        assertEquals(WidgetBucket.VERTICAL, NowPlayingWidget.selectBucket(widthDp = 145, heightDp = 180))
        assertEquals(WidgetBucket.VERTICAL, NowPlayingWidget.selectBucket(widthDp = 175, heightDp = 333))
        assertEquals(WidgetBucket.VERTICAL, NowPlayingWidget.selectBucket(widthDp = 230, heightDp = 230))
        assertEquals(WidgetBucket.VERTICAL, NowPlayingWidget.selectBucket(widthDp = 274, heightDp = 333))
        assertEquals(WidgetBucket.VERTICAL, NowPlayingWidget.selectBucket(widthDp = 320, heightDp = 275))
    }

    @Test
    fun responsiveSizeMapMatchesAndroid12BestFitAcrossLauncherGrids() {
        fun matchResponsive(widthDp: Float, heightDp: Float): WidgetBucket {
            val fitting = NowPlayingWidget.RESPONSIVE_SIZE_BUCKETS
                .filter { (w, h, _) -> w <= widthDp + 1f && h <= heightDp + 1f }
            val candidates = fitting.ifEmpty { NowPlayingWidget.RESPONSIVE_SIZE_BUCKETS }
            return candidates.minBy { (w, h, _) ->
                val dw = widthDp - w
                val dh = heightDp - h
                dw * dw + dh * dh
            }.third
        }

        // Standard 1-row spans
        assertEquals(WidgetBucket.COMPACT, matchResponsive(150f, 70f))
        assertEquals(WidgetBucket.COMPACT, matchResponsive(230f, 70f))
        assertEquals(WidgetBucket.BAR, matchResponsive(320f, 70f))
        assertEquals(WidgetBucket.BAR, matchResponsive(375f, 100f))
        // Wide 2-row spans (Pixel + One UI + Supernova + ColorOS 3x2 / 4x2 / 5x2)
        assertEquals(WidgetBucket.EXPANDED, matchResponsive(220f, 135f))
        assertEquals(WidgetBucket.EXPANDED, matchResponsive(320f, 125f))
        assertEquals(WidgetBucket.EXPANDED, matchResponsive(320f, 135f))
        assertEquals(WidgetBucket.EXPANDED, matchResponsive(333f, 153f))
        assertEquals(WidgetBucket.EXPANDED, matchResponsive(336f, 210f))
        assertEquals(WidgetBucket.EXPANDED, matchResponsive(274f, 214f))
        assertEquals(WidgetBucket.EXPANDED, matchResponsive(375f, 214f))
        assertEquals(WidgetBucket.EXPANDED, matchResponsive(473f, 214f))
        // Vertical & square-tall spans (2x2 tall, 2x3, 2x4, 3x3, 4x3)
        assertEquals(WidgetBucket.VERTICAL, matchResponsive(145f, 220f))
        assertEquals(WidgetBucket.VERTICAL, matchResponsive(175f, 214f))
        assertEquals(WidgetBucket.VERTICAL, matchResponsive(175f, 333f))
        assertEquals(WidgetBucket.VERTICAL, matchResponsive(230f, 230f))
        assertEquals(WidgetBucket.VERTICAL, matchResponsive(274f, 333f))
        assertEquals(WidgetBucket.VERTICAL, matchResponsive(320f, 275f))
        assertEquals(WidgetBucket.VERTICAL, matchResponsive(375f, 333f))
    }

    @Test
    fun responsiveMapUsesDistinctInstancePerSizeAnchor() {
        val built = mutableListOf<WidgetBucket>()
        val map = NowPlayingWidget.buildResponsiveMap(
            key = { w, h -> w to h },
            value = { bucket ->
                built += bucket
                Any()
            },
        )

        assertEquals(NowPlayingWidget.RESPONSIVE_SIZE_BUCKETS.size, map.size)
        assertEquals(NowPlayingWidget.RESPONSIVE_SIZE_BUCKETS.size, built.size)
        val distinctInstances = java.util.IdentityHashMap<Any, Boolean>().apply {
            map.values.forEach { put(it, true) }
        }
        assertEquals(map.size, distinctInstances.size)
    }

    @Test
    fun computesSixBytesPerPixelMemoryCap() {
        assertEquals(6L * 1080L * 2400L, NowPlayingWidget.widgetMemoryCapBytes(1080, 2400))
        assertEquals(6L, NowPlayingWidget.widgetMemoryCapBytes(0, -10))
    }

    @Test
    fun contrastingInkUsesRec709BlueLuminanceWeight() {
        val darkInk = 0xFF120A0A.toInt()
        val whiteInk = 0xFFFFFFFF.toInt()
        // Pure blue and dark blue have low Rec.709 luminance (0.0722 * b) and need white ink.
        assertEquals(whiteInk, NowPlayingWidget.contrastingInk(0xFF0000FF.toInt()))
        assertEquals(whiteInk, NowPlayingWidget.contrastingInk(0xFF1020B0.toInt()))
        assertEquals(whiteInk, NowPlayingWidget.contrastingInk(0xFF000000.toInt()))
        // Bright colors need dark ink.
        assertEquals(darkInk, NowPlayingWidget.contrastingInk(0xFFFFFFFF.toInt()))
        assertEquals(darkInk, NowPlayingWidget.contrastingInk(0xFFFFEE55.toInt()))
        assertEquals(darkInk, NowPlayingWidget.contrastingInk(0xFF80E0FF.toInt()))
    }
}
