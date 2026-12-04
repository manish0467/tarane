package org.ytm.app.playback

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The desktop app's `audio/eq.rs` tests, so both equalizers keep sounding the same. */
class GraphicEqTest {
    private fun eq(on: Boolean, gains: FloatArray, noClip: Boolean, rate: Int, channels: Int = 1): Pair<Eq, EqParams> {
        val p = EqParams()
        p.set(on, gains, noClip)
        return Eq(p, rate, channels) to p
    }

    private fun preset(name: String) = EQ_PRESETS.first { it.first == name }.second
    private val bass get() = preset("Bass boost")

    /** Peak level of a sine at [f] through [eq], after it has settled. */
    private fun gainAt(eq: Eq, f: Double, rate: Double): Double {
        val n = rate.toInt()
        var peak = 0.0
        for (k in 0 until n) {
            val y = eq.process((sin(2.0 * PI * f * k / rate) * 0.25).toFloat(), 0).toDouble()
            if (k > n / 2) peak = max(peak, abs(y))
        }
        return 20.0 * log10(peak / 0.25)
    }

    @Test
    fun aBandBoostsItsOwnFrequency() {
        val g = FloatArray(10).also { it[5] = 6f }
        val (e, _) = eq(true, g, false, 48_000)
        assertTrue(abs(gainAt(e, 1000.0, 48_000.0) - 6.0) < 0.3)
        assertTrue(abs(gainAt(e, 100.0, 48_000.0)) < 0.3)
    }

    @Test
    fun theCurveMeetsTheSliders() {
        val cases = EQ_PRESETS.map { it.second }.toMutableList()
        // Every mix of sliders all the way up or down: the hardest shapes.
        for (m in 0 until 1024) cases += FloatArray(10) { i -> if ((m shr i) and 1 == 1) EQ_MAX_DB else -EQ_MAX_DB }
        cases += floatArrayOf(0f, 0f, 0f, 0f, 0f, EQ_MAX_DB, -EQ_MAX_DB, EQ_MAX_DB, 5f, 6f)
        var seed = 1
        repeat(200) {
            cases += FloatArray(10) {
                seed = seed * 1_664_525 + 1_013_904_223
                ((seed ushr 8) % 49) / 2f - EQ_MAX_DB
            }
        }
        for (rate in listOf(8_000.0, 22_050.0, 44_100.0, 48_000.0, 96_000.0)) {
            var worst = 0.0
            for (s in cases) {
                val coefs = eqDesignAll(eqFit(s, rate), rate)
                for (i in 0 until eqBandsAt(rate)) worst = max(worst, abs(eqCurveDb(coefs, EQ_BANDS[i].toDouble(), rate) - s[i]))
            }
            assertTrue("$rate: off by $worst dB", worst < 0.1)
        }
    }

    @Test
    fun theTopBandsDontLeaveADipBetweenThem() {
        for (rate in listOf(44_100.0, 48_000.0)) {
            val coefs = eqDesignAll(eqFit(FloatArray(10) { EQ_MAX_DB }, rate), rate)
            val mid = eqCurveDb(coefs, sqrt(8_000.0 * 16_000.0), rate)
            assertTrue("$rate: $mid", abs(mid - EQ_MAX_DB) < 0.5)
        }
    }

    @Test
    fun headroomMatchesTheLoudestPoint() {
        assertEquals(0f, eqHeadroomDb(FloatArray(10), 48_000.0))
        assertTrue(eqHeadroomDb(eqFit(FloatArray(10) { -6f }, 48_000.0), 48_000.0) >= -0.2f)
        val h = eqHeadroomDb(eqFit(bass, 48_000.0), 48_000.0)
        assertTrue("$h", h < -6f && h > -7.5f)
    }

    @Test
    fun aLoudLowToneStaysUnderFullScaleThroughAChange() {
        val flip = floatArrayOf(12f, -12f, 12f, 12f, 12f, -12f, 12f, 12f, -12f, 12f)
        val other = floatArrayOf(12f, 12f, 12f, -12f, -12f, -12f, -12f, -12f, -12f, -12f)
        val cases = listOf(
            Triple(flip, other, 31.25 to 48_000), Triple(other, flip, 31.25 to 48_000),
            Triple(preset("Classical"), bass, 62.5 to 48_000), Triple(bass, FloatArray(10), 62.5 to 48_000),
            Triple(FloatArray(10) { -12f }, FloatArray(10), 12.0 to 44_100),
        )
        for ((from, to, tone) in cases) for (on in listOf(true, false)) {
            val (f, rate) = tone
            val (e, p) = eq(true, from, true, rate)
            val w = 2.0 * PI * f / rate
            var k = 0
            repeat(rate) { e.process(sin(w * k++).toFloat(), 0) }
            p.set(on, to, true)
            var peak = 0f
            repeat(rate * 2) { peak = max(peak, abs(e.process(sin(w * k++).toFloat(), 0))) }
            assertTrue("${from.toList()} to ${to.toList()} ($on) at $f Hz: $peak", peak <= 1.0001f)
        }
    }

    @Test
    fun theLevelMakesRoomBeforeBoostsAndTakesItBackAfter() {
        val (e, p) = eq(true, FloatArray(10), true, 48_000)
        val sharp = floatArrayOf(-12f, -12f, 12f, 12f, -12f, 12f, -12f, -12f, -12f, 12f)
        val flipped = sharp.copyOf().also { it[4] = 12f }
        for ((from, to) in listOf(FloatArray(10) to bass, bass to FloatArray(10), bass to preset("Treble boost"), sharp to flipped)) {
            p.set(true, from, true)
            repeat(48_000) { e.process(0f, 0) }
            p.set(true, to, true)
            for (k in 0 until 24_000) {
                e.process(0f, 0)
                if (k % e.block == 1) assertTrue("$k: ${e.pre}", e.pre <= eqHeadroomDb(e.gains, 48_000.0) + 0.05f)
            }
            val fitted = eqFit(to, 48_000.0)
            assertArrayEquals(fitted, e.gains, 0f)
            assertEquals(eqHeadroomDb(fitted, 48_000.0), e.pre)
        }
    }

    @Test
    fun reachingFlatOrOffGlidesToPassingSamplesThroughWithoutAClick() {
        val g = FloatArray(10).also { it[0] = 6f; it[5] = 6f }
        for ((on, noClip) in listOf(true to false, false to true)) {
            val (e, p) = eq(true, g, noClip, 48_000)
            p.set(on, if (on) FloatArray(10) else g, noClip)
            val w = 2.0 * PI * 1000.0 / 48_000.0
            val y = DoubleArray(3)
            for (k in 0 until 48_000) {
                y[0] = y[1]; y[1] = y[2]; y[2] = e.process((sin(w * k) * 0.5).toFloat(), 0).toDouble()
                if (k > 2) assertTrue("$on: click at $k", abs(y[2] - 2.0 * y[1] + y[0]) < 0.5 * 2.0 * w * w * 1.05)
            }
            assertFalse(e.active)
            assertEquals(0.3f, e.process(0.3f, 0))
        }
    }

    @Test
    fun aBrokenSampleDoesntStick() {
        val (e, _) = eq(true, bass, false, 48_000)
        assertEquals(0f, e.process(Float.NaN, 0))
        assertTrue((0 until 1000).all { e.process(sin(it * 0.1f), 0).isFinite() })
    }

    @Test
    fun bandsPastWhatTheRateHoldsAreLeftOut() {
        val g = FloatArray(10).also { it[9] = 12f }
        val (e, _) = eq(true, g, true, 22_050)
        assertEquals(9, eqBandsAt(22_050.0))
        assertArrayEquals(FloatArray(10), e.gains, 0f)
        assertEquals(0.3f, e.process(0.3f, 0))
    }

    @Test
    fun aDeviceOpenedMidSongStartsAtTheSettings() {
        val (e, _) = eq(true, bass, true, 48_000)
        assertArrayEquals(eqFit(bass, 48_000.0), e.gains, 0f)
        assertEquals(eqHeadroomDb(e.gains, 48_000.0), e.pre)
        assertEquals(e.steps, e.step)
    }

    @Test
    fun channelsKeepToThemselves() {
        val (e, _) = eq(true, bass, true, 48_000, channels = 2)
        for (k in 0 until 4_800) {
            e.process(sin(k * 0.05f), 0)
            assertEquals("$k", 0f, e.process(0f, 1))
        }
    }
}
