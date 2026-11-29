package org.ytm.app.playback

import android.media.audiofx.Equalizer
import android.util.Log
import org.ytm.app.core.EqualizerBand
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.PlaybackPreferences

internal class SessionEqualizer(private val music: MusicRepository) {
    private var effect: Equalizer? = null
    private var bands = emptyList<EqualizerBand>()

    fun bind(sessionId: Int) {
        release()
        if (sessionId <= 0) return
        try {
            val eq = Equalizer(0, sessionId)
            effect = eq
            val range = eq.bandLevelRange
            bands = List(eq.numberOfBands.toInt()) { index ->
                EqualizerBand(eq.getCenterFreq(index.toShort()) / 1000, range[0].toInt(), range[1].toInt())
            }
            music.equalizerBands.value = bands
            apply(music.settings.current)
        } catch (e: RuntimeException) {
            unavailable(e)
        }
    }

    fun apply(preferences: PlaybackPreferences) {
        val eq = effect ?: return
        try {
            if (preferences.equalizer) {
                bands.forEachIndexed { index, band ->
                    val gain = (preferences.bandLevels[band.frequencyHz] ?: 0).coerceIn(band.minLevel, band.maxLevel)
                    eq.setBandLevel(index.toShort(), gain.toShort())
                }
            }
            if (eq.enabled != preferences.equalizer) {
                check(eq.setEnabled(preferences.equalizer) == android.media.audiofx.AudioEffect.SUCCESS)
            }
        } catch (e: RuntimeException) {
            unavailable(e)
        }
    }

    private fun unavailable(error: RuntimeException) {
        Log.w("YtmApp", "Equalizer unavailable: ${error.javaClass.simpleName}")
        release()
    }

    fun release() {
        effect?.release()
        effect = null
        bands = emptyList()
        music.equalizerBands.value = bands
    }
}
