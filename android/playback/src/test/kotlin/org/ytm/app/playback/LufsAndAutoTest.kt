package org.ytm.app.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ytm.app.core.AccountProfile
import org.ytm.app.core.ProfileProvider
import kotlin.math.PI
import kotlin.math.sin

class LufsAndAutoTest {

    @Test
    fun lufsNormalizerSeedsMetadataReplayGainImmediately() {
        val norm = LufsNormalizer(48_000)

        // Loud track (+6 dB above -14 LUFS = -8 LUFS) targeting -14 LUFS -> -6 dB cut
        norm.resetForTrack(trackLoudnessDb = 6f, targetLufs = -14f)
        assertEquals(-6f, norm.currentGainDb, 0.1f)

        // Quiet track (-6 dB below -14 LUFS = -20 LUFS) targeting -14 LUFS -> +6 dB boost
        norm.resetForTrack(trackLoudnessDb = -6f, targetLufs = -14f)
        assertEquals(6f, norm.currentGainDb, 0.1f)

        // Target -18 LUFS on a 0 dB (-14 LUFS) track -> -4 dB cut
        norm.resetForTrack(trackLoudnessDb = 0f, targetLufs = -18f)
        assertEquals(-4f, norm.currentGainDb, 0.1f)

        // Clamps extreme metadata safely within [-12, +9] dB
        norm.resetForTrack(trackLoudnessDb = -25f, targetLufs = -11f)
        assertEquals(LufsNormalizer.MAX_GAIN_DB, norm.currentGainDb, 0.1f)
        norm.resetForTrack(trackLoudnessDb = 25f, targetLufs = -18f)
        assertEquals(LufsNormalizer.MIN_GAIN_DB, norm.currentGainDb, 0.1f)
    }

    @Test
    fun lufsNormalizerConvergesRealTimeWithoutBoostingSilence() {
        val sr = 48_000
        val norm = LufsNormalizer(sr)
        norm.resetForTrack(trackLoudnessDb = null, targetLufs = -14f)

        // Feed 0.8s of digital silence -> silence gate (-70 LUFS) must keep gain at 0 dB
        repeat((sr * 0.8).toInt()) {
            norm.processStereo(0f, 0f, -14f)
        }
        assertEquals(0f, norm.currentGainDb, 0.15f)

        // Feed 2.0s of a very quiet 1 kHz sine wave (amplitude 0.04 ≈ -28 dBFS) -> must boost positively
        for (i in 0 until sr * 2) {
            val s = (sin(2.0 * PI * 1000.0 * i / sr) * 0.04).toFloat()
            norm.processStereo(s, s, -14f)
        }
        assertTrue("Expected positive LUFS boost for quiet audio, got ${norm.currentGainDb} dB", norm.currentGainDb > 2.5f)

        // Reset and feed 1.0s of a loud 1 kHz sine wave (amplitude 0.85 ≈ -1.4 dBFS) -> must attenuate
        norm.resetForTrack(trackLoudnessDb = null, targetLufs = -14f)
        for (i in 0 until sr) {
            val s = (sin(2.0 * PI * 1000.0 * i / sr) * 0.85).toFloat()
            norm.processStereo(s, s, -14f)
        }
        assertTrue("Expected negative LUFS cut for loud audio, got ${norm.currentGainDb} dB", norm.currentGainDb < -5.0f)
    }

    @Test
    fun audioDspParamsRespectsNormalizePassthrough() {
        val params = AudioDspParams()
        params.set(mono = false, balance = 0f, limiter = false, reverbWet = 0f, bassBoost = 0f, normalize = false)
        assertTrue(params.isPassthrough)
        params.set(mono = false, balance = 0f, limiter = false, reverbWet = 0f, bassBoost = 0f, normalize = true)
        assertFalse(params.isPassthrough)
    }

    @Test
    fun autoLibraryProfileAndSpotifyHelpersHandleColonsCleanly() {
        assertEquals("sp:liked", autoLikedPlaylistId(ProfileProvider.SPOTIFY))
        assertEquals("LM", autoLikedPlaylistId(ProfileProvider.YOUTUBE_MUSIC))

        val spDefault = AccountProfile("p_1", "Spotify", provider = ProfileProvider.SPOTIFY)
        val spNamed = AccountProfile("p_2", "Manish", provider = ProfileProvider.SPOTIFY)
        val ytm = AccountProfile("default", "Primary account", provider = ProfileProvider.YOUTUBE_MUSIC)
        assertEquals("Spotify", autoProfileFolderTitle(spDefault))
        assertEquals("Spotify · Manish", autoProfileFolderTitle(spNamed))
        assertEquals("Primary account", autoProfileFolderTitle(ytm))

        // Spotify IDs themselves contain colons (e.g. sp:pl:37i9dQZF1DXcBWIGoYBM5M)
        val encoded = encodeProfileFolderId("p_sp1", "playlist", "sp:pl:37i9dQZF1DXcBWIGoYBM5M")
        val parsed = parseProfileFolderId(encoded)
        assertNotNull(parsed)
        assertEquals("p_sp1", parsed!!.profileId)
        assertEquals("playlist", parsed.kind)
        assertEquals("sp:pl:37i9dQZF1DXcBWIGoYBM5M", parsed.itemId)

        assertNull(parseProfileFolderId("playlist:LM"))
        assertNull(parseProfileFolderId("prof:broken"))
    }
}
