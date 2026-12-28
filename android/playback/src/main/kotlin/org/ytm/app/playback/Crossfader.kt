// Drives Media3's ExoPlayer directly, which it marks unstable.
@file:OptIn(UnstableApi::class)

package org.ytm.app.playback

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Crossfading between songs (Settings, Crossfade), DJ style, on the two players of a
 * [PlayerSwitch]. Some seconds before the fade, the standby player gets the queue at the next
 * song and readies it, silent and paused. When the fade starts it plays from the top while the
 * active player carries on with the song ending; the two swap roles at once, so the session,
 * queue and notification move to the new song, and their volumes cross on equal-power curves,
 * each at its own normalized loudness, trimmed while they overlap so two loud songs don't clip.
 * The two players never play the same audio, so there's no seam to hide, and the next song is
 * already buffered, so there's no gap. A pause, skip or seek during the fade ends it at once.
 *
 * No crossfade in a Jam (everyone's position must match), with "end of this song" on the
 * sleep timer, on repeat-one, at the end of the queue, or for songs too short to fade.
 */
internal class Crossfader(
    private val players: PlayerSwitch,
    private val scope: CoroutineScope,
    /** The fade's length in ms, 0 when off. */
    private val fadeMs: () -> Long,
    /** Whether crossfading is allowed right now (not in a Jam, no end-of-song sleep timer). */
    private val allowed: () -> Boolean,
    /** A song's volume once its loudness is normalized, 0..1. */
    private val volumeOf: (MediaItem) -> Float,
    /** Sets the active player's volume again; it reads [incoming] for the fade's share. */
    private val applyVolume: () -> Unit,
    /** Analyze outro energy envelope to trigger fades on natural quiet dips. */
    private val smartAutomix: () -> Boolean = { false },
    /** Current short-term RMS energy (0..1) of the active player's audio stream. */
    private val currentEnergy: () -> Float = { 1f },
) {
    /** How much of its own volume the active player plays at: 0 → 1 while a new song fades in. */
    var incoming = 1f
        private set

    /** The standby, readied with the queue at the next song, for the fade starting at [start] in [song]. */
    private class Armed(val song: String, val next: String, val start: Long, val queue: List<String>)
    private var armed: Armed? = null
    /** The song fading out, on the player that's now the standby. */
    private var outgoing: ExoPlayer? = null
    private var fading: Job? = null
    private var watch: Job? = null
    private var lowEnergySinceMs: Long? = null
    private var lastLowEnergySong: String? = null
    private val watchActive = MutableStateFlow(false)

    private val attributes = AudioAttributes.DEFAULT
    /** While our own swap tells the listeners the song moved on, which isn't a skip. */
    private var swapping = false

    fun notifyConfigChanged() {
        refreshWatchState()
    }

    private fun refreshWatchState() {
        val shouldWatch = (fadeMs() > 0L && players.active.isPlaying) || fading != null
        watchActive.value = shouldWatch
        if (!shouldWatch && fading == null) disarm()
    }

    fun start() {
        players.player.addListener(activeEvents)
        refreshWatchState()
        watch = scope.launch {
            watchActive.collectLatest { active ->
                if (!active) return@collectLatest
                while (isActive) {
                    tick()
                    if (fadeMs() <= 0L && fading == null) {
                        watchActive.value = false
                        return@collectLatest
                    }
                    delay(if (nearEnd()) 100 else 500)
                }
            }
        }
    }

    fun release() {
        watch?.cancel()
        players.player.removeListener(activeEvents)
        finish()
        disarm()
    }

    private fun nearEnd(): Boolean {
        val active = players.active
        val duration = active.duration
        val extra = if (smartAutomix()) 18_000L else 10_000L
        return duration != C.TIME_UNSET && duration - active.currentPosition < fadeMs() + extra
    }

    /** Where the fade into the next song starts in the playing one, or null for none. */
    private fun fadeStart(): Long? {
        val active = players.active
        val fade = fadeMs()
        if (fade <= 0 || !allowed() || !active.isPlaying || active.repeatMode == Player.REPEAT_MODE_ONE) return null
        if (!active.hasNextMediaItem()) return null
        val duration = active.duration
        if (duration == C.TIME_UNSET || duration < fade * 2 + 10_000) return null
        return duration - fade
    }

    private fun tick() {
        if (fading != null) {
            // A Jam started, or the end-of-song sleep timer was set, mid-fade: the new song carries on alone.
            if (!allowed()) finish()
            return
        }
        val active = players.active
        val song = active.currentMediaItem
        val start = fadeStart()
        if (song == null || start == null) { disarm(); return }
        val position = active.currentPosition
        val queue = ids(active)
        val ready = armed
        val smart = smartAutomix()
        val armWindow = if (smart) 16_000L else 8_000L
        if (lastLowEnergySong != song.mediaId) {
            lastLowEnergySong = song.mediaId
            lowEnergySinceMs = null
        }
        val energy = currentEnergy()
        val now = SystemClock.elapsedRealtime()
        val lowStreakMs = if (smart && energy < SMART_AUTOMIX_QUIET_RMS) {
            val since = lowEnergySinceMs ?: now.also { lowEnergySinceMs = it }
            now - since
        } else {
            lowEnergySinceMs = null
            0L
        }
        val earlyTrigger = ready != null && shouldTriggerSmartAutomix(
            positionMs = position,
            durationMs = active.duration,
            baseFadeMs = fadeMs(),
            rmsLevel = energy,
            lowEnergyStreakMs = lowStreakMs,
            smartAutomix = smart,
        )
        when {
            ready != null && (ready.song != song.mediaId || ready.start != start || ready.queue != queue) -> disarm()
            // Ready the next song ahead, so it doesn't buffer when the fade starts.
            ready == null && position < start && start - position < armWindow -> arm(active, song, start, queue)
            ready != null && (position >= start || earlyTrigger) -> begin(ready, effectiveSmartFadeMs(fadeMs(), energy, smart))
        }
    }

    private fun ids(player: Player) = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }

    private fun arm(active: ExoPlayer, song: MediaItem, start: Long, queue: List<String>) {
        val next = active.nextMediaItemIndex
        if (next == C.INDEX_UNSET) return
        val into = players.standby
        into.stop()
        into.setMediaItems(List(active.mediaItemCount) { active.getMediaItemAt(it) }, next, 0)
        into.repeatMode = active.repeatMode
        into.shuffleModeEnabled = active.shuffleModeEnabled
        into.playbackParameters = active.playbackParameters
        into.skipSilenceEnabled = active.skipSilenceEnabled
        into.volume = 0f
        into.playWhenReady = false
        into.prepare()
        armed = Armed(song.mediaId, queue[next], start, queue)
    }

    private fun disarm() {
        if (armed == null) return
        armed = null
        val standby = players.standbyOrNull ?: return
        if (standby !== outgoing) {
            standby.stop()
            standby.clearMediaItems()
        }
    }

    private fun begin(ready: Armed, fadeDurationMs: Long = fadeMs()) {
        val out = players.active
        val into = players.standby
        // Not buffered in time, or something moved: this song ends as it always did.
        if (into.playbackState != Player.STATE_READY || into.currentMediaItem?.mediaId != ready.next) { disarm(); return }
        armed = null
        val volume = out.currentMediaItem?.let(volumeOf) ?: 1f
        incoming = 0f
        into.volume = 0f
        into.play()
        // The new song's player takes over audio focus and the headphones-unplugged pause.
        out.setAudioAttributes(attributes, false)
        out.setHandleAudioBecomingNoisy(false)
        into.setAudioAttributes(attributes, true)
        into.setHandleAudioBecomingNoisy(true)
        swapping = true
        try { players.swap() } finally { swapping = false }
        outgoing = out
        out.addListener(outgoingEvents)
        applyVolume()
        val length = (fadeDurationMs / into.playbackParameters.speed.coerceAtLeast(0.25f)).toLong().coerceAtLeast(500L)
        fading = scope.launch {
            val started = SystemClock.elapsedRealtime()
            while (isActive) {
                val f = ((SystemClock.elapsedRealtime() - started).toFloat() / length).coerceIn(0f, 1f)
                // Equal power: together as loud as one song all the way through. Their peaks can
                // still add past full scale, so both are trimmed a little while they overlap.
                val down = cos(f * PI.toFloat() / 2)
                val up = sin(f * PI.toFloat() / 2)
                val trim = 1f / sqrt((up + down).coerceAtLeast(1f))
                out.volume = volume * down * trim
                incoming = up * trim
                applyVolume()
                if (f >= 1f) break
                delay(25)
            }
            finish()
        }
    }

    /** Ends a fade now: the song fading out stops, and the new one is at its full volume. */
    private fun finish() {
        fading?.cancel()
        fading = null
        outgoing?.let { out ->
            out.removeListener(outgoingEvents)
            out.volume = 0f
            out.stop()
            out.clearMediaItems()
        }
        outgoing = null
        if (incoming != 1f) {
            incoming = 1f
            applyVolume()
        }
        refreshWatchState()
    }

    /** What the listener hears on the active player ends a fade early; a move there undoes readying. */
    private val activeEvents = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            refreshWatchState()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (swapping) return
            // Paused mid-fade (by hand, a call, unplugged headphones): the old song goes now.
            if (!playWhenReady) { finish(); disarm() }
            refreshWatchState()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (swapping) return
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || fading != null) finish()
            disarm()
            refreshWatchState()
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) { finish(); disarm() }
        }

        override fun onPlayerError(error: PlaybackException) { finish(); disarm() }
    }

    /** The song fading out reaching its end, or failing, is the end of the fade. */
    private val outgoingEvents = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = finish()
        override fun onPlaybackStateChanged(playbackState: Int) { if (playbackState == Player.STATE_ENDED) finish() }
        override fun onPlayerError(error: PlaybackException) = finish()
    }
}

internal const val SMART_AUTOMIX_QUIET_RMS = 0.045f
private const val SMART_AUTOMIX_STREAK_MS = 450L
private const val SMART_AUTOMIX_EARLY_WINDOW_MS = 8_000L

/**
 * Decides whether Smart Automix should trigger a crossfade early on a quiet outro dip.
 * Only fires inside the last `[baseFadeMs .. baseFadeMs + 8s]` of a track once RMS stays
 * below [SMART_AUTOMIX_QUIET_RMS] for at least [SMART_AUTOMIX_STREAK_MS].
 */
internal fun shouldTriggerSmartAutomix(
    positionMs: Long,
    durationMs: Long,
    baseFadeMs: Long,
    rmsLevel: Float,
    lowEnergyStreakMs: Long,
    smartAutomix: Boolean,
): Boolean {
    if (!smartAutomix || baseFadeMs <= 0L || durationMs <= 0L) return false
    val remaining = durationMs - positionMs
    if (remaining <= baseFadeMs || remaining > baseFadeMs + SMART_AUTOMIX_EARLY_WINDOW_MS) return false
    return rmsLevel < SMART_AUTOMIX_QUIET_RMS && lowEnergyStreakMs >= SMART_AUTOMIX_STREAK_MS
}

/**
 * Computes the effective crossfade length for Smart Automix: when the outgoing track has already
 * faded to a quiet tail, use a slightly tighter, crisper blend; when it's energetic, use the full fade.
 */
internal fun effectiveSmartFadeMs(baseFadeMs: Long, rmsLevel: Float, smartAutomix: Boolean): Long {
    if (!smartAutomix || baseFadeMs <= 0L) return baseFadeMs
    return if (rmsLevel < SMART_AUTOMIX_QUIET_RMS) {
        (baseFadeMs * 0.75f).toLong().coerceAtLeast(1500L)
    } else {
        baseFadeMs
    }
}
