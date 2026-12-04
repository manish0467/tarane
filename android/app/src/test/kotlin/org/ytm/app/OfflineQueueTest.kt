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
    fun offline_with_nothing_on_the_phone_nothing_plays() {
        assertNull(queue(0, emptySet()))
    }
}
