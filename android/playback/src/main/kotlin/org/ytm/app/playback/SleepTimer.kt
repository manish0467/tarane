package org.ytm.app.playback

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The sleep timer, owned by the playback service rather than a screen, so it keeps
 * counting when the app's screens are gone and only the service is playing.
 *
 * It's gentle: the music fades out over the last minute (less for a short timer), or over
 * the last seconds of the song with "end of this song", rather than stopping mid-note. Once
 * it has paused, the volume is back where it was for the next time you press play.
 */
object SleepTimer {
    /** [until] value for "when this song ends". */
    const val END_OF_SONG = -1L
    /** How long a timer fades out at most, and how long the end of a song does. */
    private const val FADE_MS = 60_000L
    private const val SONG_FADE_MS = 15_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val state = MutableStateFlow<Long?>(null)
    /** Elapsed-realtime deadline, [END_OF_SONG], or null when off. */
    val until = state.asStateFlow()
    private val level = MutableStateFlow(1f)
    /** How loud the music plays for the timer: 1, falling to 0 as it fades out. */
    val volume = level.asStateFlow()
    private var job: Job? = null
    internal var player: Player? = null
    /** Sets the player's volume again (the service's, which reads [volume]). */
    internal var applyVolume: () -> Unit = {}

    /** Pause after [minutes], at the end of this song ([END_OF_SONG]), or never (null). */
    fun set(minutes: Int?) {
        val deadline = when {
            minutes == null -> null
            minutes.toLong() == END_OF_SONG -> END_OF_SONG
            else -> SystemClock.elapsedRealtime() + minutes * 60_000L
        }
        start(deadline)
    }

    /** Gives a running timer [minutes] more (from now, if it was set to the end of the song). */
    fun extend(minutes: Int) {
        val current = state.value ?: return
        val base = if (current == END_OF_SONG) SystemClock.elapsedRealtime() else current
        start(base.coerceAtLeast(SystemClock.elapsedRealtime()) + minutes * 60_000L)
    }

    private fun start(deadline: Long?) {
        job?.cancel()
        setLevel(1f)
        state.value = deadline
        job = when (deadline) {
            null -> null
            END_OF_SONG -> scope.launch { fadeOutSong() }
            else -> scope.launch { fadeOutAt(deadline) }
        }
    }

    /** Waits for the fade, lowers the volume to nothing by [deadline], then pauses. */
    private suspend fun fadeOutAt(deadline: Long) {
        val total = deadline - SystemClock.elapsedRealtime()
        val fade = FADE_MS.coerceAtMost(total / 2).coerceAtLeast(0)
        delay((total - fade).coerceAtLeast(0))
        while (scope.isActive) {
            val left = deadline - SystemClock.elapsedRealtime()
            if (left <= 0) break
            setLevel(curve(left.toFloat() / fade))
            delay(100)
        }
        finish()
    }

    /** Lowers the volume over the song's last seconds; [listener] pauses when it ends. */
    private suspend fun fadeOutSong() {
        while (scope.isActive) {
            val p = player ?: return
            val duration = p.duration
            if (duration != C.TIME_UNSET && duration > SONG_FADE_MS * 2) {
                val left = duration - p.currentPosition
                setLevel(if (left < SONG_FADE_MS) curve(left.toFloat() / SONG_FADE_MS) else 1f)
            }
            delay(if (level.value < 1f) 100 else 500)
        }
    }

    /** Pauses, ends the timer, and brings the volume back for next time. */
    private fun finish() {
        state.value = null
        job = null
        player?.pause()
        setLevel(1f)
    }

    /** Falls slowly at first and gently at the end, which sounds even to the ear. */
    private fun curve(fraction: Float) = fraction.coerceIn(0f, 1f).let { it * it }

    private fun setLevel(value: Float) {
        if (level.value == value) return
        level.value = value
        applyVolume()
    }

    /** Listens for the song ending while "end of this song" is set, and for a pause mid-fade. */
    internal val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (state.value == END_OF_SONG && reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                job?.cancel()
                finish()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // Paused by hand while it faded: it plays at full volume when resumed, with the timer still set.
            if (!playWhenReady && level.value < 1f && state.value != null) {
                val deadline = state.value
                if (deadline == END_OF_SONG) setLevel(1f)
                else if (deadline != null && deadline - SystemClock.elapsedRealtime() > 0) start(deadline)
            }
        }
    }
}
