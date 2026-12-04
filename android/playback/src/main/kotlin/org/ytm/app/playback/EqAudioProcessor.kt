package org.ytm.app.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Runs [Eq] over ExoPlayer's decoded audio, in 16-bit or float PCM. It stays in the chain
 * all the time, so turning the equalizer on or off glides instead of reconfiguring the
 * player; while flat it hands the samples through untouched.
 */
@OptIn(markerClass = [UnstableApi::class])
internal class EqAudioProcessor(private val params: EqParams) : BaseAudioProcessor() {
    private var eq: Eq? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val format = inputAudioFormat
        val eq = eq ?: Eq(params, format.sampleRate, format.channelCount).also { eq = it }
        val channels = format.channelCount
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        val output = replaceOutputBuffer(input.remaining())
        var channel = 0
        if (format.encoding == C.ENCODING_PCM_FLOAT) {
            while (input.remaining() >= 4) {
                output.putFloat(eq.process(input.getFloat(), channel))
                channel = (channel + 1) % channels
            }
        } else {
            while (input.remaining() >= 2) {
                val y = eq.process(input.getShort() / 32768f, channel) * 32768f
                output.putShort(y.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                channel = (channel + 1) % channels
            }
        }
        output.flip()
    }

    override fun onFlush() {
        // A new format starts a new equalizer; a seek keeps its gains but not what it held.
        val format = inputAudioFormat
        val current = eq
        if (current == null || format.sampleRate != configuredRate || format.channelCount != configuredChannels) {
            eq = if (format == AudioProcessor.AudioFormat.NOT_SET) null else Eq(params, format.sampleRate, format.channelCount)
            configuredRate = format.sampleRate
            configuredChannels = format.channelCount
        } else {
            current.clear()
        }
    }

    private var configuredRate = 0
    private var configuredChannels = 0

    override fun onReset() {
        eq = null
        configuredRate = 0
        configuredChannels = 0
    }
}
