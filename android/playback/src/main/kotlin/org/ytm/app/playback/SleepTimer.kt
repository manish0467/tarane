package org.ytm.app.playback

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * The sleep timer, owned by the playback service rather than a screen, so it keeps
 * counting when the app's screens are gone and only the service is playing.
 *
 * Smoothly fades audio out over the final 30 seconds (or last 15 seconds of the final song
 * in end-of-song mode) instead of cutting off abruptly. Optionally listens for a gentle shake
 * while active to extend the timer by +10 minutes with eyes closed.
 */
object SleepTimer {
    /** [until] value for stopping at the end of a song. */
    const val END_OF_SONG = -1L
    /** How long a timer fades out at most (smooth 30s fade-out), and how long the end of a song does. */
    private const val FADE_MS = 30_000L
    private const val SONG_FADE_MS = 15_000L
    private const val SHAKE_G_THRESHOLD = 2.35f
    private const val SHAKE_COOLDOWN_MS = 3_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val state = MutableStateFlow<Long?>(null)
    /** Elapsed-realtime deadline, [END_OF_SONG], or null when off. */
    val until = state.asStateFlow()
    private val chosenMinutes = MutableStateFlow<Int?>(null)
    val durationMinutes = chosenMinutes.asStateFlow()
    private val remaining = MutableStateFlow(0)
    val remainingSongs = remaining.asStateFlow()
    private val completed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val ended = completed.asSharedFlow()
    private val shakeEvents = MutableSharedFlow<Int>(extraBufferCapacity = 1)
    /** Emits added minutes when the listener shakes the phone to extend an active timer. */
    val extendedByShake = shakeEvents.asSharedFlow()
    private val level = MutableStateFlow(1f)
    /** How loud the music plays for the timer: 1, falling to 0 as it fades out. */
    val volume = level.asStateFlow()
    private var job: Job? = null
    internal var player: Player? = null
    /** Sets the player's volume again (the service's, which reads [volume]). */
    internal var applyVolume: () -> Unit = {}

    @Volatile var shakeToExtendEnabled: Boolean = true
        set(value) {
            field = value
            updateShakeSensor()
        }

    private var sensorManager: SensorManager? = null
    private var shakeRegistered = false
    private var lastShakeAt = 0L

    private val shakeListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (!shakeToExtendEnabled || state.value == null) return
            val gx = event.values[0] / SensorManager.GRAVITY_EARTH
            val gy = event.values[1] / SensorManager.GRAVITY_EARTH
            val gz = event.values[2] / SensorManager.GRAVITY_EARTH
            val gForce = sqrt(gx * gx + gy * gy + gz * gz)
            val now = SystemClock.elapsedRealtime()
            if (gForce >= SHAKE_G_THRESHOLD && now - lastShakeAt >= SHAKE_COOLDOWN_MS) {
                lastShakeAt = now
                extend(10)
                shakeEvents.tryEmit(10)
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    internal fun attachContext(context: Context) {
        sensorManager = context.applicationContext.getSystemService(SensorManager::class.java)
        updateShakeSensor()
    }

    internal fun detachContext() {
        unregisterShakeSensor()
        sensorManager = null
    }

    private fun updateShakeSensor() {
        val want = shakeToExtendEnabled && state.value != null
        if (want) registerShakeSensor() else unregisterShakeSensor()
    }

    private fun registerShakeSensor() {
        if (shakeRegistered) return
        val sm = sensorManager ?: return
        val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        // Normal ~5 Hz rate with 500 ms hardware FIFO batching minimizes AP wakeups during sleep timers.
        shakeRegistered = sm.registerListener(shakeListener, accel, SensorManager.SENSOR_DELAY_NORMAL, 500_000)
    }

    private fun unregisterShakeSensor() {
        if (!shakeRegistered) return
        runCatching { sensorManager?.unregisterListener(shakeListener) }
        shakeRegistered = false
    }

    /** Pause after [minutes], or cancel the timer with null. */
    fun set(minutes: Int?) {
        require(minutes == null || minutes > 0)
        chosenMinutes.value = minutes
        start(minutes?.let { SystemClock.elapsedRealtime() + it * 60_000L })
    }

    fun afterSongs(count: Int) {
        require(count > 0)
        chosenMinutes.value = null
        start(END_OF_SONG, count)
    }

    /** Gives a running timer [minutes] more (from now, if it was set to the end of the song). */
    fun extend(minutes: Int) {
        val current = state.value ?: return
        val base = if (current == END_OF_SONG) SystemClock.elapsedRealtime() else current
        chosenMinutes.value = null
        start(base.coerceAtLeast(SystemClock.elapsedRealtime()) + minutes * 60_000L)
    }

    private fun start(deadline: Long?, songs: Int = 0) {
        job?.cancel()
        setLevel(1f)
        remaining.value = songs
        state.value = deadline
        updateShakeSensor()
        job = when (deadline) {
            null -> null
            END_OF_SONG -> scope.launch { fadeOutSong() }
            else -> scope.launch { fadeOutAt(deadline) }
        }
    }

    /** Waits for the fade, lowers the volume smoothly to nothing by [deadline], then pauses. */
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
            if (remaining.value == 1 && p.isPlaying && duration != C.TIME_UNSET && duration > 0) {
                val fade = minOf(SONG_FADE_MS, duration / 2).coerceAtLeast(1)
                val left = duration - p.currentPosition
                setLevel(curve(left.toFloat() / fade))
            } else {
                setLevel(1f)
            }
            delay(if (level.value < 1f) 100 else 500)
        }
    }

    /** Pauses, ends the timer, and brings the volume back for next time. */
    private fun finish() {
        state.value = null
        chosenMinutes.value = null
        remaining.value = 0
        updateShakeSensor()
        job?.cancel()
        job = null
        player?.pause()
        setLevel(1f)
        completed.tryEmit(Unit)
    }

    /** Falls slowly at first and gently at the end, which sounds even to the ear. */
    private fun curve(fraction: Float) = fraction.coerceIn(0f, 1f).let { it * it }

    private fun setLevel(value: Float) {
        if (level.value == value) return
        level.value = value
        applyVolume()
    }

    /** Counts natural completions and restores volume if playback is paused during a fade. */
    internal val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (state.value != END_OF_SONG) return
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                if (remaining.value == 1) {
                    finish()
                    return
                }
                remaining.value--
            }
            setLevel(1f)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED && state.value == END_OF_SONG) finish()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && level.value < 1f && state.value != null) {
                val deadline = state.value
                if (deadline == END_OF_SONG) setLevel(1f)
                else if (deadline != null && deadline - SystemClock.elapsedRealtime() > 0) start(deadline)
            }
        }
    }
}
