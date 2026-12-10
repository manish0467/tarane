package org.ytm.app.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ytm.app.playback.PlayDeduplicator.Transition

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
}
