package org.ytm.app.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartAutomixTest {
    @Test
    fun triggersEarlyOnlyOnSustainedQuietOutroDip() {
        val duration = 180_000L
        val baseFade = 6_000L

        // Too early (20s remaining): never trigger even if quiet.
        assertFalse(
            shouldTriggerSmartAutomix(
                positionMs = 160_000L,
                durationMs = duration,
                baseFadeMs = baseFade,
                rmsLevel = 0.01f,
                lowEnergyStreakMs = 1_000L,
                smartAutomix = true,
            ),
        )

        // Inside early window (10s remaining), quiet but streak too short: wait.
        assertFalse(
            shouldTriggerSmartAutomix(
                positionMs = 170_000L,
                durationMs = duration,
                baseFadeMs = baseFade,
                rmsLevel = 0.02f,
                lowEnergyStreakMs = 200L,
                smartAutomix = true,
            ),
        )

        // Inside early window, quiet for >= 450ms: trigger early!
        assertTrue(
            shouldTriggerSmartAutomix(
                positionMs = 170_000L,
                durationMs = duration,
                baseFadeMs = baseFade,
                rmsLevel = 0.02f,
                lowEnergyStreakMs = 500L,
                smartAutomix = true,
            ),
        )

        // Disabled: never triggers early.
        assertFalse(
            shouldTriggerSmartAutomix(
                positionMs = 170_000L,
                durationMs = duration,
                baseFadeMs = baseFade,
                rmsLevel = 0.01f,
                lowEnergyStreakMs = 1_000L,
                smartAutomix = false,
            ),
        )
    }

    @Test
    fun tightensFadeLengthWhenOutroIsQuiet() {
        assertEquals(4_500L, effectiveSmartFadeMs(6_000L, 0.02f, smartAutomix = true))
        assertEquals(6_000L, effectiveSmartFadeMs(6_000L, 0.25f, smartAutomix = true))
        assertEquals(6_000L, effectiveSmartFadeMs(6_000L, 0.01f, smartAutomix = false))
    }
}
