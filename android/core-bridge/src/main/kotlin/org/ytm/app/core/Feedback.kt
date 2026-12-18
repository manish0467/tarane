package org.ytm.app.core

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** An in-app snackbar message with an optional action such as "Undo". */
@Immutable
data class FeedbackMessage(
    val text: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
)

/** Dispatches transient in-app feedback to the active [androidx.compose.material3.SnackbarHost]. */
class FeedbackController {
    val messages = MutableSharedFlow<FeedbackMessage>(extraBufferCapacity = 8)

    fun show(text: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        messages.tryEmit(FeedbackMessage(text, actionLabel, onAction))
    }
}

val LocalFeedback = staticCompositionLocalOf { FeedbackController() }

/** Emits the route of a root tab whenever the user taps the already-active tab. */
val LocalTabReselect = staticCompositionLocalOf<SharedFlow<String>> { MutableSharedFlow() }

/**
 * Tracks whether a contextual multi-select bar is currently visible so bottom navigation chrome
 * can gracefully yield space instead of stacking three floating bars.
 */
class SelectionChromeController {
    private var activeCount by mutableIntStateOf(0)
    val active: Boolean get() = activeCount > 0

    fun acquire() {
        activeCount += 1
    }

    fun release() {
        activeCount = (activeCount - 1).coerceAtLeast(0)
    }
}

val LocalSelectionChrome = staticCompositionLocalOf<SelectionChromeController?> { null }
