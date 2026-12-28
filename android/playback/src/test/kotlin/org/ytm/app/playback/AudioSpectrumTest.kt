package org.ytm.app.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AudioSpectrumTest {

    @Test
    fun spectrumDistinguishesBassAndTrebleAndZerosSilence() {
        val sr = 48_000
        val n = 256

        // Silence -> all zeros
        val (silentBands, silentBass) = AudioSpectrum.computeSpectrumBands(FloatArray(n), n, sr)
        assertEquals(AudioSpectrum.BAND_COUNT, silentBands.size)
        assertEquals(0f, silentBass, 1e-4f)
        assertTrue(silentBands.all { it == 0f })

        // 120 Hz bass sine -> low bands dominate
        val bassSamples = FloatArray(n) { i -> (sin(2.0 * PI * 120.0 * i / sr) * 0.8).toFloat() }
        val (bassBands, bassEnergy) = AudioSpectrum.computeSpectrumBands(bassSamples, n, sr)
        val lowAvg = bassBands.take(4).average()
        val highAvg = bassBands.takeLast(4).average()
        assertTrue("Expected strong bass energy ($bassEnergy)", bassEnergy > 0.3f)
        assertTrue("Expected low bands ($lowAvg) > high bands ($highAvg)", lowAvg > highAvg)

        // 5000 Hz treble sine -> upper bands dominate
        val trebleSamples = FloatArray(n) { i -> (sin(2.0 * PI * 5000.0 * i / sr) * 0.8).toFloat() }
        val (trebleBands, _) = AudioSpectrum.computeSpectrumBands(trebleSamples, n, sr)
        val tLow = trebleBands.take(4).average()
        val tHigh = trebleBands.takeLast(5).average()
        assertTrue("Expected high bands ($tHigh) > low bands ($tLow)", tHigh > tLow)
    }
}
