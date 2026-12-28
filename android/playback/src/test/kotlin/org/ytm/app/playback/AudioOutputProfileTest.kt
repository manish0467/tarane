package org.ytm.app.playback

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ytm.app.core.AudioOutputProfile
import org.ytm.app.core.PlaybackPreferences

class AudioOutputProfileTest {
    @Test
    fun classifiesSpeakerWiredAndBluetoothRoutes() {
        assertEquals(AudioOutputProfile.SPEAKER, classifyAudioOutput(emptyList()))
        assertEquals(AudioOutputProfile.SPEAKER, classifyAudioOutput(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)))
        assertEquals(
            AudioOutputProfile.WIRED,
            classifyAudioOutput(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_WIRED_HEADPHONES)),
        )
        assertEquals(
            AudioOutputProfile.WIRED,
            classifyAudioOutput(listOf(AudioDeviceInfo.TYPE_USB_HEADSET)),
        )
        assertEquals(
            AudioOutputProfile.BLUETOOTH,
            classifyAudioOutput(listOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)),
        )
        assertEquals(
            AudioOutputProfile.BLUETOOTH,
            classifyAudioOutput(listOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)),
        )
    }

    @Test
    fun activeBandLevelsSwitchesBetweenGlobalAndPerDeviceCurves() {
        val global = mapOf(62 to 400, 1000 to -200)
        val bt = mapOf(62 to 600, 16000 to 300)
        val prefsGlobal = PlaybackPreferences(
            equalizer = true,
            bandLevels = global,
            eqPerDevice = false,
            deviceBandLevels = mapOf(AudioOutputProfile.BLUETOOTH to bt),
        )
        assertEquals(global, prefsGlobal.activeBandLevels(AudioOutputProfile.BLUETOOTH))
        assertEquals(global, prefsGlobal.activeBandLevels(AudioOutputProfile.SPEAKER))

        val prefsPerDevice = prefsGlobal.copy(eqPerDevice = true)
        assertEquals(bt, prefsPerDevice.activeBandLevels(AudioOutputProfile.BLUETOOTH))
        assertEquals(emptyMap<Int, Int>(), prefsPerDevice.activeBandLevels(AudioOutputProfile.SPEAKER))
    }

    @Test
    fun stereoDspHandlesMonoBalanceAndSoftLimiter() {
        val (ml, mr) = processStereoDsp(0.8f, 0.2f, mono = true, balance = 0f, limiter = false)
        assertEquals(0.5f, ml, 1e-5f)
        assertEquals(0.5f, mr, 1e-5f)

        val (bl, br) = processStereoDsp(0.6f, 0.6f, mono = false, balance = 1f, limiter = false)
        assertEquals(0f, bl, 1e-5f)
        assertEquals(0.6f, br, 1e-5f)

        val soft = softLimitSample(1.05f)
        assert(soft > 0.92f && soft < 1.0f)
        val hard = softLimitSample(2.5f)
        assert(hard > 0.99f && hard <= 1.0f)
        assertEquals(0.5f, softLimitSample(0.5f), 1e-6f)
    }
}
