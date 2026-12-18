package org.ytm.app.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetLayoutBucketTest {
    @Test
    fun selectsCompactBarAndExpandedBucketsBySize() {
        assertEquals(WidgetBucket.COMPACT, NowPlayingWidget.selectBucket(widthDp = 160, heightDp = 64))
        assertEquals(WidgetBucket.COMPACT, NowPlayingWidget.selectBucket(widthDp = 229, heightDp = 110))
        assertEquals(WidgetBucket.BAR, NowPlayingWidget.selectBucket(widthDp = 230, heightDp = 64))
        assertEquals(WidgetBucket.BAR, NowPlayingWidget.selectBucket(widthDp = 320, heightDp = 124))
        assertEquals(WidgetBucket.EXPANDED, NowPlayingWidget.selectBucket(widthDp = 180, heightDp = 125))
        assertEquals(WidgetBucket.EXPANDED, NowPlayingWidget.selectBucket(widthDp = 320, heightDp = 220))
    }

    @Test
    fun computesSixBytesPerPixelMemoryCap() {
        assertEquals(6L * 1080L * 2400L, NowPlayingWidget.widgetMemoryCapBytes(1080, 2400))
        assertEquals(6L, NowPlayingWidget.widgetMemoryCapBytes(0, -10))
    }
}
