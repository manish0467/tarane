package org.ytm.app.playback

import org.ytm.app.core.EqualizerBand
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.PlaybackPreferences

/**
 * The app's own 10-band equalizer (the desktop app's), in place of Android's system one:
 * that one differs from phone to phone, has 5 bands on most and none on some.
 */
internal class SessionEqualizer(private val music: MusicRepository) {
    val params = EqParams()

    init {
        // Gains are stored in hundredths of a dB (millibels), as the system equalizer took them.
        val range = (EQ_MAX_DB * 100).toInt()
        music.equalizerBands.value = EQ_BAND_HZ.map { EqualizerBand(it, -range, range) }
    }

    fun apply(preferences: PlaybackPreferences) {
        val gains = FloatArray(EQ_BANDS.size) { (preferences.bandLevels[EQ_BAND_HZ[it]] ?: 0) / 100f }
        params.set(preferences.equalizer, gains)
    }

    fun release() {
        music.equalizerBands.value = emptyList()
    }
}
