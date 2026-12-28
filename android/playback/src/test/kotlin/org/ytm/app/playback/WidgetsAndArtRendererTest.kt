package org.ytm.app.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetsAndArtRendererTest {

    @Test
    fun boxBlurSmoothsSharpContrastEdge() {
        val w = 16
        val h = 16
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            if (x < w / 2) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val scratch = IntArray(pixels.size)
        WidgetArtRenderer.boxBlurInPlace(pixels, scratch, w, h, radius = 3)
        // Center transition columns should now be mid-grey rather than pure black or pure white
        val midLeft = (pixels[8 * w + 7] ushr 16) and 0xFF
        val midRight = (pixels[8 * w + 8] ushr 16) and 0xFF
        assertTrue("Expected softened left edge, got $midLeft", midLeft in 40..215)
        assertTrue("Expected softened right edge, got $midRight", midRight in 40..215)
    }

    @Test
    fun vividAccentFallsBackForGreyAndBrightensDarkColor() {
        val grey = 0xFF606060.toInt()
        assertEquals(0xFFE54D66.toInt(), WidgetArtRenderer.vividAccent(grey))
        assertEquals(0xFFE54D66.toInt(), WidgetArtRenderer.vividAccent(null))

        val darkRed = 0xFF400810.toInt()
        val boosted = WidgetArtRenderer.vividAccent(darkRed)
        assertNotEquals(darkRed, boosted)
        val r = (boosted ushr 16) and 0xFF
        assertTrue("Expected boosted red channel > 150, got $r", r > 150)
    }

    @Test
    fun smartMixesGreetingCoversAllTimesOfDay() {
        assertEquals("Good morning", smartMixesGreeting(8))
        assertEquals("Good afternoon", smartMixesGreeting(14))
        assertEquals("Good evening", smartMixesGreeting(19))
        assertEquals("Late night listening", smartMixesGreeting(2))
        assertEquals("Late night listening", smartMixesGreeting(23))
    }
}
