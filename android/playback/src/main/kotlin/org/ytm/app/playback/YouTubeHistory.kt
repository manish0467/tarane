package org.ytm.app.playback

import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.ytm.app.core.MusicRepository
import uniffi.ytm_ffi.PlayReportHandle

/**
 * Pure schedule and stretch tracker for YouTube watchtime pings (`10s, 20s, 30s`, then
 * every `flushEverySeconds`). Seeks reset the current stretch; pauses do not advance it.
 */
internal class WatchtimeTracker(
    flushAtSeconds: List<Long>,
    flushEverySeconds: Long,
    initialPositionSec: Double,
) {
    data class Flush(
        val fromSec: Double,
        val toSec: Double,
        val elapsedSec: Double,
        val isFinal: Boolean,
    )

    private val everySec = flushEverySeconds.coerceAtLeast(1L).toDouble()
    private val schedule = flushAtSeconds.iterator()
    private var nextDueSec = nextStep(0.0)
    private var fromSec = initialPositionSec.coerceAtLeast(0.0)
    private var atSec = fromSec
    private var lastElapsedSec = 0.0

    private fun nextStep(currentDue: Double): Double {
        val candidate = if (schedule.hasNext()) schedule.next().toDouble() else currentDue + everySec
        return if (candidate > currentDue) candidate else currentDue + everySec
    }

    fun onSeek(positionSec: Double, elapsedSec: Double) {
        val now = positionSec.coerceAtLeast(0.0)
        fromSec = now
        atSec = now
        lastElapsedSec = maxOf(lastElapsedSec, elapsedSec.coerceAtLeast(0.0))
    }

    fun updatePosition(positionSec: Double, elapsedSec: Double) {
        val now = positionSec.coerceAtLeast(0.0)
        val elapsed = elapsedSec.coerceAtLeast(0.0)
        val dt = (elapsed - lastElapsedSec).coerceAtLeast(0.0)
        // A seek starts a new stretch instead of reporting the skipped gap as listened.
        if (now < atSec || now > atSec + dt * 2.5 + 5.0) {
            fromSec = now
        }
        atSec = now
        lastElapsedSec = maxOf(lastElapsedSec, elapsed)
    }

    fun onTick(positionSec: Double, elapsedSec: Double): Flush? {
        updatePosition(positionSec, elapsedSec)
        if (elapsedSec < nextDueSec) return null
        while (nextDueSec <= elapsedSec) {
            nextDueSec = nextStep(nextDueSec)
        }
        if (atSec <= fromSec) return null
        val flush = Flush(fromSec, atSec, elapsedSec.coerceAtLeast(0.0), isFinal = false)
        fromSec = atSec
        return flush
    }

    fun finish(elapsedSec: Double): Flush {
        val flush = Flush(fromSec, atSec, elapsedSec.coerceAtLeast(0.0), isFinal = true)
        fromSec = atSec
        return flush
    }
}

/**
 * Keeps resume, queue reorders (`PLAYLIST_CHANGED`), and Jam guest catch-ups from
 * double-counting a song that was already reported to YouTube history.
 */
internal class PlayDeduplicator {
    enum class Transition { KEEP, START_NEW, SKIP_DUPLICATE }

    private var activeMediaId: String? = null
    private var lastJamKey: Pair<String, String>? = null

    fun onTransition(
        mediaId: String?,
        videoId: String?,
        isRepeat: Boolean,
        jamGuestRoom: String?,
    ): Transition {
        if (jamGuestRoom == null) lastJamKey = null
        if (mediaId == null || videoId == null) {
            activeMediaId = null
            return Transition.START_NEW
        }
        if (!isRepeat && mediaId == activeMediaId) {
            return Transition.KEEP
        }
        if (!isRepeat && jamGuestRoom != null && lastJamKey == (jamGuestRoom to videoId)) {
            activeMediaId = mediaId
            return Transition.SKIP_DUPLICATE
        }
        activeMediaId = mediaId
        if (jamGuestRoom != null && lastJamKey?.second != videoId) {
            lastJamKey = null
        }
        return Transition.START_NEW
    }

    fun markReported(mediaId: String, videoId: String, jamGuestRoom: String?) {
        activeMediaId = mediaId
        lastJamKey = jamGuestRoom?.let { it to videoId }
    }

    fun onJamLeft() {
        lastJamKey = null
    }

    fun clear() {
        activeMediaId = null
        lastJamKey = null
    }
}

/**
 * Reports signed-in playback to YouTube (`report_play` + periodic `report_watchtime`) so
 * songs played in Tarane show up in YouTube Music history, Recap and recommendations.
 */
internal class YouTubeHistory(
    private val player: Player,
    private val music: MusicRepository,
    private val scope: CoroutineScope,
) : Player.Listener {
    private class Play(val item: MediaItem, val accountRevision: Long) {
        var started = false
        var startedAtElapsedMs = 0L
        var startJob: Job? = null
        var handle: PlayReportHandle? = null
        var tracker: WatchtimeTracker? = null
    }

    private val dedup = PlayDeduplicator()
    private var play: Play? = null
    private var tickJob: Job? = null

    init {
        scope.launch {
            music.accountRevision.drop(1).collect {
                dedup.clear()
                abandon()
            }
        }
        scope.launch {
            JamControls.status.map { if (it.guest) it.code else null }.distinctUntilChanged()
                .collect { guestRoom -> if (guestRoom == null) dedup.onJamLeft() }
        }
        scope.launch {
            music.settings.values.filterNotNull().map { it.youtubeHistory }.distinctUntilChanged()
                .collect { enabled ->
                    if (!enabled) abandon()
                    else if (player.isPlaying) {
                        if (play == null) play = player.currentMediaItem?.let { Play(it, music.accountRevision.value) }
                        ensureStarted()
                    }
                }
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val jamGuestRoom = JamControls.status.value.let { if (it.guest) it.code else null }
        val isRepeat = reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
        when (dedup.onTransition(mediaItem?.mediaId, mediaItem?.videoId, isRepeat, jamGuestRoom)) {
            PlayDeduplicator.Transition.KEEP -> return
            PlayDeduplicator.Transition.SKIP_DUPLICATE -> {
                val item = mediaItem ?: return
                if (play?.item?.videoId == item.videoId) return
                finalizePlay(play, shuttingDown = false)
                play = Play(item, music.accountRevision.value).apply { started = true }
            }
            PlayDeduplicator.Transition.START_NEW -> {
                finalizePlay(play, shuttingDown = false)
                play = mediaItem?.let { Play(it, music.accountRevision.value) }
                if (player.isPlaying) ensureStarted()
            }
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        tickJob?.cancel()
        tickJob = null
        if (isPlaying) {
            if (play == null) play = player.currentMediaItem?.let { Play(it, music.accountRevision.value) }
            ensureStarted()
            tickJob = scope.launch {
                while (isActive) {
                    delay(1_000)
                    tick()
                }
            }
        } else {
            val current = play
            if (current != null) {
                val elapsedSec = (SystemClock.elapsedRealtime() - current.startedAtElapsedMs).coerceAtLeast(0L) / 1000.0
                current.tracker?.updatePosition(player.currentPosition.coerceAtLeast(0L) / 1000.0, elapsedSec)
            }
        }
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        if (reason != Player.DISCONTINUITY_REASON_SEEK) return
        val current = play ?: return
        val elapsedSec = (SystemClock.elapsedRealtime() - current.startedAtElapsedMs).coerceAtLeast(0L) / 1000.0
        current.tracker?.onSeek(newPosition.positionMs.coerceAtLeast(0L) / 1000.0, elapsedSec)
    }

    fun close() {
        tickJob?.cancel()
        tickJob = null
        val current = play
        if (current != null) {
            val elapsedSec = (SystemClock.elapsedRealtime() - current.startedAtElapsedMs).coerceAtLeast(0L) / 1000.0
            current.tracker?.updatePosition(player.currentPosition.coerceAtLeast(0L) / 1000.0, elapsedSec)
        }
        finalizePlay(current, shuttingDown = true)
        dedup.clear()
        play = null
    }

    private fun abandon() {
        play?.startJob?.cancel()
        play?.startJob = null
        play?.handle = null
        play?.tracker = null
    }

    private fun ensureStarted() {
        val current = play ?: return
        if (current.started) return
        if (!music.settings.current.youtubeHistory || !music.isOnline.value || !player.isPlaying) return
        current.started = true
        dedup.markReported(
            current.item.mediaId,
            current.item.videoId,
            JamControls.status.value.let { if (it.guest) it.code else null },
        )
        current.startedAtElapsedMs = SystemClock.elapsedRealtime()
        val initialPosSec = player.currentPosition.coerceAtLeast(0L) / 1000.0
        current.startJob = scope.launch {
            quietly("YouTube history") {
                val report = music.client().reportPlay(current.item.videoId) ?: return@quietly
                if (play !== current || !music.settings.current.youtubeHistory ||
                    music.accountRevision.value != current.accountRevision
                ) return@quietly
                current.handle = report.handle
                current.tracker = WatchtimeTracker(
                    flushAtSeconds = report.flushAtSeconds.map { it.toLong() },
                    flushEverySeconds = report.flushEverySeconds.toLong(),
                    initialPositionSec = initialPosSec,
                )
            }
        }
    }

    private fun tick() {
        val current = play ?: return
        if (!music.settings.current.youtubeHistory || music.accountRevision.value != current.accountRevision) {
            abandon()
            return
        }
        val handle = current.handle ?: return
        val tracker = current.tracker ?: return
        val posSec = player.currentPosition.coerceAtLeast(0L) / 1000.0
        val elapsedSec = (SystemClock.elapsedRealtime() - current.startedAtElapsedMs).coerceAtLeast(0L) / 1000.0
        val flush = tracker.onTick(posSec, elapsedSec) ?: return
        scope.launch {
            quietly("YouTube watchtime") {
                music.client().reportWatchtime(handle, flush.fromSec, flush.toSec, flush.elapsedSec, isFinal = false)
            }
        }
    }

    private fun finalizePlay(old: Play?, shuttingDown: Boolean) {
        if (old == null) return
        old.startJob?.cancel()
        val handle = old.handle ?: return
        val tracker = old.tracker ?: return
        if (!music.settings.current.youtubeHistory ||
            music.accountRevision.value != old.accountRevision ||
            !music.isOnline.value
        ) return
        val elapsedSec = (SystemClock.elapsedRealtime() - old.startedAtElapsedMs).coerceAtLeast(0L) / 1000.0
        val flush = tracker.finish(elapsedSec)
        val dispatchScope = if (shuttingDown) CoroutineScope(SupervisorJob() + Dispatchers.IO) else scope
        dispatchScope.launch {
            quietly("YouTube watchtime") {
                withTimeout(5_000) {
                    music.client().reportWatchtime(handle, flush.fromSec, flush.toSec, flush.elapsedSec, isFinal = true)
                }
            }
        }
    }
}
