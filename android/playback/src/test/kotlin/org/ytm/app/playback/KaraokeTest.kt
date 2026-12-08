package org.ytm.app.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@OptIn(markerClass = [UnstableApi::class])
class KaraokeTest {
    private val rate = 44_100

    @After fun off() = Karaoke.set(0f)

    /** Plays one second of stereo through karaoke at [level]; the loudest sample of the last half, per channel. */
    private fun peak(level: Float, left: (Double) -> Double, right: (Double) -> Double): Float {
        Karaoke.set(level)
        val processor = KaraokeAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_FLOAT))
        processor.flush()
        val input = ByteBuffer.allocateDirect(rate * 8).order(ByteOrder.nativeOrder())
        for (i in 0 until rate) { val t = i.toDouble() / rate; input.putFloat(left(t).toFloat()); input.putFloat(right(t).toFloat()) }
        input.flip()
        processor.queueInput(input)
        val out = processor.output.order(ByteOrder.nativeOrder())
        var peak = 0f
        var i = 0
        while (out.remaining() >= 4) { val v = out.getFloat(); if (i++ >= rate) peak = maxOf(peak, abs(v)) }
        return peak
    }

    @Test
    fun an_empty_buffer_passes_without_a_fuss() {
        // The player hands every processor the same empty buffer, before and between songs.
        for (level in listOf(0f, 1f)) {
            Karaoke.set(level)
            val processor = KaraokeAudioProcessor()
            processor.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
            processor.flush()
            processor.queueInput(AudioProcessor.EMPTY_BUFFER)
            assertTrue(!processor.output.hasRemaining())
        }
    }

    private fun tone(hz: Double) = { t: Double -> 0.5 * sin(2 * PI * hz * t) }

    @Test
    fun a_voice_in_the_middle_is_taken_out() {
        assertTrue(peak(0f, tone(1000.0), tone(1000.0)) > 0.49f)
        assertTrue(peak(1f, tone(1000.0), tone(1000.0)) < 0.1f)
        assertTrue(peak(0.5f, tone(1000.0), tone(1000.0)) in 0.2f..0.3f)
    }

    @Test
    fun the_sides_and_the_bass_stay() {
        // Opposite in each speaker: all side, untouched.
        assertTrue(peak(1f, tone(1000.0)) { -tone(1000.0)(it) } > 0.49f)
        // A 50 Hz bass line in the middle keeps most of itself.
        assertTrue(peak(1f, tone(50.0), tone(50.0)) > 0.4f)
    }
}
