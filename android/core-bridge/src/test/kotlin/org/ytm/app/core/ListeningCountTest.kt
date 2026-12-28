package org.ytm.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ytm.app.core.ListeningCount.Say

class ListeningCountTest {
    private val t0 = 1_000_000L
    private val every = ListeningCount.INTERVAL_MS

    @Test
    fun idleAppDoesNotCount() {
        assertEquals(Say.NOTHING, ListeningCount.next(false, null, t0))
    }

    @Test fun firstPlayIsSaidAtOnce() =
        assertEquals(Say.PLAYING, ListeningCount.next(true, null, t0))

    @Test fun playingIsRepeatedOnlyAfterTheInterval() {
        assertEquals(Say.NOTHING, ListeningCount.next(true, t0, t0 + every - 1))
        assertEquals(Say.PLAYING, ListeningCount.next(true, t0, t0 + every))
    }

    @Test fun pauseEndsSessionOnceAndResumeStartsImmediately() {
        assertEquals(Say.STOPPED, ListeningCount.next(false, t0, t0 + 5))
        assertEquals(Say.NOTHING, ListeningCount.next(false, null, t0 + 6))
        assertEquals(Say.PLAYING, ListeningCount.next(true, null, t0 + 7))
    }

    @Test fun payloadContainsOnlySessionIdAndStopFlag() =
        assertEquals("""{"id":"session","stop":false}""", ListeningCount.body("session", false))

    @Test fun idsAreFreshAndFitTheServer() {
        val a = ListeningCount.newId()
        assertNotEquals(a, ListeningCount.newId())
        assertTrue(a.length in 16..64 && a.all { it.isLetterOrDigit() || it == '-' })
        assertEquals("""{"id":"$a","stop":true}""", ListeningCount.body(a, stop = true))
    }
}
