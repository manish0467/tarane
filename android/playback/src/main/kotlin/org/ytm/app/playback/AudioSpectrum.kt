package org.ytm.app.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Snapshot of real-time PCM audio spectrum & beat intensity for Tarane's beat-reactive UI and
 * StandBy / Desk Clock Mode. Computed directly inside [AudioDspProcessor] with zero `RECORD_AUDIO`
 * permission required.
 */
data class SpectrumSnapshot(
    val bands: List<Float> = List(AudioSpectrum.BAND_COUNT) { 0f },
    val bassBeat: Float = 0f,
    val energy: Float = 0f,
)

/**
 * Zero-permission real-time 16-band logarithmic audio spectrum + bass beat tracker.
 * Only analyzes PCM buffers while at least one UI surface holds an active [acquire] lease, so it
 * uses 0% CPU in the background.
 */
object AudioSpectrum {
    const val BAND_COUNT = 16
    private const val WINDOW_SIZE = 512
    private const val MIN_UPDATE_INTERVAL_MS = 28L

    private val observers = AtomicInteger(0)
    private val mutable = MutableStateFlow(SpectrumSnapshot())
    val state: StateFlow<SpectrumSnapshot> = mutable.asStateFlow()

    @Volatile private var lastEmitMs = 0L
    private val smoothBands = FloatArray(BAND_COUNT)
    private var smoothBeat = 0f
    private var avgBass = 0.08f
    private var peakEnvelope = 0.35f
    private val sampleScratch = FloatArray(WINDOW_SIZE)

    val active: Boolean get() = observers.get() > 0

    fun acquire() {
        observers.incrementAndGet()
    }

    fun release() {
        if (observers.decrementAndGet().coerceAtLeast(0) == 0) {
            observers.set(0)
            smoothBands.fill(0f)
            smoothBeat = 0f
            peakEnvelope = 0.35f
            mutable.value = SpectrumSnapshot()
        }
    }

    internal fun feedBuffer(input: ByteBuffer, encoding: Int, channels: Int, sampleRate: Int, isFloat: Boolean) {
        if (!active) return
        val now = System.currentTimeMillis()
        if (now - lastEmitMs < MIN_UPDATE_INTERVAL_MS) return
        val pos = input.position()
        val limit = input.limit()
        val bytesPerSample = if (isFloat) 4 else 2
        val frameBytes = bytesPerSample * channels.coerceAtLeast(1)
        val totalFrames = (limit - pos) / frameBytes
        if (totalFrames < 32) return

        // Use a contiguous un-decimated window at the true sample rate (no aliasing!).
        val count = minOf(WINDOW_SIZE, totalFrames)
        for (i in 0 until count) {
            val offset = pos + i * frameBytes
            val s = if (isFloat) {
                val l = input.getFloat(offset)
                if (channels >= 2) (l + input.getFloat(offset + 4)) * 0.5f else l
            } else {
                val l = input.getShort(offset) / 32768f
                if (channels >= 2) (l + input.getShort(offset + 2) / 32768f) * 0.5f else l
            }
            sampleScratch[i] = s
        }
        val (rawBands, rawBass) = computeSpectrumBands(sampleScratch, count, sampleRate, BAND_COUNT)
        var framePeak = 0f
        for (i in 0 until BAND_COUNT) {
            if (rawBands[i] > framePeak) framePeak = rawBands[i]
        }
        // Smooth adaptive AGC so both quiet ballads and loud tracks drive vivid bar motion,
        // while digital silence (framePeak < 0.004f) decays cleanly back to 0.
        if (framePeak > 0.004f) {
            peakEnvelope = maxOf(framePeak, peakEnvelope * 0.985f).coerceIn(0.22f, 1f)
        }
        val agcGain = if (framePeak > 0.004f) (0.92f / peakEnvelope).coerceIn(1f, 3.2f) else 1f
        var sum = 0f
        for (i in 0 until BAND_COUNT) {
            val v = (rawBands[i] * agcGain).coerceIn(0f, 1f)
            val prev = smoothBands[i]
            // Fast attack, smooth visual decay for buttery 60fps bars
            smoothBands[i] = if (v > prev) prev * 0.25f + v * 0.75f else prev * 0.78f + v * 0.22f
            sum += smoothBands[i]
        }
        val scaledBass = (rawBass * agcGain).coerceIn(0f, 1f)
        // Adaptive bass beat transient detector
        avgBass = avgBass * 0.92f + scaledBass * 0.08f
        val transient = ((scaledBass - avgBass * 1.05f) * 3.2f).coerceIn(0f, 1f)
        val targetBeat = maxOf(transient, scaledBass * 0.75f).coerceIn(0f, 1f)
        smoothBeat = if (targetBeat > smoothBeat) smoothBeat * 0.25f + targetBeat * 0.75f else smoothBeat * 0.80f + targetBeat * 0.20f

        lastEmitMs = now
        mutable.value = SpectrumSnapshot(
            bands = smoothBands.toList(),
            bassBeat = smoothBeat,
            energy = (sum / BAND_COUNT).coerceIn(0f, 1f),
        )
    }

    /**
     * Pure Goertzel logarithmic frequency-band analyzer (60 Hz .. 12 kHz).
     * Returns `(bands[0..1], bassEnergy[0..1])`. Unit-testable on JVM.
     */
    internal fun computeSpectrumBands(
        samples: FloatArray,
        sampleCount: Int = samples.size,
        sampleRate: Int,
        bandCount: Int = BAND_COUNT,
    ): Pair<FloatArray, Float> {
        val n = sampleCount.coerceIn(0, samples.size)
        val bands = FloatArray(bandCount)
        if (n < 16 || sampleRate <= 0) return bands to 0f

        val minFreq = 60.0
        val maxFreq = minOf(12_000.0, sampleRate * 0.44)
        val logRatio = ln(maxFreq / minFreq)
        var bassSum = 0f
        val bassBands = minOf(3, bandCount)

        for (b in 0 until bandCount) {
            val frac = if (bandCount <= 1) 0.5 else b.toDouble() / (bandCount - 1)
            val freq = minFreq * kotlin.math.exp(logRatio * frac)
            val omega = 2.0 * PI * freq / sampleRate
            val coeff = 2.0 * cos(omega)
            var s0 = 0.0
            var s1 = 0.0
            var s2 = 0.0
            for (i in 0 until n) {
                // Hann window suppresses spectral leakage
                val w = 0.5 * (1.0 - cos(2.0 * PI * i / (n - 1)))
                s0 = samples[i] * w + coeff * s1 - s2
                s2 = s1
                s1 = s0
            }
            val power = (s1 * s1 + s2 * s2 - coeff * s1 * s2).coerceAtLeast(0.0)
            val mag = (sqrt(power) / (n * 0.25)).toFloat()
            // Gentle perceptual tilt + broadband music sensitivity boost (silence remains exact 0f)
            val tilt = 1f + b * 0.16f
            val logMag = (ln(1.0 + mag * tilt * 24.0) / ln(25.0)).toFloat().coerceIn(0f, 1f)
            val normalized = if (logMag <= 0f) 0f else logMag.pow(0.74f).coerceIn(0f, 1f)
            bands[b] = normalized
            if (b < bassBands) bassSum += normalized
        }
        return bands to (bassSum / bassBands.coerceAtLeast(1)).coerceIn(0f, 1f)
    }
}
