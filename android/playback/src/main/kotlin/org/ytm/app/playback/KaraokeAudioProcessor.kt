package org.ytm.app.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Karaoke: how much of the lead voice to take out, 0 (none) to 1 (as much as can be). For
 * this session of the app only, so it's never left on by surprise.
 */
object Karaoke {
    private val state = MutableStateFlow(0f)
    val level = state.asStateFlow()

    fun set(level: Float) { state.value = level.coerceIn(0f, 1f) }
}

/**
 * Takes the lead voice down for karaoke. A studio mix puts the lead vocal in the middle,
 * the same in both speakers, and most instruments off to the sides; so the part of the sound
 * that's the same in both channels, in the voice's range only (about 150 Hz to 7 kHz, so the
 * bass and kick drum in the middle stay), is turned down by [Karaoke.level]. Live recordings,
 * mono songs and wide reverb on the voice leave more of it. Off, the samples pass untouched;
 * a change glides over a moment rather than clicking. Mono and surround pass through.
 */
@OptIn(markerClass = [UnstableApi::class])
internal class KaraokeAudioProcessor : BaseAudioProcessor() {
    private var low: Biquad? = null
    private var high: Biquad? = null
    private var amount = 0f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        // Nothing came in. (The player sends its shared empty buffer, which is also this
        // processor's output before it has any: copying it into itself would throw.)
        if (!inputBuffer.hasRemaining()) return
        val format = inputAudioFormat
        val target = Karaoke.level.value
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        val output = replaceOutputBuffer(input.remaining())
        // Nothing to take out, or not stereo: as it came.
        if (format.channelCount != 2 || (target == 0f && amount == 0f)) {
            output.put(input)
            output.flip()
            return
        }
        val rate = format.sampleRate.toFloat()
        val highPass = high ?: Biquad.highPass(150f, rate).also { high = it }
        val lowPass = low ?: Biquad.lowPass(7000f, rate).also { low = it }
        // Reaches a new level over about a tenth of a second.
        val step = 1f / (rate * 0.1f)
        val float = format.encoding == C.ENCODING_PCM_FLOAT
        val frame = if (float) 8 else 4
        while (input.remaining() >= frame) {
            val left = if (float) input.getFloat() else input.getShort() / 32768f
            val right = if (float) input.getFloat() else input.getShort() / 32768f
            amount += (target - amount).coerceIn(-step, step)
            val middle = (left + right) * 0.5f
            val side = (left - right) * 0.5f
            val voice = lowPass.process(highPass.process(middle))
            val kept = middle - amount * voice
            val l = kept + side
            val r = kept - side
            if (float) {
                output.putFloat(l)
                output.putFloat(r)
            } else {
                output.putShort((l * 32768f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                output.putShort((r * 32768f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
            }
        }
        output.flip()
    }

    override fun onFlush() {
        low?.clear()
        high?.clear()
        if (low != null && inputAudioFormat.sampleRate != configuredRate) { low = null; high = null }
        configuredRate = inputAudioFormat.sampleRate
    }

    private var configuredRate = 0

    override fun onReset() {
        low = null
        high = null
        amount = 0f
        configuredRate = 0
    }
}

/** A second-order Butterworth filter (RBJ's cookbook), one channel. */
private class Biquad(private val b0: Float, private val b1: Float, private val b2: Float, private val a1: Float, private val a2: Float) {
    private var x1 = 0f
    private var x2 = 0f
    private var y1 = 0f
    private var y2 = 0f

    fun process(x: Float): Float {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x
        y2 = y1; y1 = y
        return y
    }

    fun clear() { x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f }

    companion object {
        private val Q = (1 / sqrt(2.0)).toFloat()

        fun lowPass(hz: Float, rate: Float) = make(hz, rate) { c -> Triple((1 - c) / 2, 1 - c, (1 - c) / 2) }
        fun highPass(hz: Float, rate: Float) = make(hz, rate) { c -> Triple((1 + c) / 2, -(1 + c), (1 + c) / 2) }

        private fun make(hz: Float, rate: Float, numerator: (Float) -> Triple<Float, Float, Float>): Biquad {
            val w = (2 * PI * hz.coerceAtMost(rate * 0.45f) / rate).toFloat()
            val c = cos(w)
            val alpha = sin(w) / (2 * Q)
            val a0 = 1 + alpha
            val (n0, n1, n2) = numerator(c)
            return Biquad(n0 / a0, n1 / a0, n2 / a0, -2 * c / a0, (1 - alpha) / a0)
        }
    }
}
