// Builds a second player from Media3's internals, which it marks unstable.
@file:OptIn(UnstableApi::class)

package org.ytm.app.playback

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Crossfading between songs (Settings, Crossfade), DJ style. A few seconds before a song
 * ends a second, silent-to-the-world "tail" player picks up its last seconds while the main
 * player moves on to the next song, and their volumes cross on equal-power curves, each at
 * its own song's normalized loudness. The main player stays the one the session, queue,
 * Jam, widget and notification follow; the tail is sound only, and goes the moment the fade
 * is done or anything interrupts it (a pause, a skip, a seek).
 *
 * No crossfade when it would be wrong: in a Jam (everyone's position must match), with
 * "end of this song" on the sleep timer, on repeat-one, at the end of the queue, for songs
 * too short to fade, and between songs of the same album, which play gapless as made.
 */
internal class Crossfader(
    context: Context,
    renderers: DefaultRenderersFactory,
    sources: MediaSource.Factory,
    private val engine: ExoPlayer,
    private val scope: CoroutineScope,
    /** The fade's length in ms, 0 when off. */
    private val fadeMs: () -> Long,
    /** Whether crossfading is allowed right now (not in a Jam, no end-of-song sleep timer). */
    private val allowed: () -> Boolean,
    /** A song's volume once its loudness is normalized, 0..1. */
    private val volumeOf: (MediaItem) -> Float,
    /** Sets the main player's volume again; it reads [incoming] for the fade's share. */
    private val applyVolume: () -> Unit,
) : Player.Listener {
    private val tail: ExoPlayer = ExoPlayer.Builder(context, renderers)
        .setMediaSourceFactory(sources)
        // The main player holds audio focus; the tail only finishes what it was playing.
        .setAudioAttributes(AudioAttributes.DEFAULT, false)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .build()

    /** How much of its own volume the main player plays at: 0 → 1 while the next song fades in. */
    var incoming = 1f
        private set

    /** The song and position the tail is ready to take over from, before the fade starts. */
    private var armed: Pair<String, Long>? = null
    private var fading: Job? = null
    /**
     * Our own skip to the next song (its id, and when), which shouldn't end the fade it starts.
     * The player reports it a moment later, so it's recognised by the song and a short window.
     */
    private var ownSkip: Pair<String, Long>? = null
    private var watch: Job? = null

    fun start() {
        engine.addListener(this)
        watch = scope.launch {
            while (isActive) {
                delay(if (nearEnd()) 100 else 500)
                check()
            }
        }
    }

    fun release() {
        watch?.cancel()
        engine.removeListener(this)
        stop()
        tail.release()
    }

    private fun nearEnd(): Boolean {
        val duration = engine.duration
        return duration != C.TIME_UNSET && duration - engine.currentPosition < fadeMs() + 8_000
    }

    /** Whether the playing song should crossfade into the next, and if so where the fade starts. */
    private fun fadeStart(): Long? {
        val fade = fadeMs()
        if (fade <= 0 || !allowed() || !engine.isPlaying || engine.repeatMode == Player.REPEAT_MODE_ONE) return null
        if (!engine.hasNextMediaItem()) return null
        val duration = engine.duration
        if (duration == C.TIME_UNSET || duration < fade * 2 + 10_000) return null
        val current = engine.currentMediaItem ?: return null
        val next = engine.getMediaItemAt(engine.nextMediaItemIndex)
        if (sameAlbum(current, next)) return null
        return duration - fade
    }

    private fun check() {
        if (fading != null) return
        val start = fadeStart()
        val current = engine.currentMediaItem
        if (start == null || current == null) { disarm(); return }
        val position = engine.currentPosition
        val key = current.mediaId to start
        when {
            // Ready the tail a few seconds ahead, paused where the fade will start, so it doesn't buffer then.
            position < start && start - position < 8_000 && armed != key -> {
                armed = key
                tail.setMediaItem(current, start)
                tail.playbackParameters = engine.playbackParameters
                tail.playWhenReady = false
                tail.prepare()
            }
            position >= start && armed == key -> begin(current)
            // Seeked past the fade's start before the tail was ready: this one ends as it always did.
            position >= start -> {}
        }
    }

    private fun begin(outgoing: MediaItem) {
        if (tail.playbackState != Player.STATE_READY) { disarm(); return }
        armed = null
        val volume = volumeOf(outgoing)
        tail.seekTo(engine.currentPosition)
        tail.volume = volume
        tail.play()
        incoming = 0f
        applyVolume()
        ownSkip = engine.getMediaItemAt(engine.nextMediaItemIndex).mediaId to SystemClock.elapsedRealtime()
        engine.seekToNextMediaItem()
        val length = (fadeMs() / engine.playbackParameters.speed.coerceAtLeast(0.25f)).toLong()
        fading = scope.launch {
            val started = SystemClock.elapsedRealtime()
            while (isActive) {
                val f = ((SystemClock.elapsedRealtime() - started).toFloat() / length).coerceIn(0f, 1f)
                // Equal power: the two together stay as loud as one song all the way through.
                tail.volume = volume * cos(f * PI.toFloat() / 2)
                incoming = sin(f * PI.toFloat() / 2)
                applyVolume()
                if (f >= 1f) break
                delay(30)
            }
            stop()
        }
    }

    /** Ends any fade now: the tail goes quiet and the main player is back at its full volume. */
    private fun stop() {
        fading?.cancel()
        fading = null
        disarm()
        if (incoming != 1f) {
            incoming = 1f
            applyVolume()
        }
    }

    private fun disarm() {
        if (armed == null && fading == null && tail.mediaItemCount == 0) return
        armed = null
        tail.stop()
        tail.clearMediaItems()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        // Paused mid-fade (by hand, a call, unplugged headphones): finish the fade at once.
        if (!playWhenReady) stop()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (!isOwnSkip(mediaItem)) stop()
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK && !isOwnSkip(newPosition.mediaItem)) stop()
    }

    private fun isOwnSkip(item: MediaItem?): Boolean {
        val (id, at) = ownSkip ?: return false
        return item?.mediaId == id && SystemClock.elapsedRealtime() - at < 1_000
    }

    private fun sameAlbum(a: MediaItem, b: MediaItem): Boolean {
        val album = a.mediaMetadata.albumTitle?.toString()?.trim().orEmpty()
        if (album.isEmpty() || !album.equals(b.mediaMetadata.albumTitle?.toString()?.trim(), ignoreCase = true)) return false
        val idA = a.mediaMetadata.extras?.getString("albumId")
        val idB = b.mediaMetadata.extras?.getString("albumId")
        // Same name, and the same album id where both have one (two albums can share a title).
        return idA.isNullOrBlank() || idB.isNullOrBlank() || idA == idB
    }
}
