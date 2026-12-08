package org.ytm.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import uniffi.ytm_ffi.YtmException

class RecognizeRetryTest {
    private fun busy() = YtmException.RateLimited(null)

    @Test
    fun an_answer_the_first_time_asks_once() = runBlocking {
        var asked = 0
        val answer = identifyRetrying({ asked++; "song" }, sleep = {}) {}
        assertEquals("song", answer)
        assertEquals(1, asked)
    }

    @Test
    fun busy_then_an_answer_retries_with_a_countdown() = runBlocking {
        var asked = 0
        val shown = mutableListOf<String>()
        var slept = 0L
        val answer = identifyRetrying({ if (asked++ == 0) throw busy() else "song" }, waits = listOf(3, 10), sleep = { slept += it }) { shown += it }
        assertEquals("song", answer)
        assertEquals(2, asked)
        assertEquals(3_000L, slept)
        assertEquals(listOf("Shazam is busy. Trying again in 3 s…", "Shazam is busy. Trying again in 2 s…",
            "Shazam is busy. Trying again in 1 s…", "Identifying…"), shown)
    }

    @Test
    fun still_busy_after_every_retry_gives_up() {
        var asked = 0
        assertThrows(YtmException.RateLimited::class.java) {
            runBlocking { identifyRetrying<String>({ asked++; throw busy() }, waits = listOf(5, 10), sleep = {}) {} }
        }
        assertEquals(3, asked)
    }

    @Test
    fun other_errors_are_not_retried() {
        var asked = 0
        assertThrows(YtmException.Offline::class.java) {
            runBlocking { identifyRetrying<String>({ asked++; throw YtmException.Offline() }, sleep = {}) {} }
        }
        assertEquals(1, asked)
    }
}
