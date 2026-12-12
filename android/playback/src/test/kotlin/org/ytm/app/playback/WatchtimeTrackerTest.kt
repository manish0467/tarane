package org.ytm.app.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ytm.app.playback.PlayDeduplicator.Transition
import uniffi.ytm_ffi.YtmException
import java.io.IOException
import kotlin.coroutines.CoroutineContext

class WatchtimeTrackerTest {
    @Test fun followsFlushScheduleAndInterval() {
        val tracker = WatchtimeTracker(listOf(10L, 20L, 30L), 40L, initialPositionSec = 0.0)
        assertNull(tracker.onTick(positionSec = 9.0, elapsedSec = 9.0))

        val first = tracker.onTick(positionSec = 10.0, elapsedSec = 10.0)
        assertNotNull(first)
        assertEquals(0.0, first!!.fromSec, 1e-6)
        assertEquals(10.0, first.toSec, 1e-6)
        assertEquals(false, first.isFinal)

        assertNull(tracker.onTick(positionSec = 19.0, elapsedSec = 19.0))
        val second = tracker.onTick(positionSec = 20.0, elapsedSec = 20.0)!!
        assertEquals(10.0, second.fromSec, 1e-6)
        assertEquals(20.0, second.toSec, 1e-6)

        val third = tracker.onTick(positionSec = 30.0, elapsedSec = 30.0)!!
        assertEquals(20.0, third.fromSec, 1e-6)
        assertEquals(30.0, third.toSec, 1e-6)

        // Next flush is at 30 + 40 = 70s.
        assertNull(tracker.onTick(positionSec = 69.0, elapsedSec = 69.0))
        val fourth = tracker.onTick(positionSec = 70.0, elapsedSec = 70.0)!!
        assertEquals(30.0, fourth.fromSec, 1e-6)
        assertEquals(70.0, fourth.toSec, 1e-6)
    }

    @Test fun seekBackwardAndForwardResetStretch() {
        val tracker = WatchtimeTracker(listOf(10L), 40L, initialPositionSec = 0.0)
        assertNotNull(tracker.onTick(positionSec = 10.0, elapsedSec = 10.0))

        // Seek forward > 5s resets `fromSec` to the new position.
        assertNull(tracker.onTick(positionSec = 80.0, elapsedSec = 12.0))
        val afterForward = tracker.onTick(positionSec = 85.0, elapsedSec = 50.0)!!
        assertEquals(80.0, afterForward.fromSec, 1e-6)
        assertEquals(85.0, afterForward.toSec, 1e-6)

        // Seek backward resets `fromSec` to the rewound position.
        assertNull(tracker.onTick(positionSec = 15.0, elapsedSec = 51.0))
        val afterBackward = tracker.onTick(positionSec = 20.0, elapsedSec = 90.0)!!
        assertEquals(15.0, afterBackward.fromSec, 1e-6)
        assertEquals(20.0, afterBackward.toSec, 1e-6)
    }

    @Test fun pausedStretchSkipsNonFinalFlushAndFinishMarksFinal() {
        val tracker = WatchtimeTracker(listOf(10L), 40L, initialPositionSec = 5.0)
        assertNull(tracker.onTick(positionSec = 5.0, elapsedSec = 10.0))

        tracker.updatePosition(12.0, elapsedSec = 18.0)
        val end = tracker.finish(elapsedSec = 18.0)
        assertEquals(5.0, end.fromSec, 1e-6)
        assertEquals(12.0, end.toSec, 1e-6)
        assertEquals(18.0, end.elapsedSec, 1e-6)
        assertTrue(end.isFinal)
    }

    @Test fun sameMediaIdKeepsActivePlayUnlessRepeated() {
        val dedup = PlayDeduplicator()
        assertEquals(Transition.START_NEW, dedup.onTransition("vid1/u1", "vid1", isRepeat = false, jamGuestRoom = null))
        dedup.markReported("vid1/u1", "vid1", jamGuestRoom = null)

        // Queue reorders or resume of the same queue entry must not double-count.
        assertEquals(Transition.KEEP, dedup.onTransition("vid1/u1", "vid1", isRepeat = false, jamGuestRoom = null))
        // Explicit repeat (REPEAT_MODE_ONE) starts a fresh play.
        assertEquals(Transition.START_NEW, dedup.onTransition("vid1/u1", "vid1", isRepeat = true, jamGuestRoom = null))
    }

    @Test fun jamCatchUpSkipsDuplicateAndNewSongStartsFresh() {
        val dedup = PlayDeduplicator()
        assertEquals(Transition.START_NEW, dedup.onTransition("vid1/u1", "vid1", isRepeat = false, jamGuestRoom = "ROOM1"))
        dedup.markReported("vid1/u1", "vid1", jamGuestRoom = "ROOM1")

        // Guest reconnect / queue replacement clears items and reloads the same song with a new mediaId.
        assertEquals(Transition.START_NEW, dedup.onTransition(null, null, isRepeat = false, jamGuestRoom = "ROOM1"))
        assertEquals(Transition.SKIP_DUPLICATE, dedup.onTransition("vid1/u2", "vid1", isRepeat = false, jamGuestRoom = "ROOM1"))

        // Advancing to a different song, or returning to vid1 after vid2, reports normally.
        assertEquals(Transition.START_NEW, dedup.onTransition("vid2/u3", "vid2", isRepeat = false, jamGuestRoom = "ROOM1"))
        dedup.markReported("vid2/u3", "vid2", jamGuestRoom = "ROOM1")
        assertEquals(Transition.START_NEW, dedup.onTransition("vid1/u4", "vid1", isRepeat = false, jamGuestRoom = "ROOM1"))
    }

    @Test fun leavingJamAllowsReportingSameSongLocally() {
        val dedup = PlayDeduplicator()
        assertEquals(Transition.START_NEW, dedup.onTransition("vid1/u1", "vid1", isRepeat = false, jamGuestRoom = "ROOM1"))
        dedup.markReported("vid1/u1", "vid1", jamGuestRoom = "ROOM1")

        dedup.onJamLeft()
        assertEquals(Transition.START_NEW, dedup.onTransition("vid1/u2", "vid1", isRepeat = false, jamGuestRoom = null))
    }

    private class ManualDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue.addLast(block)
        }

        fun runCurrent() {
            while (queue.isNotEmpty()) {
                queue.removeFirst().run()
            }
        }
    }

    private data class WatchtimeCall(
        val handle: String,
        val fromSec: Double,
        val toSec: Double,
        val elapsedSec: Double,
        val isFinal: Boolean,
    )

    private class Harness(
        val dispatcher: ManualDispatcher = ManualDispatcher(),
        val onReportPlay: suspend (String, Int) -> StartedPlay<String>? = { videoId, attempt ->
            StartedPlay(handle = "$videoId#$attempt", flushAtSeconds = listOf(10L, 20L, 30L), flushEverySeconds = 40L)
        },
        val onReportWatchtime: suspend (WatchtimeCall) -> Unit = {},
    ) {
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val historyEnabled = MutableStateFlow(true)
        val isOnline = MutableStateFlow(true)
        val accountRevision = MutableStateFlow(1L)
        val jamGuestRoom = MutableStateFlow<String?>(null)
        var playing = true
        var positionMs = 0L
        var nowMs = 0L
        var song: SongRef? = null
        val reportPlayCalls = mutableListOf<String>()
        val watchtimeCalls = mutableListOf<WatchtimeCall>()

        val session = YouTubeHistorySession(
            scope = scope,
            reporter = object : HistoryReporter<String> {
                override suspend fun reportPlay(videoId: String): StartedPlay<String>? {
                    reportPlayCalls.add(videoId)
                    return onReportPlay(videoId, reportPlayCalls.size)
                }

                override suspend fun reportWatchtime(
                    handle: String,
                    fromSec: Double,
                    toSec: Double,
                    elapsedSec: Double,
                    isFinal: Boolean,
                ) {
                    val call = WatchtimeCall(handle, fromSec, toSec, elapsedSec, isFinal)
                    watchtimeCalls.add(call)
                    onReportWatchtime(call)
                }
            },
            isPlaying = { playing },
            currentPositionMs = { positionMs },
            currentSong = { song },
            historyEnabled = { historyEnabled.value },
            historyEnabledFlow = historyEnabled,
            isOnline = { isOnline.value },
            isOnlineFlow = isOnline,
            accountRevision = { accountRevision.value },
            accountRevisionFlow = accountRevision,
            jamGuestRoom = { jamGuestRoom.value },
            jamGuestRoomFlow = jamGuestRoom,
            clockMs = { nowMs },
            shutdownScopeFactory = { scope },
            onError = { _, _ -> },
        )

        fun startSong(mediaId: String, videoId: String, isRepeat: Boolean = false) {
            val next = SongRef(mediaId, videoId)
            song = next
            session.onTransition(next, isRepeat = isRepeat)
        }

        fun close() {
            scope.cancel()
        }
    }

    @Test fun optOutCancelsQueuedPeriodicAndFinalWatchtimeReports() {
        // 1. Opt-out while a periodic watchtime report is queued before dispatch.
        val queuedPeriodic = Harness()
        try {
            queuedPeriodic.dispatcher.runCurrent()
            queuedPeriodic.startSong("vid1/u1", "vid1")
            queuedPeriodic.dispatcher.runCurrent()
            assertEquals(listOf("vid1"), queuedPeriodic.reportPlayCalls)

            queuedPeriodic.nowMs = 10_000L
            queuedPeriodic.positionMs = 10_000L
            queuedPeriodic.session.tick()
            // Flip setting off while the periodic watchtime coroutine is queued in the dispatcher.
            queuedPeriodic.historyEnabled.value = false
            queuedPeriodic.dispatcher.runCurrent()

            assertTrue("queued periodic watchtime must not dispatch after opt-out", queuedPeriodic.watchtimeCalls.isEmpty())
        } finally {
            queuedPeriodic.close()
        }

        // 2. Opt-out while a periodic watchtime request is suspended in-flight cancels the job.
        val gate = CompletableDeferred<Unit>()
        var cancelled = 0
        var completed = 0
        val inFlightPeriodic = Harness(
            onReportWatchtime = {
                try {
                    gate.await()
                    completed += 1
                } catch (e: CancellationException) {
                    cancelled += 1
                    throw e
                }
            },
        )
        try {
            inFlightPeriodic.dispatcher.runCurrent()
            inFlightPeriodic.startSong("vid1/u1", "vid1")
            inFlightPeriodic.dispatcher.runCurrent()

            inFlightPeriodic.nowMs = 10_000L
            inFlightPeriodic.positionMs = 10_000L
            inFlightPeriodic.session.tick()
            inFlightPeriodic.dispatcher.runCurrent()
            assertEquals(1, inFlightPeriodic.watchtimeCalls.size)

            inFlightPeriodic.historyEnabled.value = false
            inFlightPeriodic.dispatcher.runCurrent()
            gate.complete(Unit)
            inFlightPeriodic.dispatcher.runCurrent()

            assertEquals(1, cancelled)
            assertEquals(0, completed)
        } finally {
            inFlightPeriodic.close()
        }

        // 3. Opt-out while a final watchtime report (on song transition) is queued before dispatch.
        val queuedFinal = Harness()
        try {
            queuedFinal.dispatcher.runCurrent()
            queuedFinal.startSong("vid1/u1", "vid1")
            queuedFinal.dispatcher.runCurrent()

            queuedFinal.nowMs = 15_000L
            queuedFinal.positionMs = 15_000L
            // Transition queues finalizePlay(isFinal = true) without draining the dispatcher yet.
            queuedFinal.startSong("vid2/u2", "vid2")
            queuedFinal.historyEnabled.value = false
            queuedFinal.dispatcher.runCurrent()

            assertTrue("queued final watchtime must not dispatch after opt-out", queuedFinal.watchtimeCalls.isEmpty())
        } finally {
            queuedFinal.close()
        }
    }

    @Test fun inFlightReportPlayBlocksDuplicateConcurrentAttempts() {
        val gate = CompletableDeferred<StartedPlay<String>>()
        val harness = Harness(
            onReportPlay = { _, _ -> gate.await() },
        )
        try {
            harness.dispatcher.runCurrent()
            harness.startSong("vid1/u1", "vid1")
            harness.dispatcher.runCurrent()
            assertEquals(1, harness.reportPlayCalls.size)

            // Repeated ticks while reportPlay is still in-flight must not start another attempt.
            harness.nowMs = 3_000L
            harness.positionMs = 3_000L
            harness.session.tick()
            harness.dispatcher.runCurrent()
            assertEquals(1, harness.reportPlayCalls.size)

            gate.complete(StartedPlay("vid1#1", listOf(10L), 40L))
            harness.dispatcher.runCurrent()

            harness.nowMs = 10_000L
            harness.positionMs = 10_000L
            harness.session.tick()
            harness.dispatcher.runCurrent()
            assertEquals(1, harness.watchtimeCalls.size)
            assertEquals("vid1#1", harness.watchtimeCalls.single().handle)
        } finally {
            harness.close()
        }
    }

    @Test fun transientReportPlayFailureRetriesWithBoundAndMarksReportedOnlyAfterSuccess() {
        val harness = Harness(
            onReportPlay = { videoId, attempt ->
                when (attempt) {
                    1 -> throw IOException("transient network drop")
                    2 -> throw YtmException.Timeout()
                    else -> StartedPlay("$videoId#$attempt", listOf(10L), 40L)
                }
            },
        )
        try {
            harness.dispatcher.runCurrent()
            harness.startSong("vid1/u1", "vid1")
            harness.dispatcher.runCurrent()
            assertEquals(1, harness.reportPlayCalls.size)

            // Before 2s backoff expires: no retry yet.
            harness.nowMs = 1_000L
            harness.positionMs = 1_000L
            harness.session.tick()
            harness.dispatcher.runCurrent()
            assertEquals(1, harness.reportPlayCalls.size)

            // At 2s: second attempt runs and fails transiently.
            harness.nowMs = 2_000L
            harness.positionMs = 2_000L
            harness.session.tick()
            harness.dispatcher.runCurrent()
            assertEquals(2, harness.reportPlayCalls.size)

            // Before 4s second backoff (2s + 4s = 6s): no retry yet.
            harness.nowMs = 5_000L
            harness.positionMs = 5_000L
            harness.session.tick()
            harness.dispatcher.runCurrent()
            assertEquals(2, harness.reportPlayCalls.size)

            // At 6s: third attempt succeeds and starts watchtime tracking.
            harness.nowMs = 6_000L
            harness.positionMs = 6_000L
            harness.session.tick()
            harness.dispatcher.runCurrent()
            assertEquals(3, harness.reportPlayCalls.size)

            harness.nowMs = 10_000L
            harness.positionMs = 10_000L
            harness.session.tick()
            harness.dispatcher.runCurrent()
            assertEquals(1, harness.watchtimeCalls.size)
            assertEquals(0.0, harness.watchtimeCalls.single().fromSec, 1e-6)
            assertEquals(10.0, harness.watchtimeCalls.single().toSec, 1e-6)
        } finally {
            harness.close()
        }
    }

    @Test fun transientReportPlayFailureStopsAtRetryBound() {
        val harness = Harness(
            onReportPlay = { _, _ -> throw YtmException.Offline() },
        )
        try {
            harness.dispatcher.runCurrent()
            harness.startSong("vid1/u1", "vid1")
            harness.dispatcher.runCurrent()

            for (sec in 1..60) {
                harness.nowMs = sec * 1_000L
                harness.positionMs = sec * 1_000L
                harness.session.tick()
                harness.dispatcher.runCurrent()
            }

            assertEquals(YouTubeHistorySession.MAX_REPORT_ATTEMPTS, harness.reportPlayCalls.size)
            assertTrue(harness.watchtimeCalls.isEmpty())
        } finally {
            harness.close()
        }
    }

    @Test fun jamReconnectDoesNotSkipSongWhenPreviousReportPlayFailed() {
        val harness = Harness(
            onReportPlay = { videoId, attempt ->
                if (attempt == 1) throw IOException("dropped before reconnect")
                StartedPlay("$videoId#$attempt", listOf(10L), 40L)
            },
        )
        try {
            harness.jamGuestRoom.value = "ROOM1"
            harness.dispatcher.runCurrent()

            harness.startSong("vid1/u1", "vid1")
            harness.dispatcher.runCurrent()
            assertEquals(1, harness.reportPlayCalls.size)

            // Jam guest reconnect reloads the same song with a new mediaId.
            // Because attempt 1 failed, markReported was not called, so it must retry.
            harness.song = null
            harness.session.onTransition(null, isRepeat = false)
            harness.startSong("vid1/u2", "vid1")
            harness.dispatcher.runCurrent()
            assertEquals(2, harness.reportPlayCalls.size)

            // A subsequent Jam reconnect AFTER success must be skipped as duplicate.
            harness.song = null
            harness.session.onTransition(null, isRepeat = false)
            harness.startSong("vid1/u3", "vid1")
            harness.dispatcher.runCurrent()
            assertEquals(2, harness.reportPlayCalls.size)
        } finally {
            harness.close()
        }
    }
}
