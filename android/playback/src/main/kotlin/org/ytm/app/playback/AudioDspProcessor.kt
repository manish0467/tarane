package org.ytm.app.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh

internal class AudioDspParams {
    @Volatile var mono: Boolean = false
        private set
    @Volatile var balance: Float = 0f
        private set
    @Volatile var limiter: Boolean = true
        private set
    @Volatile var meterEnergy: Boolean = false
        private set
    @Volatile var reverbWet: Float = 0f
        private set
    @Volatile var bassBoost: Float = 0f
        private set
    @Volatile var normalize: Boolean = true
        private set
    @Volatile var targetLufs: Float = -14f
        private set
    @Volatile var stereoWidth: Float = 1.0f
        private set
    @Volatile var crossfeed: Float = 0f
        private set
    @Volatile var nightMode: Boolean = false
        private set
    @Volatile var spatial8d: Boolean = false
        private set
    @Volatile var trackId: String = ""
        private set
    @Volatile var trackLoudnessDb: Float? = null
        private set
    /** Smoothed short-term RMS amplitude (0..1) of the active audio stream for Smart Automix. */
    @Volatile var rms: Float = 1f
        internal set
    /** Last applied ReplayGain / LUFS normalization gain in dB (for diagnostics & tests). */
    @Volatile var currentGainDb: Float = 0f
        internal set

    fun set(
        mono: Boolean,
        balance: Float,
        limiter: Boolean,
        meterEnergy: Boolean = this.meterEnergy,
        reverbWet: Float = this.reverbWet,
        bassBoost: Float = this.bassBoost,
        normalize: Boolean = this.normalize,
        targetLufs: Float = this.targetLufs,
        stereoWidth: Float = this.stereoWidth,
        crossfeed: Float = this.crossfeed,
        nightMode: Boolean = this.nightMode,
        spatial8d: Boolean = this.spatial8d,
    ) {
        this.mono = mono
        this.balance = balance.coerceIn(-1f, 1f)
        this.limiter = limiter
        this.meterEnergy = meterEnergy
        this.reverbWet = reverbWet.coerceIn(0f, 1f)
        this.bassBoost = bassBoost.coerceIn(0f, 1f)
        this.normalize = normalize
        this.targetLufs = targetLufs.coerceIn(-23f, -8f)
        this.stereoWidth = stereoWidth.coerceIn(0.5f, 1.8f)
        this.crossfeed = crossfeed.coerceIn(0f, 1f)
        this.nightMode = nightMode
        this.spatial8d = spatial8d
    }

    fun setTrackLoudness(trackId: String, loudnessDb: Float?) {
        this.trackId = trackId
        this.trackLoudnessDb = loudnessDb?.takeIf { it.isFinite() }?.coerceIn(-30f, 30f)
    }

    val isPassthrough: Boolean
        get() = !mono && abs(balance) < 0.005f && !limiter && !normalize && reverbWet < 0.005f &&
            bassBoost < 0.005f && abs(stereoWidth - 1f) < 0.01f && crossfeed < 0.005f && !nightMode && !spatial8d
}

/** Pure Mid/Side stereo width adjustment (0.5x narrow .. 1.0x natural .. 1.8x wide). */
internal fun applyStereoWidth(left: Float, right: Float, width: Float): Pair<Float, Float> {
    val w = width.coerceIn(0.5f, 1.8f)
    val mid = (left + right) * 0.5f
    val side = (left - right) * 0.5f * w
    return (mid + side) to (mid - side)
}

/** Zero-allocation soft-knee compressor curve for Night Mode listening. */
internal fun applyNightModeGain(sample: Float, env: Float): Float {
    val threshold = 0.25f
    val ratio = 3.2f
    val gain = if (env > threshold) {
        val compressed = threshold + (env - threshold) / ratio
        (compressed / env).coerceIn(0.25f, 1f)
    } else {
        // Gentle lift for quiet passages without boosting silence
        if (env > 0.01f) 1.25f else 1.0f
    }
    return sample * gain
}

internal fun softLimitSample(sample: Float): Float {
    val magnitude = abs(sample)
    if (magnitude <= 0.92f) return sample
    val shaped = 0.92f + 0.08f * tanh(((magnitude - 0.92f) / 0.08f).toDouble()).toFloat()
    return sign(sample) * shaped
}

internal fun processStereoDsp(
    left: Float,
    right: Float,
    mono: Boolean,
    balance: Float,
    limiter: Boolean,
): Pair<Float, Float> {
    var l = left
    var r = right
    if (mono) {
        val m = (l + r) * 0.5f
        l = m
        r = m
    }
    if (abs(balance) >= 0.005f) {
        val b = balance.coerceIn(-1f, 1f)
        val leftGain = (1f - b).coerceIn(0f, 1f)
        val rightGain = (1f + b).coerceIn(0f, 1f)
        l *= leftGain
        r *= rightGain
    }
    if (limiter) {
        l = softLimitSample(l)
        r = softLimitSample(r)
    }
    return l to r
}

/**
 * Second-order IIR biquad filter used for ITU-R BS.1770 K-weighting.
 */
internal class KWeightBiquad(
    private val b0: Double,
    private val b1: Double,
    private val b2: Double,
    private val a1: Double,
    private val a2: Double,
) {
    private var z1 = 0.0
    private var z2 = 0.0

    fun process(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    companion object {
        /** Stage 1 of ITU-R BS.1770 K-weighting: +4 dB high-shelf at ~1681.97 Hz (Q ≈ 0.707175). */
        fun kWeightHighShelf(sampleRate: Int): KWeightBiquad {
            val sr = sampleRate.coerceAtLeast(8000).toDouble()
            val db = 3.999843853973347
            val f0 = 1681.974450955533
            val q = 0.7071752369554196
            val k = tan(PI * f0 / sr)
            val vh = 10.0.pow(db / 20.0)
            val vb = vh.pow(0.4996667741545416)
            val a0 = 1.0 + k / q + k * k
            val b0 = (vh + vb * k / q + k * k) / a0
            val b1 = 2.0 * (k * k - vh) / a0
            val b2 = (vh - vb * k / q + k * k) / a0
            val a1 = 2.0 * (k * k - 1.0) / a0
            val a2 = (1.0 - k / q + k * k) / a0
            return KWeightBiquad(b0, b1, b2, a1, a2)
        }

        /** Stage 2 of ITU-R BS.1770 K-weighting: revised low-frequency B-weighting high-pass at ~38.14 Hz. */
        fun kWeightHighPass(sampleRate: Int): KWeightBiquad {
            val sr = sampleRate.coerceAtLeast(8000).toDouble()
            val f0 = 38.13547087602444
            val q = 0.5003270373238773
            val k = tan(PI * f0 / sr)
            val a0 = 1.0 + k / q + k * k
            val b0 = 1.0 / a0
            val b1 = -2.0 / a0
            val b2 = 1.0 / a0
            val a1 = 2.0 * (k * k - 1.0) / a0
            val a2 = (1.0 - k / q + k * k) / a0
            return KWeightBiquad(b0, b1, b2, a1, a2)
        }
    }
}

/**
 * Real-time ReplayGain + ITU-R BS.1770 K-weighted LUFS loudness normalizer.
 *
 * - When per-track `loudnessDb` metadata is available (YouTube Music streams & downloads, where
 *   `0 dB ≈ -14 LUFS`), seeds the gain immediately on frame 0 so shuffle transitions never jump.
 * - Continuously measures K-weighted loudness with a `-70 LUFS` silence gate so local files,
 *   Spotify matches, podcasts, and poorly-tagged tracks converge cleanly to [targetLufs] without
 *   pumping during silence.
 * - Uses fast downward attack (~70 ms) and gentle upward release (~1.2 s) so loud transients are
 *   tamed cleanly while quiet tracks warm up smoothly.
 */
internal class LufsNormalizer(sampleRate: Int) {
    private val sr = sampleRate.coerceAtLeast(8000)
    private val shelfL = KWeightBiquad.kWeightHighShelf(sr)
    private val shelfR = KWeightBiquad.kWeightHighShelf(sr)
    private val hpL = KWeightBiquad.kWeightHighPass(sr)
    private val hpR = KWeightBiquad.kWeightHighPass(sr)

    private val blockSize = (sr * 0.1).toInt().coerceAtLeast(256) // 100 ms measurement hops
    private var blockEnergy = 0.0
    private var blockFrames = 0

    // Gated integrated energy over the active track
    private var gatedEnergySum = 0.0
    private var gatedBlocks = 0

    // Smoothed linear gain and metadata seed
    private var currentGain = 1.0
    private var targetGain = 1.0
    private var metadataSeedDb: Float? = null

    private val attackCoeff = exp(-1.0 / (sr * 0.070)) // ~70 ms fast downward attack
    private val releaseCoeff = exp(-1.0 / (sr * 1.200)) // ~1.2 s gentle upward release

    val currentGainDb: Float
        get() = (20.0 * log10(currentGain.coerceAtLeast(1e-4))).toFloat()

    /** Resets tracking state for a new track, optionally seeding gain from ReplayGain / loudnessDb metadata. */
    fun resetForTrack(trackLoudnessDb: Float?, targetLufs: Float) {
        shelfL.reset()
        shelfR.reset()
        hpL.reset()
        hpR.reset()
        blockEnergy = 0.0
        blockFrames = 0
        gatedEnergySum = 0.0
        gatedBlocks = 0
        metadataSeedDb = trackLoudnessDb
        val seedDb = if (trackLoudnessDb != null) {
            val estimatedTrackLufs = -14.0f + trackLoudnessDb
            (targetLufs - estimatedTrackLufs).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        } else {
            0f
        }
        val linear = dbToLinear(seedDb)
        currentGain = linear
        targetGain = linear
    }

    /** Updates metadata seed mid-track (e.g. when lazy stream metadata arrives) without clearing K-weighted history. */
    fun updateMetadataSeed(trackLoudnessDb: Float?, targetLufs: Float) {
        if (trackLoudnessDb == metadataSeedDb) return
        metadataSeedDb = trackLoudnessDb
        if (trackLoudnessDb != null && gatedBlocks < 4) {
            val estimatedTrackLufs = -14.0f + trackLoudnessDb
            val seedDb = (targetLufs - estimatedTrackLufs).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
            targetGain = dbToLinear(seedDb)
        }
    }

    /** Zero-allocation stereo gain step: returns the linear gain to apply to both channels. */
    fun computeStereoGain(left: Float, right: Float, targetLufs: Float): Float {
        val kl = hpL.process(shelfL.process(left.toDouble()))
        val kr = hpR.process(shelfR.process(right.toDouble()))
        // ITU-R BS.1770-4 stereo mean-square sum (channel weights G_L = G_R = 1.0)
        blockEnergy += kl * kl + kr * kr
        blockFrames++
        if (blockFrames >= blockSize) {
            updateBlockGain(targetLufs)
        }
        val coeff = if (targetGain < currentGain) attackCoeff else releaseCoeff
        currentGain = currentGain * coeff + targetGain * (1.0 - coeff)
        return currentGain.toFloat()
    }

    fun processStereo(left: Float, right: Float, targetLufs: Float): Pair<Float, Float> {
        val g = computeStereoGain(left, right, targetLufs)
        return (left * g) to (right * g)
    }

    fun processMono(sample: Float, targetLufs: Float): Float {
        val k = hpL.process(shelfL.process(sample.toDouble()))
        blockEnergy += k * k
        blockFrames++
        if (blockFrames >= blockSize) {
            updateBlockGain(targetLufs)
        }
        val coeff = if (targetGain < currentGain) attackCoeff else releaseCoeff
        currentGain = currentGain * coeff + targetGain * (1.0 - coeff)
        return sample * currentGain.toFloat()
    }

    private fun updateBlockGain(targetLufs: Float) {
        val meanSquare = blockEnergy / blockFrames.coerceAtLeast(1)
        blockEnergy = 0.0
        blockFrames = 0
        // BS.1770 loudness formula: L = -0.691 + 10 * log10(meanSquare)
        // Absolute silence gate at -70 LUFS (~1.17e-7 meanSquare) prevents boosting dead air.
        if (meanSquare <= SILENCE_GATE_MEAN_SQUARE) return
        val blockLufs = -0.691 + 10.0 * log10(meanSquare)
        // Relative gate: ignore passages > 14 dB quieter than running average once established
        if (gatedBlocks >= 6) {
            val runningLufs = -0.691 + 10.0 * log10(gatedEnergySum / gatedBlocks)
            if (blockLufs < runningLufs - 14.0) return
        }
        // Cap accumulator weight at 120 blocks (~12s) so long mixes adapt to section shifts
        if (gatedBlocks >= 120) {
            gatedEnergySum = gatedEnergySum * (119.0 / 120.0) + meanSquare
        } else {
            gatedEnergySum += meanSquare
            gatedBlocks++
        }
        val measuredLufs = (-0.691 + 10.0 * log10(gatedEnergySum / gatedBlocks)).toFloat()
        val desiredDb = if (metadataSeedDb != null) {
            val metaSeedDb = (targetLufs - (-14.0f + metadataSeedDb!!)).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
            val measuredDb = (targetLufs - measuredLufs).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
            // Keep metadata anchor dominant early, then allow gentle +-3.5 dB real-time trim
            val delta = (measuredDb - metaSeedDb).coerceIn(-3.5f, 3.5f)
            val blend = (gatedBlocks / 15f).coerceIn(0f, 1f)
            (metaSeedDb + delta * blend).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        } else {
            (targetLufs - measuredLufs).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        }
        targetGain = dbToLinear(desiredDb)
    }

    companion object {
        const val MIN_GAIN_DB = -12.0f
        const val MAX_GAIN_DB = 9.0f
        private const val SILENCE_GATE_MEAN_SQUARE = 1.18e-7 // -70 LUFS

        fun dbToLinear(db: Float): Double = 10.0.pow(db.toDouble() / 20.0)
    }
}

/**
 * Lightweight stereo Freeverb-inspired Schroeder reverb (4 damped comb filters + 2 allpass diffusers
 * per channel) for rich Slowed + Reverb and Concert Hall modes without vendor AudioEffect quirks.
 */
internal class StereoReverbEngine(sampleRate: Int) {
    private val scale = (sampleRate / 44100f).coerceIn(0.5f, 4f)
    private val combL = intArrayOf(1116, 1188, 1277, 1356).map { CombFilter((it * scale).toInt().coerceAtLeast(64)) }
    private val combR = intArrayOf(1139, 1211, 1300, 1379).map { CombFilter((it * scale).toInt().coerceAtLeast(64)) }
    private val allpassL = intArrayOf(556, 441).map { AllpassFilter((it * scale).toInt().coerceAtLeast(32)) }
    private val allpassR = intArrayOf(579, 464).map { AllpassFilter((it * scale).toInt().coerceAtLeast(32)) }

    var outLeft: Float = 0f
        private set
    var outRight: Float = 0f
        private set

    /** Zero-allocation stereo reverb step; writes result into [outLeft] and [outRight]. */
    fun processInPlace(left: Float, right: Float, wet: Float) {
        val input = (left + right) * 0.015f
        val feedback = (0.70f + wet * 0.17f).coerceIn(0.70f, 0.87f)
        val damp = 0.28f
        var outL = 0f
        var outR = 0f
        for (i in combL.indices) {
            outL += combL[i].process(input, feedback, damp)
            outR += combR[i].process(input, feedback, damp)
        }
        for (i in allpassL.indices) {
            outL = allpassL[i].process(outL)
            outR = allpassR[i].process(outR)
        }
        val wetGain = wet * 1.45f
        val dryGain = (1f - wet * 0.25f).coerceIn(0.65f, 1f)
        outLeft = left * dryGain + outL * wetGain
        outRight = right * dryGain + outR * wetGain
    }

    fun process(left: Float, right: Float, wet: Float): Pair<Float, Float> {
        processInPlace(left, right, wet)
        return outLeft to outRight
    }

    fun reset() {
        combL.forEach { it.reset() }
        combR.forEach { it.reset() }
        allpassL.forEach { it.reset() }
        allpassR.forEach { it.reset() }
    }

    private class CombFilter(size: Int) {
        private val buffer = FloatArray(size)
        private var idx = 0
        private var store = 0f

        fun process(input: Float, feedback: Float, damp: Float): Float {
            val out = buffer[idx]
            store = out * (1f - damp) + store * damp
            buffer[idx] = input + store * feedback
            if (++idx >= buffer.size) idx = 0
            return out
        }

        fun reset() {
            buffer.fill(0f)
            idx = 0
            store = 0f
        }
    }

    private class AllpassFilter(size: Int) {
        private val buffer = FloatArray(size)
        private var idx = 0

        fun process(input: Float): Float {
            val bufOut = buffer[idx]
            val out = -input + bufOut
            buffer[idx] = input + bufOut * 0.5f
            if (++idx >= buffer.size) idx = 0
            return out
        }

        fun reset() {
            buffer.fill(0f)
            idx = 0
        }
    }
}

/**
 * Post-EQ audio DSP stage providing:
 * - Real-time ReplayGain + ITU-R BS.1770 K-weighted LUFS loudness normalization
 * - Warm low-shelf bass boost
 * - Stereo Schroeder reverb (for Slowed + Reverb & Concert Hall presets)
 * - Mono downmix, L/R channel balance
 * - Soft-knee peak limiter so boosted bands / bass / LUFS gain never clip harshly
 * - Optional RMS energy metering for Smart Automix
 */
@OptIn(markerClass = [UnstableApi::class])
internal class AudioDspProcessor(private val params: AudioDspParams) : BaseAudioProcessor() {
    // Lazily allocated only when reverb is actually enabled, saving ~100 KB per player instance.
    private var reverb: StereoReverbEngine? = null
    private var configuredSampleRate: Int = 44100
    private var normalizer = LufsNormalizer(44100)
    private var lastTrackId: String = ""
    private var lastTargetLufs: Float = -14f
    private var bassAlpha = 0.017f
    private var bassStateL = 0f
    private var bassStateR = 0f
    private var crossAlpha = 0.08f
    private var crossStateL = 0f
    private var crossStateR = 0f
    private var compEnv = 0f
    private var compAttack = 0.01f
    private var compRelease = 0.0005f
    private var panPhase = 0.0
    private var panStep = 0.0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        val sr = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        configuredSampleRate = sr
        reverb = null
        normalizer = LufsNormalizer(sr)
        lastTrackId = params.trackId
        lastTargetLufs = params.targetLufs
        normalizer.resetForTrack(params.trackLoudnessDb, params.targetLufs)
        // One-pole low-pass cutoff around ~120 Hz for warm sub/low-bass boost
        bassAlpha = (1.0 - exp(-2.0 * PI * 120.0 / sr.toDouble())).toFloat().coerceIn(0.002f, 0.25f)
        bassStateL = 0f
        bassStateR = 0f
        // Bauer-style crossfeed low-pass around ~700 Hz
        crossAlpha = (1.0 - exp(-2.0 * PI * 700.0 / sr.toDouble())).toFloat().coerceIn(0.01f, 0.4f)
        crossStateL = 0f
        crossStateR = 0f
        compEnv = 0f
        compAttack = (1.0 - exp(-1.0 / (sr * 0.015))).toFloat()
        compRelease = (1.0 - exp(-1.0 / (sr * 0.250))).toFloat()
        panPhase = 0.0
        // Slow 8D sweep: 1 full rotation every 8 seconds (~0.125 Hz)
        panStep = 2.0 * PI * 0.125 / sr.toDouble()
        return inputAudioFormat
    }

    override fun onFlush() {
        reverb?.reset()
        lastTrackId = params.trackId
        lastTargetLufs = params.targetLufs
        normalizer.resetForTrack(params.trackLoudnessDb, params.targetLufs)
        bassStateL = 0f
        bassStateR = 0f
        crossStateL = 0f
        crossStateR = 0f
        compEnv = 0f
    }

    override fun onReset() {
        reverb = null
        normalizer.resetForTrack(null, params.targetLufs)
        lastTrackId = ""
        bassStateL = 0f
        bassStateR = 0f
        crossStateL = 0f
        crossStateR = 0f
        compEnv = 0f
        panPhase = 0.0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val format = inputAudioFormat
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        val output = replaceOutputBuffer(input.remaining())
        if (params.meterEnergy) {
            updateRmsEstimate(input, format.encoding)
        }
        if (AudioSpectrum.active) {
            AudioSpectrum.feedBuffer(
                input = input,
                encoding = format.encoding,
                channels = format.channelCount,
                sampleRate = format.sampleRate,
                isFloat = format.encoding == C.ENCODING_PCM_FLOAT,
            )
        }
        if (params.isPassthrough) {
            params.currentGainDb = 0f
            output.put(input)
            output.flip()
            return
        }
        val mono = params.mono
        val balance = params.balance
        val limiter = params.limiter
        val wet = params.reverbWet
        val bass = params.bassBoost
        val normalize = params.normalize
        val targetLufs = params.targetLufs
        val trackId = params.trackId
        val trackLoudness = params.trackLoudnessDb
        if (normalize) {
            if (trackId != lastTrackId) {
                lastTrackId = trackId
                lastTargetLufs = targetLufs
                normalizer.resetForTrack(trackLoudness, targetLufs)
            } else {
                if (targetLufs != lastTargetLufs) {
                    lastTargetLufs = targetLufs
                    normalizer.resetForTrack(trackLoudness, targetLufs)
                } else {
                    normalizer.updateMetadataSeed(trackLoudness, targetLufs)
                }
            }
        }
        val useReverb = wet >= 0.005f
        val activeReverb = if (useReverb) {
            reverb ?: StereoReverbEngine(configuredSampleRate).also { reverb = it }
        } else {
            null
        }
        val useBass = bass >= 0.005f
        val stereoWidth = params.stereoWidth
        val useWidth = abs(stereoWidth - 1f) >= 0.01f
        val crossfeed = params.crossfeed
        val useCrossfeed = crossfeed >= 0.005f
        val nightMode = params.nightMode
        val spatial8d = params.spatial8d
        val useLimiter = limiter || useBass || useReverb || normalize || nightMode || useWidth || useCrossfeed || spatial8d
        val useBalance = abs(balance) >= 0.005f
        val leftBalGain = if (useBalance) (1f - balance.coerceIn(-1f, 1f)).coerceIn(0f, 1f) else 1f
        val rightBalGain = if (useBalance) (1f + balance.coerceIn(-1f, 1f)).coerceIn(0f, 1f) else 1f
        val bassGain = bass * 1.15f
        val alpha = bassAlpha
        val cAlpha = crossAlpha
        val channels = format.channelCount

        if (format.encoding == C.ENCODING_PCM_FLOAT) {
            if (channels == 2) {
                while (input.remaining() >= 8) {
                    var l = input.getFloat()
                    var r = input.getFloat()
                    if (normalize) {
                        val g = normalizer.computeStereoGain(l, r, targetLufs)
                        l *= g
                        r *= g
                    }
                    if (useBass) {
                        bassStateL += alpha * (l - bassStateL)
                        bassStateR += alpha * (r - bassStateR)
                        l += bassStateL * bassGain
                        r += bassStateR * bassGain
                    }
                    if (useWidth) {
                        val mid = (l + r) * 0.5f
                        val side = (l - r) * 0.5f * stereoWidth
                        l = mid + side
                        r = mid - side
                    }
                    if (useCrossfeed) {
                        crossStateL += cAlpha * (l - crossStateL)
                        crossStateR += cAlpha * (r - crossStateR)
                        val feed = crossfeed * 0.35f
                        l = l * (1f - feed * 0.5f) + crossStateR * feed
                        r = r * (1f - feed * 0.5f) + crossStateL * feed
                    }
                    if (spatial8d) {
                        val pan = sin(panPhase).toFloat() * 0.72f
                        panPhase += panStep
                        if (panPhase >= 2.0 * PI) panPhase -= 2.0 * PI
                        val gl = (1f - pan).coerceIn(0.2f, 1.0f)
                        val gr = (1f + pan).coerceIn(0.2f, 1.0f)
                        l *= gl
                        r *= gr
                    }
                    if (activeReverb != null) {
                        activeReverb.processInPlace(l, r, wet)
                        l = activeReverb.outLeft
                        r = activeReverb.outRight
                    }
                    if (nightMode) {
                        val peak = maxOf(abs(l), abs(r))
                        val c = if (peak > compEnv) compAttack else compRelease
                        compEnv += c * (peak - compEnv)
                        l = applyNightModeGain(l, compEnv)
                        r = applyNightModeGain(r, compEnv)
                    }
                    if (mono) {
                        val m = (l + r) * 0.5f
                        l = m
                        r = m
                    }
                    if (useBalance) {
                        l *= leftBalGain
                        r *= rightBalGain
                    }
                    if (useLimiter) {
                        l = softLimitSample(l)
                        r = softLimitSample(r)
                    }
                    output.putFloat(l)
                    output.putFloat(r)
                }
            } else {
                while (input.remaining() >= 4) {
                    var s = input.getFloat()
                    if (normalize) s = normalizer.processMono(s, targetLufs)
                    if (useBass) {
                        bassStateL += alpha * (s - bassStateL)
                        s += bassStateL * bassGain
                    }
                    if (nightMode) {
                        val peak = abs(s)
                        val c = if (peak > compEnv) compAttack else compRelease
                        compEnv += c * (peak - compEnv)
                        s = applyNightModeGain(s, compEnv)
                    }
                    output.putFloat(if (useLimiter) softLimitSample(s) else s)
                }
            }
        } else {
            if (channels == 2) {
                while (input.remaining() >= 4) {
                    var l = input.getShort() / 32768f
                    var r = input.getShort() / 32768f
                    if (normalize) {
                        val g = normalizer.computeStereoGain(l, r, targetLufs)
                        l *= g
                        r *= g
                    }
                    if (useBass) {
                        bassStateL += alpha * (l - bassStateL)
                        bassStateR += alpha * (r - bassStateR)
                        l += bassStateL * bassGain
                        r += bassStateR * bassGain
                    }
                    if (useWidth) {
                        val mid = (l + r) * 0.5f
                        val side = (l - r) * 0.5f * stereoWidth
                        l = mid + side
                        r = mid - side
                    }
                    if (useCrossfeed) {
                        crossStateL += cAlpha * (l - crossStateL)
                        crossStateR += cAlpha * (r - crossStateR)
                        val feed = crossfeed * 0.35f
                        l = l * (1f - feed * 0.5f) + crossStateR * feed
                        r = r * (1f - feed * 0.5f) + crossStateL * feed
                    }
                    if (spatial8d) {
                        val pan = sin(panPhase).toFloat() * 0.72f
                        panPhase += panStep
                        if (panPhase >= 2.0 * PI) panPhase -= 2.0 * PI
                        val gl = (1f - pan).coerceIn(0.2f, 1.0f)
                        val gr = (1f + pan).coerceIn(0.2f, 1.0f)
                        l *= gl
                        r *= gr
                    }
                    if (activeReverb != null) {
                        activeReverb.processInPlace(l, r, wet)
                        l = activeReverb.outLeft
                        r = activeReverb.outRight
                    }
                    if (nightMode) {
                        val peak = maxOf(abs(l), abs(r))
                        val c = if (peak > compEnv) compAttack else compRelease
                        compEnv += c * (peak - compEnv)
                        l = applyNightModeGain(l, compEnv)
                        r = applyNightModeGain(r, compEnv)
                    }
                    if (mono) {
                        val m = (l + r) * 0.5f
                        l = m
                        r = m
                    }
                    if (useBalance) {
                        l *= leftBalGain
                        r *= rightBalGain
                    }
                    if (useLimiter) {
                        l = softLimitSample(l)
                        r = softLimitSample(r)
                    }
                    output.putShort((l * 32768f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                    output.putShort((r * 32768f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                }
            } else {
                while (input.remaining() >= 2) {
                    var s = input.getShort() / 32768f
                    if (normalize) s = normalizer.processMono(s, targetLufs)
                    if (useBass) {
                        bassStateL += alpha * (s - bassStateL)
                        s += bassStateL * bassGain
                    }
                    if (nightMode) {
                        val peak = abs(s)
                        val c = if (peak > compEnv) compAttack else compRelease
                        compEnv += c * (peak - compEnv)
                        s = applyNightModeGain(s, compEnv)
                    }
                    val out = if (useLimiter) softLimitSample(s) else s
                    output.putShort((out * 32768f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                }
            }
        }
        params.currentGainDb = if (normalize) normalizer.currentGainDb else 0f
        output.flip()
    }

    private fun updateRmsEstimate(input: ByteBuffer, encoding: Int) {
        val pos = input.position()
        val limit = input.limit()
        var sumSq = 0.0
        var count = 0
        if (encoding == C.ENCODING_PCM_FLOAT) {
            val step = 16
            var i = pos
            while (i + 4 <= limit) {
                val s = input.getFloat(i).toDouble()
                sumSq += s * s
                count++
                i += step
            }
        } else {
            val step = 8
            var i = pos
            while (i + 2 <= limit) {
                val s = input.getShort(i) / 32768.0
                sumSq += s * s
                count++
                i += step
            }
        }
        if (count > 0) {
            val instant = sqrt(sumSq / count).toFloat().coerceIn(0f, 1f)
            params.rms = params.rms * 0.72f + instant * 0.28f
        }
    }
}
