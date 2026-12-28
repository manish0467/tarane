package org.ytm.app.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioPowerFeaturesTest {
    @Test
    fun stereoReverbProducesFiniteWetTail() {
        val engine = StereoReverbEngine(44100)
        var maxWet = 0f
        for (i in 0 until 2000) {
            val impulse = if (i == 0) 0.8f else 0f
            val (l, r) = engine.process(impulse, impulse, wet = 0.4f)
            assertTrue(l.isFinite() && r.isFinite())
            if (i > 1000) {
                maxWet = maxOf(maxWet, kotlin.math.abs(l), kotlin.math.abs(r))
            }
        }
        assertTrue("Reverb should generate a non-zero tail after impulse", maxWet > 0.0001f)
    }

    @Test
    fun abLoopSetsClearsAndResetsOnTrackChange() {
        AbLoop.clear()
        AbLoop.setA("vid1", 10_000L)
        assertFalse(AbLoop.state.value.active)
        assertFalse(AbLoop.setB("vid1", 10_200L))
        assertTrue(AbLoop.setB("vid1", 25_000L))
        assertTrue(AbLoop.state.value.active)
        AbLoop.onTrackChanged("vid2")
        assertFalse(AbLoop.state.value.active)
        AbLoop.clear()
    }

    @Test
    fun wifiRemoteQueryParserDecodesParameters() {
        val params = WifiWebRemote.parseQueryParams("action=seek&pos=42000&index=3")
        assertEquals("seek", params["action"])
        assertEquals("42000", params["pos"])
        assertEquals("3", params["index"])
    }

    @Test
    fun wifiRemoteEnforcesTokenPostAndSameOrigin() {
        val tok = WifiWebRemote.generateSessionToken()
        assertEquals(26, tok.length)
        // GET on /api/control is blocked (prevents <img>/link CSRF)
        assertEquals(405, WifiWebRemote.authorizeRemoteRequest("GET", "/api/control", tok, tok, null, "192.168.1.5:8765"))
        // Missing or wrong token returns 401
        assertEquals(401, WifiWebRemote.authorizeRemoteRequest("POST", "/api/control", tok, null, "http://192.168.1.5:8765", "192.168.1.5:8765"))
        assertEquals(401, WifiWebRemote.authorizeRemoteRequest("GET", "/api/state", tok, "WRONGTKN", "http://192.168.1.5:8765", "192.168.1.5:8765"))
        // Cross-origin request is rejected with 403 even with valid token
        assertEquals(403, WifiWebRemote.authorizeRemoteRequest("POST", "/api/control", tok, tok, "https://evil.example", "192.168.1.5:8765"))
        // Valid same-origin POST with matching token succeeds
        assertEquals(200, WifiWebRemote.authorizeRemoteRequest("POST", "/api/control", tok, tok, "http://192.168.1.5:8765", "192.168.1.5:8765"))
        assertEquals(200, WifiWebRemote.authorizeRemoteRequest("GET", "/api/state", tok, tok, "http://192.168.1.5:8765", "192.168.1.5:8765"))
    }
}
