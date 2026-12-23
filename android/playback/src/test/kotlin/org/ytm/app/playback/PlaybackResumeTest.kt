package org.ytm.app.playback

import androidx.media3.common.Player
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PlaybackResumeTest {
    private fun item(id: String, title: String = "Song $id", playlist: String? = null) = SavedQueueItem(
        id = id,
        title = title,
        artistNames = listOf("Artist $id"),
        artistIds = listOf("UC$id"),
        albumName = "Album $id",
        albumId = "MPRE$id",
        artworkUrl = "https://example.com/$id.jpg",
        durationSec = 210L,
        trackNr = 1,
        plays = 1_000_000L,
        musicVideo = false,
        video = false,
        explicit = false,
        standsFor = null,
        playlist = playlist,
        playlistKey = playlist,
        playlistIndex = 0,
        radio = true,
    )

    @Test
    fun roundTripsStateAndClampsBounds() {
        val original = SavedPlaybackState(
            items = listOf(item("a", "Yellow", "PL1"), item("b", "Fix You")),
            index = 1,
            positionMs = 94_500L,
            repeatMode = Player.REPEAT_MODE_ONE,
        )
        val encoded = encodePlaybackState(original)
        val decoded = decodePlaybackState(encoded)
        assertEquals(original, decoded)

        assertNull(decodePlaybackState(""))
        assertNull(decodePlaybackState("""{"items":[]}"""))
        val clamped = decodePlaybackState("""{"items":[{"id":"x","title":"X"}],"index":99,"positionMs":-50,"repeatMode":42}""")
        assertNotNull(clamped)
        assertEquals(0, clamped!!.index)
        assertEquals(0L, clamped.positionMs)
        assertEquals(Player.REPEAT_MODE_OFF, clamped.repeatMode)
    }

    @Test
    fun windowQueueCentersAroundCurrentIndex() {
        val items = List(250) { item("id$it") }
        val (window, mapped) = windowQueue(items, index = 120, maxItems = 100)
        assertEquals(100, window.size)
        assertEquals("id120", window[mapped].id)
        assertEquals(50, mapped)

        val (startWin, startMapped) = windowQueue(items, index = 2, maxItems = 100)
        assertEquals("id2", startWin[startMapped].id)
        assertEquals(0, startWin.indexOfFirst { it.id == "id0" })

        val (endWin, endMapped) = windowQueue(items, index = 249, maxItems = 100)
        assertEquals("id249", endWin[endMapped].id)
        assertEquals(99, endMapped)
    }

    @Test
    fun storeSavesLoadsAndClearsFile() {
        val dir = Files.createTempDirectory("playback-resume-test").toFile()
        try {
            val file = File(dir, "playback_resume.json")
            val store = PlaybackResumeStore(file)
            assertNull(store.load())

            val state = SavedPlaybackState(listOf(item("a")), 0, 12_345L, Player.REPEAT_MODE_ALL)
            store.save(state)
            assertTrue(file.isFile)
            assertEquals(state, store.load())

            store.save(null)
            assertFalse(file.exists())
            assertNull(store.load())
        } finally {
            dir.deleteRecursively()
        }
    }
}
