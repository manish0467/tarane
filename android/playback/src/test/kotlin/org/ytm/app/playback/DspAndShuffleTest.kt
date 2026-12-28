package org.ytm.app.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DspAndShuffleTest {

    @Test
    fun stereoWidthPreservesMidAndScalesSide() {
        val (narrowL, narrowR) = applyStereoWidth(1.0f, 0.0f, 0.5f)
        assertEquals(0.5f, (narrowL + narrowR) * 0.5f, 1e-5f)
        assertEquals(0.25f, (narrowL - narrowR) * 0.5f, 1e-5f)

        val (wideL, wideR) = applyStereoWidth(1.0f, 0.0f, 1.8f)
        assertEquals(0.5f, (wideL + wideR) * 0.5f, 1e-5f)
        assertEquals(0.9f, (wideL - wideR) * 0.5f, 1e-5f)
    }

    @Test
    fun nightModeCompressesPeaksAndLiftsQuietPassages() {
        val loudOut = applyNightModeGain(0.9f, 0.9f)
        assertTrue(loudOut.isFinite())
        assertTrue(loudOut < 0.9f)

        val quietOut = applyNightModeGain(0.08f, 0.08f)
        assertTrue(quietOut.isFinite())
        assertTrue(quietOut > 0.08f)

        val silenceOut = applyNightModeGain(0.0f, 0.0f)
        assertEquals(0.0f, silenceOut, 1e-6f)
    }

    @Test
    fun smartShuffleAvoidsBackToBackSameArtistWhenPossible() {
        data class FakeSong(val id: String, val artist: String)
        val library = listOf(
            FakeSong("a1", "Artist A"),
            FakeSong("a2", "Artist A"),
            FakeSong("a3", "Artist A"),
            FakeSong("b1", "Artist B"),
            FakeSong("b2", "Artist B"),
            FakeSong("c1", "Artist C"),
            FakeSong("c2", "Artist C"),
        )
        repeat(10) {
            val order = smartShuffleByArtist(library, previousArtist = "Artist A") { it.artist }
            assertEquals(library.size, order.size)
            for (i in 1 until order.size) {
                assertTrue(
                    "Found back-to-back ${order[i].artist} in $order",
                    order[i].artist != order[i - 1].artist,
                )
            }
        }
    }
}
