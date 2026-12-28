package org.ytm.app.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AbLoopState(
    val videoId: String? = null,
    val startMs: Long? = null,
    val endMs: Long? = null,
) {
    val active: Boolean
        get() = videoId != null && startMs != null && endMs != null && endMs > startMs + 500L
}

/**
 * Shared A–B section loop state monitored by [PlaybackService].
 * Clears automatically when the active track changes.
 */
object AbLoop {
    private val mutable = MutableStateFlow(AbLoopState())
    val state: StateFlow<AbLoopState> = mutable.asStateFlow()

    fun setA(videoId: String, positionMs: Long) {
        val pos = positionMs.coerceAtLeast(0L)
        val cur = mutable.value
        val end = cur.endMs?.takeIf { cur.videoId == videoId && it > pos + 500L }
        mutable.value = AbLoopState(videoId = videoId, startMs = pos, endMs = end)
    }

    fun setB(videoId: String, positionMs: Long): Boolean {
        val cur = mutable.value
        val start = if (cur.videoId == videoId) cur.startMs else null
        if (start == null || positionMs <= start + 500L) return false
        mutable.value = AbLoopState(videoId = videoId, startMs = start, endMs = positionMs)
        return true
    }

    fun clear() {
        if (mutable.value.videoId != null) {
            mutable.value = AbLoopState()
        }
    }

    fun onTrackChanged(videoId: String?) {
        val cur = mutable.value.videoId
        if (cur != null && cur != videoId) {
            mutable.value = AbLoopState()
        }
    }
}
