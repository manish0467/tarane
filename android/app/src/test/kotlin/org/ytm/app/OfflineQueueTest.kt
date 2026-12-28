package org.ytm.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineQueueTest {
    private val songs = listOf("a", "b", "c", "d")
    private fun queue(index: Int, playable: Set<String>?) = offlineQueue(songs, index, playable) { it }

    @Test
    fun online_every_song_plays_from_the_one_tapped() {
        assertEquals(songs to 2, queue(2, null))
    }

    @Test
    fun offline_only_songs_on_the_phone_are_queued() {
        assertEquals(listOf("b", "d") to 1, queue(3, setOf("b", "d")))
        // Tapped one isn't there: the next that is starts.
        assertEquals(listOf("b", "d") to 1, queue(2, setOf("b", "d")))
        // Past the last one there: from the first.
        assertEquals(listOf("a", "b") to 0, queue(3, setOf("a", "b")))
    }

    @Test
    fun local_tracks_play_offline_including_repeated_entries() {
        val mixed = listOf("local:9", "remote", "saved", "local:9")
        assertEquals(listOf("local:9", "saved", "local:9") to 2, offlineQueue(mixed, 3, setOf("saved")) { it })
        assertEquals(listOf("local:9", "local:9") to 0, offlineQueue(mixed, 0, emptySet()) { it })
    }

    @Test
    fun offline_with_nothing_on_the_phone_nothing_plays() {
        assertNull(queue(0, emptySet()))
    }
}
