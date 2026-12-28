package org.ytm.app.core

import kotlin.math.roundToInt

/**
 * A curated offline headphone / IEM EQ target curve inspired by the MIT-licensed AutoEq project,
 * mapped directly onto Tarane's 10-band equalizer (31 Hz .. 16 kHz, values in dB).
 */
data class AutoEqProfile(
    val id: String,
    val name: String,
    val brand: String,
    val kind: String, // "Over-ear", "In-ear", "TWS"
    /** 10-band gain values in dB matching [BANDS]. */
    val gainsDb: List<Float>,
) {
    /** Gain in hundredths of a dB (Android Equalizer / EqAudioProcessor units). */
    fun gainHundredths(hz: Int): Int {
        val exact = BANDS.indexOf(hz)
        if (exact >= 0 && exact < gainsDb.size) {
            return (gainsDb[exact] * 100f).roundToInt().coerceIn(-1500, 1500)
        }
        // Log-frequency linear interpolation for non-standard device band frequencies
        val logHz = kotlin.math.ln(hz.coerceAtLeast(20).toDouble())
        for (i in 0 until BANDS.lastIndex) {
            val lo = BANDS[i]
            val hi = BANDS[i + 1]
            if (hz in lo..hi) {
                val t = ((logHz - kotlin.math.ln(lo.toDouble())) /
                    (kotlin.math.ln(hi.toDouble()) - kotlin.math.ln(lo.toDouble()))).toFloat()
                val g = gainsDb[i] + (gainsDb[i + 1] - gainsDb[i]) * t
                return (g * 100f).roundToInt().coerceIn(-1500, 1500)
            }
        }
        val edge = if (hz < BANDS.first()) gainsDb.first() else gainsDb.last()
        return (edge * 100f).roundToInt().coerceIn(-1500, 1500)
    }

    companion object {
        val BANDS = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    }
}

object AutoEqLibrary {
    val profiles: List<AutoEqProfile> = listOf(
        AutoEqProfile("sony-wh1000xm5", "WH-1000XM5", "Sony", "Over-ear", listOf(-2.5f, -3.5f, -3.0f, -1.5f, 0.5f, 1.0f, 1.5f, 2.0f, 1.5f, 0.5f)),
        AutoEqProfile("sony-wh1000xm4", "WH-1000XM4", "Sony", "Over-ear", listOf(-2.0f, -4.0f, -3.5f, -1.0f, 1.0f, 1.5f, 2.0f, 2.5f, 1.5f, 0.5f)),
        AutoEqProfile("sony-wf1000xm5", "WF-1000XM5", "Sony", "TWS", listOf(-1.0f, -1.5f, -1.0f, -0.5f, 0.5f, 1.0f, 1.5f, 2.5f, 2.0f, 1.0f)),
        AutoEqProfile("sony-wf1000xm4", "WF-1000XM4", "Sony", "TWS", listOf(-1.5f, -2.0f, -1.5f, 0.0f, 0.5f, 1.0f, 2.0f, 3.0f, 2.5f, 1.5f)),
        AutoEqProfile("apple-airpods-pro-2", "AirPods Pro 2", "Apple", "TWS", listOf(0.5f, -0.5f, -1.0f, -0.5f, 0.5f, 1.0f, 0.5f, 1.0f, 1.5f, 0.5f)),
        AutoEqProfile("apple-airpods-pro-1", "AirPods Pro", "Apple", "TWS", listOf(1.5f, 0.5f, -0.5f, -0.5f, 0.5f, 1.0f, 1.0f, 1.5f, 2.0f, 1.0f)),
        AutoEqProfile("apple-airpods-max", "AirPods Max", "Apple", "Over-ear", listOf(-1.0f, -1.5f, -1.0f, 0.0f, 0.5f, 0.5f, 2.0f, 2.5f, 1.0f, 0.5f)),
        AutoEqProfile("bose-qc-ultra", "QuietComfort Ultra", "Bose", "Over-ear", listOf(-2.0f, -3.0f, -2.0f, -0.5f, 0.5f, 1.0f, 1.5f, 1.5f, 1.0f, 0.5f)),
        AutoEqProfile("bose-qc45", "QuietComfort 45", "Bose", "Over-ear", listOf(-1.5f, -2.0f, -1.5f, 0.0f, 0.5f, 1.0f, 1.0f, -1.0f, -0.5f, 0.5f)),
        AutoEqProfile("senn-hd600", "HD 600", "Sennheiser", "Over-ear", listOf(4.5f, 3.0f, 1.0f, -0.5f, 0.0f, 0.0f, -0.5f, -1.0f, 0.5f, 1.5f)),
        AutoEqProfile("senn-hd650", "HD 650 / HD 6XX", "Sennheiser", "Over-ear", listOf(4.5f, 3.0f, 0.5f, -1.0f, -0.5f, 0.0f, 0.0f, 0.5f, 1.5f, 2.0f)),
        AutoEqProfile("senn-momentum4", "Momentum 4", "Sennheiser", "Over-ear", listOf(-2.0f, -3.0f, -2.0f, -0.5f, 1.0f, 1.0f, 1.5f, 1.5f, 0.5f, 0.5f)),
        AutoEqProfile("senn-ie200", "IE 200", "Sennheiser", "In-ear", listOf(1.0f, 0.5f, -0.5f, -0.5f, 0.0f, 0.5f, 1.0f, 0.5f, -1.0f, 0.0f)),
        AutoEqProfile("moondrop-chu2", "Chu II", "Moondrop", "In-ear", listOf(0.5f, -0.5f, -1.0f, -0.5f, 0.0f, 0.5f, 0.5f, 0.0f, -0.5f, 0.5f)),
        AutoEqProfile("moondrop-aria2", "Aria 2", "Moondrop", "In-ear", listOf(1.0f, 0.0f, -0.5f, -0.5f, 0.0f, 0.5f, 0.5f, 0.0f, 0.5f, 0.5f)),
        AutoEqProfile("moondrop-blessing3", "Blessing 3", "Moondrop", "In-ear", listOf(1.5f, 0.5f, 0.0f, -0.5f, 0.0f, 0.0f, 0.5f, 0.5f, 0.0f, -0.5f)),
        AutoEqProfile("truthear-zero-red", "Zero: RED", "Truthear", "In-ear", listOf(1.0f, 0.5f, 0.0f, -0.5f, 0.0f, 0.0f, 0.5f, 0.5f, 0.5f, 0.5f)),
        AutoEqProfile("truthear-hexa", "Hexa", "Truthear", "In-ear", listOf(2.0f, 1.0f, 0.5f, 0.0f, 0.0f, 0.0f, 0.0f, 0.5f, 0.5f, 0.0f)),
        AutoEqProfile("tangzu-waner", "Wan'er S.G", "Tangzu", "In-ear", listOf(1.0f, 0.0f, -0.5f, -0.5f, 0.0f, 0.5f, 0.0f, 0.5f, 1.0f, 1.0f)),
        AutoEqProfile("7hz-zero2", "7Hz x Crinacle Zero:2", "7Hz", "In-ear", listOf(0.5f, -0.5f, -0.5f, 0.0f, 0.0f, 0.5f, 0.5f, 1.0f, 0.5f, 0.5f)),
        AutoEqProfile("samsung-buds2-pro", "Galaxy Buds2 Pro", "Samsung", "TWS", listOf(-0.5f, -1.0f, -0.5f, 0.0f, 0.5f, 0.5f, 0.5f, -0.5f, -1.0f, 0.5f)),
        AutoEqProfile("samsung-buds3-pro", "Galaxy Buds3 Pro", "Samsung", "TWS", listOf(-1.0f, -1.5f, -1.0f, 0.0f, 0.5f, 1.0f, 1.0f, 0.5f, 0.0f, 0.5f)),
        AutoEqProfile("nothing-ear", "Ear (2024)", "Nothing", "TWS", listOf(-2.0f, -2.5f, -1.5f, 0.0f, 0.5f, 1.0f, 1.5f, 1.0f, 0.5f, 0.0f)),
        AutoEqProfile("oneplus-buds-pro2", "Buds Pro 2", "OnePlus", "TWS", listOf(-2.5f, -3.0f, -1.5f, 0.0f, 1.0f, 1.5f, 1.5f, 0.5f, 0.0f, 0.0f)),
        AutoEqProfile("ath-m50x", "ATH-M50x", "Audio-Technica", "Over-ear", listOf(1.0f, -1.5f, -2.0f, -0.5f, 1.0f, 1.5f, 1.5f, 0.5f, -1.5f, 0.5f)),
        AutoEqProfile("beyer-dt770", "DT 770 Pro (80Ω)", "Beyerdynamic", "Over-ear", listOf(1.0f, 0.0f, -1.0f, 0.5f, 1.0f, 1.5f, 2.0f, -1.5f, -3.0f, -1.0f)),
        AutoEqProfile("beyer-dt990", "DT 990 Pro", "Beyerdynamic", "Over-ear", listOf(2.5f, 1.0f, -1.5f, -1.0f, 0.5f, 1.5f, 1.5f, -2.5f, -4.0f, -2.0f)),
        AutoEqProfile("koss-ksc75", "KSC75", "Koss", "On-ear", listOf(5.0f, 3.5f, 1.5f, 0.0f, 0.0f, 0.0f, -0.5f, 0.0f, 0.5f, 1.5f)),
        AutoEqProfile("jbl-tune770nc", "Tune 770NC", "JBL", "Over-ear", listOf(-1.5f, -2.0f, -1.0f, 0.0f, 0.5f, 1.0f, 1.5f, 1.0f, 0.5f, 0.5f)),
        AutoEqProfile("soundcore-q45", "Space Q45", "Soundcore", "Over-ear", listOf(-2.0f, -2.5f, -1.5f, 0.0f, 1.0f, 1.5f, 1.5f, -1.0f, -2.0f, 0.0f)),
    )

    fun search(query: String): List<AutoEqProfile> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return profiles
        val tokens = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return profiles.filter { p ->
            val hay = "${p.brand} ${p.name} ${p.kind}".lowercase()
            tokens.all { it in hay }
        }
    }
}
