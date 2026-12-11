package org.ytm.app.playback

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.PlayRow
import uniffi.ytm_ffi.ScrobbleAccounts
import uniffi.ytm_ffi.ScrobbleService
import uniffi.ytm_ffi.ScrobbleTrack
import uniffi.ytm_ffi.SponsorSegment
import kotlin.math.abs

internal class ListeningSession(
    private val player: Player,
    private val music: MusicRepository,
    private val scope: CoroutineScope,
) : Player.Listener {
    private class Play(val item: MediaItem) {
        var startedAt: Long? = null
        var playedMs = 0L
        var segmentRequest: Job? = null
        var segments = emptyList<SponsorSegment>()
        val skipped = mutableSetOf<SponsorSegment>()
        val announced = mutableSetOf<ScrobbleService>()
        val submitted = mutableSetOf<ScrobbleService>()
        /** Written to the phone's play log (once per play). */
        var logged = false
        /** Counted in the listening session ([ListeningTrail]). */
        var heard = false
    }

    private data class Sample(val position: Long, val at: Long, val speed: Float)
    private var sample: Sample? = null
    private var play: Play? = null
    private var tickJob: Job? = null

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        play?.segmentRequest?.cancel()
        play = mediaItem?.let(::Play)
        sample = null
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        sample = null
    }

    override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
        sample = null
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        sample = null
        tickJob?.cancel()
        tickJob = if (isPlaying) scope.launch {
            while (isActive) {
                tick()
                delay(200)
            }
        } else null
    }

    private fun tick() {
        val current = play ?: return
        val position = player.currentPosition
        val elapsed = SystemClock.elapsedRealtime()
        val speed = player.playbackParameters.speed
        val old = sample
        // The player's position moves in steps on some phones: still for a few ticks, then a
        // jump. So time is measured from the last change, and a step counts as far as the time
        // since allows (a seek resets the sample, and counts nothing).
        if (old == null || position != old.position) sample = Sample(position, elapsed, speed)
        if (old != null) {
            val advanced = position - old.position
            if (advanced > 0) current.playedMs += minOf(advanced, ((elapsed - old.at) * old.speed).toLong() + 250)
        }

        if (current.startedAt == null) current.startedAt = System.currentTimeMillis() / 1000
        val duration = player.duration
        if (!current.heard && current.playedMs >= if (duration > 0) minOf(30_000, duration / 2) else 30_000) {
            current.heard = true
            ListeningTrail.played(current.item.toTrack())
        }
        val preferences = music.settings.current
        if (preferences.sponsorBlock && !JamControls.status.value.guest) skip(current, position, duration)

        val metadata = current.item.mediaMetadata
        // The phone's own play log, for Smart Offline and Replay: the scrobbling rule, no account needed.
        if (!current.logged && duration >= 30_000 && current.playedMs >= minOf(duration / 2, 240_000)) {
            current.logged = true
            val extras = metadata.extras
            val row = PlayRow(
                videoId = current.item.videoId,
                title = metadata.title?.toString().orEmpty(),
                artist = extras?.getString("artist") ?: metadata.artist?.toString().orEmpty(),
                artistId = extras?.getStringArray("artistIds")?.firstOrNull { !it.isNullOrBlank() },
                album = metadata.albumTitle?.toString(),
                albumId = extras?.getString("albumId"),
                cover = metadata.artworkUri?.toString(),
                durationMs = duration,
                playedAt = (current.startedAt ?: System.currentTimeMillis() / 1000) * 1000,
                listenedMs = current.playedMs,
                jamId = JamControls.status.value.logId,
                addedBy = JamControls.addedBy(current.item.videoId),
            )
            scope.launch { quietly("Play log") { music.plays.record(row) } }
        }
        val artist = metadata.extras?.getString("artist")?.takeIf(String::isNotBlank) ?: return
        val title = metadata.title?.toString()?.takeIf(String::isNotBlank) ?: return
        val accounts = music.scrobbleAccounts.value ?: return
        for (service in ScrobbleService.entries) {
            if (!preferences.scrobbles(service) || !accounts.connected(service)) continue
            val announce = current.announced.add(service)
            val submit = duration >= 30_000 && current.playedMs >= minOf(duration / 2, 240_000) &&
                current.submitted.add(service)
            if (!announce && !submit) continue
            val track = ScrobbleTrack(
                current.item.videoId, title, artist, metadata.artist?.toString().orEmpty(),
                metadata.albumTitle?.toString(), duration.takeIf { it > 0 }?.toULong(),
                checkNotNull(current.startedAt),
            )
            if (announce) scope.launch {
                quietly("Now playing") { music.client().scrobbleNowPlaying(service, track) }
            }
            if (submit) {
                scope.launch {
                    quietly("Scrobble") {
                        music.client().scrobble(service, track)
                        music.refreshScrobbleAccounts()
                    }
                }
            }
        }
    }

    private fun skip(current: Play, position: Long, duration: Long) {
        if (current.segmentRequest == null) {
            current.segmentRequest = scope.launch {
                quietly("SponsorBlock") { current.segments = music.client().sponsorSegments(current.item.videoId) }
            }
        }
        if (duration <= 0 || !player.isCurrentMediaItemSeekable || music.scrubbingMediaId == current.item.mediaId) return
        val segment = current.segments.firstOrNull {
            it !in current.skipped &&
                (it.videoDurationMs?.let { cut -> abs(cut.toLong() - duration) < 3_000 } != false) &&
                position >= it.startMs.toLong() && position < minOf(duration, it.endMs.toLong()) - 300
        } ?: return
        current.skipped.add(segment)
        // Do not count the skipped interval toward the scrobble threshold.
        sample = null
        player.seekTo(minOf(duration, segment.endMs.toLong()))
        Log.i("YtmApp", "SponsorBlock skipped ${segment.category}")
    }
}

private fun ScrobbleAccounts.connected(service: ScrobbleService) = when (service) {
    ScrobbleService.LAST_FM -> lastFm != null
    ScrobbleService.LISTEN_BRAINZ -> listenBrainz != null
}

internal suspend fun quietly(operation: String, action: suspend () -> Unit) {
    try {
        action()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("YtmApp", "$operation failed: ${e.javaClass.simpleName}")
    }
}
