package org.ytm.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ytm.app.core.ListeningCount.Say

class ListeningCountTest {
    private val t0 = 1_000_000L
    private val every = ListeningCount.INTERVAL_MS

    @Test fun firstPlayIsSaidAtOnce() =
        assertEquals(Say.PLAYING, ListeningCount.next(playing = true, enabled = true, counted = false, lastSaidAt = null, now = t0))

    @Test fun playingIsRepeatedOnlyAfterTheInterval() {
        assertEquals(Say.NOTHING, ListeningCount.next(true, true, counted = true, lastSaidAt = t0, now = t0 + every - 1))
        assertEquals(Say.PLAYING, ListeningCount.next(true, true, counted = true, lastSaidAt = t0, now = t0 + every))
    }

    @Test fun pausingOrSwitchingOffSaysStoppedOnce() {
        assertEquals(Say.STOPPED, ListeningCount.next(playing = false, enabled = true, counted = true, lastSaidAt = t0, now = t0 + 5))
        assertEquals(Say.STOPPED, ListeningCount.next(playing = true, enabled = false, counted = true, lastSaidAt = t0, now = t0 + 5))
        assertEquals(Say.NOTHING, ListeningCount.next(playing = false, enabled = true, counted = false, lastSaidAt = t0, now = t0 + 5))
    }

    @Test fun switchedOffNeverSaysPlaying() =
        assertEquals(Say.NOTHING, ListeningCount.next(playing = true, enabled = false, counted = false, lastSaidAt = null, now = t0))

    @Test fun idsAreFreshAndFitTheServer() {
        val a = ListeningCount.newId()
        assertNotEquals(a, ListeningCount.newId())
        assertTrue(a.length in 16..64 && a.all { it.isLetterOrDigit() || it == '-' })
        assertEquals("""{"id":"$a","stop":true}""", ListeningCount.body(a, stop = true))
    }
}
