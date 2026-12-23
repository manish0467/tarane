package org.ytm.app

import androidx.compose.ui.platform.AccessibilityManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.ytm.app.core.FeedbackMessage

class SnackbarDurationTest {
    @Test
    fun actionlessMessageUsesShortAutoDismissTimeout() {
        val msg = FeedbackMessage("Added to queue")
        assertEquals(ACTIONLESS_SNACKBAR_DURATION_MS, snackbarAutoDismissMillis(msg))
    }

    @Test
    fun messageWithActionDefersToMaterialShortDuration() {
        val msg = FeedbackMessage("Removed from queue", actionLabel = "Undo", onAction = {})
        assertNull(snackbarAutoDismissMillis(msg))
    }

    @Test
    fun actionlessMessageRespectsAccessibilityRecommendedTimeout() {
        val msg = FeedbackMessage("Added to queue")
        val extended = object : AccessibilityManager {
            override fun calculateRecommendedTimeoutMillis(
                originalTimeoutMillis: Long,
                containsIcons: Boolean,
                containsText: Boolean,
                containsControls: Boolean,
            ): Long = 6_000L
        }
        val infinite = object : AccessibilityManager {
            override fun calculateRecommendedTimeoutMillis(
                originalTimeoutMillis: Long,
                containsIcons: Boolean,
                containsText: Boolean,
                containsControls: Boolean,
            ): Long = Long.MAX_VALUE
        }
        assertEquals(6_000L, snackbarAutoDismissMillis(msg, extended))
        assertNull(snackbarAutoDismissMillis(msg, infinite))
    }
}
