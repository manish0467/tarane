package org.ytm.app.playback

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscordPresenceTest {
    @Test
    fun buildsValidListeningPresencePayload() {
        val raw = buildDiscordPresencePayload(
            title = "Yellow",
            artist = "Coldplay",
            startEpochMs = 1_000_000L,
            endEpochMs = 1_266_000L,
        )
        val root = JSONObject(raw)
        assertEquals(3, root.getInt("op"))
        val activity = root.getJSONObject("d").getJSONArray("activities").getJSONObject(0)
        assertEquals("Tarane", activity.getString("name"))
        assertEquals(2, activity.getInt("type"))
        assertEquals("Yellow", activity.getString("details"))
        assertEquals("Coldplay", activity.getString("state"))
        assertEquals(1_000_000L, activity.getJSONObject("timestamps").getLong("start"))
        assertEquals(1_266_000L, activity.getJSONObject("timestamps").getLong("end"))
    }

    @Test
    fun buildsEmptyActivitiesWhenCleared() {
        val root = JSONObject(buildDiscordClearPresencePayload())
        assertEquals(3, root.getInt("op"))
        assertTrue(root.getJSONObject("d").getJSONArray("activities").length() == 0)
    }
}
