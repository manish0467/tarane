package org.ytm.app.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateTimingTest {
    private val now = 1_800_000_000_000L
    private val hour = 60 * 60 * 1000L

    @Test
    fun a_check_is_due_after_an_hour_or_when_the_clock_went_back() {
        assertTrue(checkDue(0, now))
        assertFalse(checkDue(now - 30 * 60 * 1000L, now))
        assertTrue(checkDue(now - hour, now))
        assertTrue(checkDue(now + hour, now))
    }

    @Test
    fun later_holds_a_version_back_for_a_day_and_skip_for_good() {
        assertTrue(mayOffer("1.0.3", skipped = null, snoozed = null, snoozedAt = 0, now = now))
        assertFalse(mayOffer("1.0.3", skipped = "1.0.3", snoozed = null, snoozedAt = 0, now = now))
        assertFalse(mayOffer("1.0.3", skipped = null, snoozed = "1.0.3", snoozedAt = now - hour, now = now))
        assertTrue(mayOffer("1.0.3", skipped = null, snoozed = "1.0.3", snoozedAt = now - 24 * hour, now = now))
        // A newer version than the one skipped or put off is offered at once.
        assertTrue(mayOffer("1.0.4", skipped = "1.0.3", snoozed = "1.0.3", snoozedAt = now, now = now))
    }
}
