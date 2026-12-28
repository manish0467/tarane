package org.ytm.app.playback

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import org.ytm.app.core.AudioOutputProfile
import org.ytm.app.core.EqualizerBand
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.PlaybackPreferences

internal fun classifyAudioOutput(deviceTypes: Iterable<Int>): AudioOutputProfile {
    var hasWired = false
    for (type in deviceTypes) {
        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        ) {
            return AudioOutputProfile.BLUETOOTH
        }
        if (type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            type == AudioDeviceInfo.TYPE_USB_DEVICE
        ) {
            hasWired = true
        }
    }
    return if (hasWired) AudioOutputProfile.WIRED else AudioOutputProfile.SPEAKER
}

internal fun detectAudioOutput(audioManager: AudioManager?): AudioOutputProfile {
    val devices = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) ?: return AudioOutputProfile.SPEAKER
    return classifyAudioOutput(devices.map { it.type })
}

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

    fun apply(preferences: PlaybackPreferences, output: AudioOutputProfile = music.activeAudioOutput.value) {
        val levels = preferences.activeBandLevels(output)
        val gains = FloatArray(EQ_BANDS.size) { (levels[EQ_BAND_HZ[it]] ?: 0) / 100f }
        params.set(preferences.equalizer, gains)
    }

    fun release() {
        music.equalizerBands.value = emptyList()
    }
}
