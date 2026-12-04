package org.ytm.app.playback

import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

/*
 * A 10-band graphic equalizer on everything the app plays, ported from the desktop app's
 * `audio/eq.rs` so both sound the same.
 *
 * The UI sets [EqParams]; [Eq] runs on the playback thread over the samples going to the
 * device. Gains glide to new settings rather than jump, so moving a slider doesn't click,
 * and with every band at 0 dB it hands the samples through untouched.
 */

/** Band centres in Hz, an octave apart. */
internal val EQ_BANDS = floatArrayOf(31.25f, 62.5f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)

/** The bands as the settings and the UI name them, in whole Hz. */
internal val EQ_BAND_HZ = IntArray(EQ_BANDS.size) { EQ_BANDS[it].toInt() }

internal const val EQ_MAX_DB = 12f

/** Ready-made curves, in band order. */
internal val EQ_PRESETS: List<Pair<String, FloatArray>> = listOf(
    "Flat" to FloatArray(10),
    "Bass boost" to floatArrayOf(6f, 5f, 4f, 2f, 0.5f, 0f, 0f, 0f, 0f, 0f),
    "Treble boost" to floatArrayOf(0f, 0f, 0f, 0f, 0f, 0.5f, 2f, 4f, 5f, 6f),
    "Vocal" to floatArrayOf(-2f, -2f, -1f, 0f, 2f, 3f, 3f, 2f, 0f, -1f),
    "Rock" to floatArrayOf(4f, 3f, 2f, 0f, -1f, -1f, 1f, 2f, 3f, 4f),
    "Pop" to floatArrayOf(-1f, 1f, 2f, 3f, 2f, 0f, -1f, -1f, 1f, 1f),
    "Electronic" to floatArrayOf(5f, 4f, 1f, 0f, -2f, 0f, 1f, 2f, 4f, 5f),
    "Acoustic" to floatArrayOf(3f, 3f, 2f, 1f, 1f, 1f, 2f, 3f, 2f, 2f),
    "Classical" to floatArrayOf(3f, 2f, 1f, 0f, 0f, 0f, -1f, 1f, 2f, 3f),
    // Ears lose bass and treble first as it gets quieter: this puts them back.
    "Late night" to floatArrayOf(5f, 4f, 2f, 0f, 0f, 0f, 0f, 1f, 3f, 4f),
)

/**
 * About 1.4 octaves wide. Neighbours overlap, which [eqFit] makes up for: wider and the
 * curve can't zigzag between neighbours, narrower and it ripples between bands.
 */
private const val Q = 1.0

/** Normalized biquad coefficients (a0 = 1). */
internal data class Coefs(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
    /** |H|² at the frequency [phi] is of, in the form that stays accurate down low (RBJ's cookbook). */
    fun power(phi: Double): Double {
        fun half(b0: Double, b1: Double, b2: Double): Double {
            val sum = b0 + b1 + b2
            return sum * sum - phi * (b0 * b1 + b1 * b2 + 4.0 * b0 * b2) + phi * phi * b0 * b2
        }
        return half(b0, b1, b2) / half(1.0, a1, a2)
    }
}

private val IDENTITY = Coefs(1.0, 0.0, 0.0, 0.0, 0.0)

/** How many bands this rate holds: one at or above 0.45 × the rate would go unstable. */
internal fun eqBandsAt(rate: Double): Int = EQ_BANDS.count { it < rate * 0.45 }

/** The peaking filter for band [i] at [db], from the Audio EQ Cookbook (Robert Bristow-Johnson). */
internal fun eqDesign(i: Int, db: Float, rate: Double): Coefs {
    if (i >= eqBandsAt(rate)) return IDENTITY
    val a = 10.0.pow(db / 40.0)
    val w0 = 2.0 * PI * EQ_BANDS[i] / rate
    val sin = sin(w0)
    val cos = cos(w0)
    // The cookbook's width-in-octaves form: it widens the bands near the top, which come
    // out squeezed otherwise and leave a dip between 8 and 16 kHz.
    val alpha = sin * sinh(asinh(1.0 / (2.0 * Q)) * w0 / sin)
    val a0 = 1.0 + alpha / a
    return Coefs((1.0 + alpha * a) / a0, -2.0 * cos / a0, (1.0 - alpha * a) / a0, -2.0 * cos / a0, (1.0 - alpha / a) / a0)
}

internal fun eqDesignAll(gains: FloatArray, rate: Double): Array<Coefs> = Array(EQ_BANDS.size) { eqDesign(it, gains[it], rate) }

/** 4 sin²(w/2) at [f] Hz, which is all [Coefs.power] needs of the frequency. */
private fun phi(f: Double, rate: Double): Double {
    val s = sin(PI * f / rate)
    return 4.0 * s * s
}

/** The curve these filters make together at [f] Hz, in dB. */
internal fun eqCurveDb(coefs: Array<Coefs>, f: Double, rate: Double): Double {
    val p = phi(f, rate)
    var product = 1.0
    for (c in coefs) product *= c.power(p)
    return 10.0 * log10(product)
}

/**
 * The gain each band gets of its own. Neighbours spill into each other, so these are picked
 * so the curve meets every slider, and halfway between two lies about halfway between them
 * (least squares, after Välimäki and Liski, "Accurate cascade graphic equalizer", 2017).
 */
internal fun eqFit(sliders: FloatArray, rate: Double): FloatArray {
    val prototypeDb = 17.0
    // Meeting the sliders counts for more than the points between them.
    val sliderWeight = 30.0
    // A sharp swing, like -12 between two +12s, takes a band about 27 dB of its own.
    val cap = 3.0 * EQ_MAX_DB
    val n = eqBandsAt(rate)
    val out = FloatArray(EQ_BANDS.size)
    if (sliders.all { it == 0f } || n == 0) return out
    // Each band's centre, and the point halfway (on a log scale) to the next.
    fun point(k: Int): Pair<Double, Double> {
        val i = k / 2
        val j = (k + 1) / 2
        return sqrt(EQ_BANDS[i].toDouble() * EQ_BANDS[j]) to (sliders[i] + sliders[j]).toDouble() / 2.0
    }
    // How much a band moves the curve per dB of its own gain is measured at a typical gain
    // first, then again at about the gain it came out with, twice.
    val at = DoubleArray(EQ_BANDS.size) { prototypeDb }
    repeat(3) {
        // The normal equations (BᵀB) x = Bᵀt, B being the per-dB effects.
        val a = Array(EQ_BANDS.size) { DoubleArray(EQ_BANDS.size) }
        val b = DoubleArray(EQ_BANDS.size)
        val coefs = Array(EQ_BANDS.size) { m -> eqDesign(m, at[m].toFloat(), rate) }
        for (k in 0 until 2 * n - 1) {
            val (f, t) = point(k)
            val w = if (k % 2 == 0) sliderWeight else 1.0
            val p = phi(f, rate)
            val row = DoubleArray(EQ_BANDS.size) { m -> if (m < n) 10.0 * log10(coefs[m].power(p)) / at[m] else 0.0 }
            for (i in 0 until n) {
                b[i] += w * row[i] * t
                for (j in 0 until n) a[i][j] += w * row[i] * row[j]
            }
        }
        val x = solve(a, b, n)
        for (m in 0 until n) {
            out[m] = x[m].coerceIn(-cap, cap).toFloat()
            // Cuts are boosts mirrored, so the shape only depends on how big the gain is.
            at[m] = abs(x[m]).coerceIn(1.0, cap)
        }
    }
    return out
}

/** `a x = b` for the first [n] rows, by elimination with partial pivoting. */
private fun solve(a: Array<DoubleArray>, b: DoubleArray, n: Int): DoubleArray {
    for (c in 0 until n) {
        val p = (c until n).maxByOrNull { abs(a[it][c]) } ?: c
        a[c] = a[p].also { a[p] = a[c] }
        b[c] = b[p].also { b[p] = b[c] }
        for (r in c + 1 until n) {
            val k = a[r][c] / a[c][c]
            for (j in c until n) a[r][j] -= k * a[c][j]
            b[r] -= k * b[c]
        }
    }
    val x = DoubleArray(EQ_BANDS.size)
    for (c in n - 1 downTo 0) {
        var sum = 0.0
        for (j in c + 1 until n) sum += a[c][j] * x[j]
        x[c] = (b[c] - sum) / a[c][c]
    }
    return x
}

/**
 * How far to turn everything down at [rate] so the loudest point of the curve the filters at
 * [gains] make stays under 0 dB, for a steady tone.
 */
internal fun eqHeadroomDb(gains: FloatArray, rate: Double): Float {
    val coefs = eqDesignAll(gains, rate)
    fun db(f: Double) = eqCurveDb(coefs, f, rate)
    // ~1/20 octave apart from 10 Hz to Nyquist, then each rise found to its top between its
    // neighbours: near Nyquist a band can peak sharper than the spacing.
    val grid = DoubleArray(241) { k -> 10.0 * (rate / 20.0).pow(k / 240.0) }
    val dbs = DoubleArray(241) { db(grid[it]) }
    fun around(k: Int): Double {
        var lo = grid[max(k - 1, 0)]
        var hi = grid[min(k + 1, 240)]
        repeat(40) {
            val a = lo + (hi - lo) / 3.0
            val b = hi - (hi - lo) / 3.0
            if (db(a) < db(b)) lo = a else hi = b
        }
        return max(db(lo), dbs[k])
    }
    var peak = max(db(0.0), 0.0)
    for (k in 0..240) {
        peak = max(peak, dbs[k])
        // Rising into it on the left, so a flat stretch is searched once.
        if ((k == 0 || dbs[k - 1] < dbs[k]) && (k == 240 || dbs[k + 1] <= dbs[k])) peak = max(peak, around(k))
    }
    // A little over, to be safe.
    return if (peak > 0.0) -(peak + 0.1).toFloat() else 0f
}

/** [a] to [b] by [t], landing on [b] exactly. */
private fun lerp(a: Float, b: Float, t: Float): Float = if (t >= 1f) b else a + (b - a) * t

/** What the UI wants, read by the playback thread. */
internal class EqParams {
    class Settings(val on: Boolean, val gains: FloatArray, val noClip: Boolean)

    private val current = AtomicReference(Settings(false, FloatArray(EQ_BANDS.size), true))
    val settings: Settings get() = current.get()

    fun set(on: Boolean, gains: FloatArray, noClip: Boolean = true) {
        current.set(Settings(on, FloatArray(EQ_BANDS.size) { gains[it].coerceIn(-EQ_MAX_DB, EQ_MAX_DB) }, noClip))
    }
}

/** Settings are looked at, and gains moved, this many times a second. */
private const val BLOCKS_PER_SEC = 1500.0
/** How far the level moves per block at most: 12 dB takes ~30 ms, quick but without a click. */
private const val STEP_DB = 0.25f
/** How far a band moves per block at most: 12 dB takes ~160 ms. */
private const val MOVE_DB = 0.05f
/** Blocks (~50 ms) the level waits after the filters move, for them to ring out. */
private const val SETTLE = 75

/** The equalizer itself, for one output format. */
internal class Eq(private val params: EqParams, rate: Int, channels: Int) {
    private val rate = max(rate, 1).toDouble()
    /** Frames per block. */
    val block = max((this.rate / BLOCKS_PER_SEC).roundToInt(), 1)
    private var seen: EqParams.Settings? = null
    // A change glides from `from` to `target`, `step` of `steps` blocks along: the level goes
    // down to `floor` over the first `down`, the filters move over the next `moving`, then
    // after SETTLE the level goes up to `targetPre`.
    private var from = FloatArray(EQ_BANDS.size)
    private var fromPre = 0f
    private var target = FloatArray(EQ_BANDS.size)
    private var targetPre = 0f
    private var floor = 0f
    private var down = 0
    private var moving = 0
    internal var step = 0
    internal var steps = 0
    internal val gains = FloatArray(EQ_BANDS.size)
    internal var pre = 0f
    /** `pre` as a factor, which it ramps to by `preRamp` a frame over a block. */
    private var preGain = 1.0
    private var preRamp = 0.0
    private val coefs = Array(EQ_BANDS.size) { IDENTITY }
    /** Per channel, per band: the filter's two delays. */
    private val state = Array(max(channels, 1)) { Array(EQ_BANDS.size) { DoubleArray(2) } }
    private var frame = 0
    /** False while every gain is 0 dB and the filters have rung out: samples pass as they are. */
    internal var active = false

    init {
        // Opened mid-song, it starts at the settings rather than gliding up to them.
        read()
        step = steps
        target.copyInto(gains)
        pre = targetPre
        preGain = 10.0.pow(pre / 20.0)
        for (i in coefs.indices) coefs[i] = eqDesign(i, gains[i], this.rate)
        active = gains.any { it != 0f } || pre != 0f
    }

    /** Takes the settings, and starts gliding to them from wherever things are now. */
    private fun read() {
        val p = params.settings
        seen = p
        val sliders = if (p.on) p.gains else FloatArray(EQ_BANDS.size)
        target = eqFit(sliders, rate)
        targetPre = if (p.noClip) eqHeadroomDb(target, rate) else 0f
        from = gains.copyOf()
        fromPre = pre
        var far = 0f
        for (i in EQ_BANDS.indices) far = max(far, abs(target[i] - from[i]))
        floor = min(fromPre, targetPre)
        if (p.noClip) {
            // Partway, the curve can peak higher than at either end, so the level makes room
            // for the loudest of a few points along the way, and for how far moving filters
            // throw a low tone past it.
            var room = targetPre
            for (k in 1 until 8) {
                val partway = FloatArray(EQ_BANDS.size) { lerp(from[it], target[it], k / 8f) }
                room = min(room, eqHeadroomDb(partway, rate))
            }
            // Taken from what's needed, not from where the level is, so a drag restarting
            // this every few blocks doesn't sink it further each time.
            floor = min(floor, room - min(far * 0.06f, 1f))
        }
        fun stepsFor(db: Float) = ceil(db / STEP_DB).toInt()
        down = stepsFor(fromPre - floor)
        moving = ceil(far / MOVE_DB).toInt()
        step = 0
        steps = down + moving + SETTLE + stepsFor(targetPre - floor)
    }

    /** How far along the stretch of [len] blocks starting after [start] this is. */
    private fun along(start: Int, len: Int): Float =
        if (step >= start + len) 1f else max(step - start, 0).toFloat() / max(len, 1)

    /** Once a block: take new settings, and move everything a step towards them. */
    private fun update() {
        // The last block's ramp has arrived; land on it exactly.
        if (preRamp != 0.0) {
            preGain = 10.0.pow(pre / 20.0)
            preRamp = 0.0
        }
        if (params.settings !== seen) read()
        if (step < steps) {
            step++
            val t = along(down, moving)
            for (i in EQ_BANDS.indices) {
                val g = lerp(from[i], target[i], t)
                if (g != gains[i]) {
                    gains[i] = g
                    coefs[i] = eqDesign(i, g, rate)
                }
            }
            // The level is down to the floor before the filters move and stays there until
            // they're done and rung out, so there's room for the curve all the way.
            val p = if (step <= down) lerp(fromPre, floor, along(0, down))
                else lerp(floor, targetPre, along(down + moving + SETTLE, steps - down - moving - SETTLE))
            if (p != pre) {
                pre = p
                preRamp = (10.0.pow(p / 20.0) - preGain) / block
            }
            active = true
        }
        if (active) {
            // Silence (pause) would otherwise ring the delays down into denormals.
            var ringing = false
            for (channel in state) for (d in channel) for (k in 0..1) {
                if (abs(d[k]) < 1e-20) d[k] = 0.0
                ringing = ringing || abs(d[k]) > 1e-9
            }
            // Flat filters let the delays die away on their own; once they have, skip it all.
            if (!ringing && step == steps && pre == 0f && preRamp == 0.0 && gains.all { it == 0f }) {
                active = false
                for (channel in state) for (d in channel) d.fill(0.0)
            }
        }
    }

    /** One sample for [channel] (samples come interleaved, channel 0 first). */
    fun process(s: Float, channel: Int): Float {
        if (channel == 0) {
            if (frame % block == 0) update()
            frame = (frame + 1) % (block * 1_000_000)
            preGain += preRamp
        }
        if (!active) return s
        val delays = state.getOrNull(channel) ?: return s
        var x = s * preGain
        for (i in coefs.indices) {
            val d = delays[i]
            // A flat band that has rung out would hand `x` back as it is.
            if (gains[i] == 0f && d[0] == 0.0 && d[1] == 0.0) continue
            val c = coefs[i]
            // Transposed direct form II.
            val y = c.b0 * x + d[0]
            d[0] = c.b1 * x - c.a1 * y + d[1]
            d[1] = c.b2 * x - c.a2 * y
            x = y
        }
        // A broken sample would stay in the delays for good: start them over.
        val y = x.toFloat()
        if (!y.isFinite()) {
            for (d in delays) d.fill(0.0)
            return 0f
        }
        return y
    }

    /** Forgets what the filters hold, after a seek, so the old song doesn't ring into the new spot. */
    fun clear() {
        for (channel in state) for (d in channel) d.fill(0.0)
    }
}
