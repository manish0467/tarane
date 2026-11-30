package org.ytm.app.playback

import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The sleep timer, owned by the playback service rather than a screen, so it keeps
 * counting when the app's screens are gone and only the service is playing.
 */
object SleepTimer {
    /** [until] value for "when this song ends". */
    const val END_OF_SONG = -1L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val state = MutableStateFlow<Long?>(null)
    /** Elapsed-realtime deadline, [END_OF_SONG], or null when off. */
    val until = state.asStateFlow()
    private var job: Job? = null
    internal var player: Player? = null

    /** Pause after [minutes], at the end of this song ([END_OF_SONG]), or never (null). */
    fun set(minutes: Int?) {
        job?.cancel()
        state.value = when {
            minutes == null -> null
            minutes.toLong() == END_OF_SONG -> END_OF_SONG
            else -> SystemClock.elapsedRealtime() + minutes * 60_000L
        }
        if (minutes != null && minutes.toLong() != END_OF_SONG) {
            job = scope.launch {
                delay(minutes * 60_000L)
                player?.pause()
                state.value = null
            }
        }
    }

    /** Listens for the song ending while "end of this song" is set. */
    internal val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (state.value == END_OF_SONG && reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                player?.pause()
                state.value = null
            }
        }
    }
}
