package org.ytm.app.playback

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.ytm.app.core.MusicRepository
import uniffi.ytm_ffi.PlayReportHandle
import uniffi.ytm_ffi.YtmException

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

internal data class SongRef(
    val mediaId: String,
    val videoId: String,
)

internal data class StartedPlay<H>(
    val handle: H,
    val flushAtSeconds: List<Long>,
    val flushEverySeconds: Long,
)

internal interface HistoryReporter<H> {
    suspend fun reportPlay(videoId: String): StartedPlay<H>?
    suspend fun reportWatchtime(
        handle: H,
        fromSec: Double,
        toSec: Double,
        elapsedSec: Double,
        isFinal: Boolean,
    )
}

/**
 * Pure coroutine/state coordinator for YouTube playback and watch-time reporting.
 * Kept independent of Android framework stubs so opt-out cancellation, in-flight guards,
 * Jam deduplication, and bounded retries are directly unit-testable on the JVM.
 */
internal class YouTubeHistorySession<H>(
    private val scope: CoroutineScope,
    private val reporter: HistoryReporter<H>,
    private val isPlaying: () -> Boolean,
    private val currentPositionMs: () -> Long,
    private val currentSong: () -> SongRef?,
    private val historyEnabled: () -> Boolean,
    historyEnabledFlow: Flow<Boolean>,
    private val isOnline: () -> Boolean,
    isOnlineFlow: Flow<Boolean>,
    private val accountRevision: () -> Long,
    accountRevisionFlow: Flow<Long>,
    private val jamGuestRoom: () -> String?,
    jamGuestRoomFlow: Flow<String?>,
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
    private val retryBackoffMs: Long = 2_000L,
    private val maxReportAttempts: Int = MAX_REPORT_ATTEMPTS,
    private val shutdownScopeFactory: () -> CoroutineScope = { CoroutineScope(SupervisorJob() + Dispatchers.IO) },
    private val onError: (String, Exception) -> Unit = { op, e -> Log.w("YtmApp", "$op failed: ${e.javaClass.simpleName}") },
) {
    private class Play<H>(val item: SongRef, val accountRevision: Long) {
        var inFlight = false
        var reported = false
        var attempts = 0
        var nextRetryAtElapsedMs = 0L
        var timingInitialized = false
        var startedAtElapsedMs = 0L
        var initialPositionSec = 0.0
        var startJob: Job? = null
        var handle: H? = null
        var tracker: WatchtimeTracker? = null
    }

    private val dedup = PlayDeduplicator()
    private val watchtimeJobs = mutableSetOf<Job>()
    private var play: Play<H>? = null
    private var tickJob: Job? = null

    init {
        scope.launch {
            accountRevisionFlow.drop(1).collect {
                dedup.clear()
                abandon()
            }
        }
        scope.launch {
            jamGuestRoomFlow.distinctUntilChanged()
                .collect { guestRoom -> if (guestRoom == null) dedup.onJamLeft() }
        }
        scope.launch {
            historyEnabledFlow.distinctUntilChanged()
                .collect { enabled ->
                    if (!enabled) abandon()
                    else if (isPlaying()) {
                        if (play == null) play = currentSong()?.let { Play(it, accountRevision()) }
                        ensureStarted()
                    }
                }
        }
        scope.launch {
            isOnlineFlow.distinctUntilChanged()
                .collect { online ->
                    if (online && isPlaying()) {
                        if (play == null) play = currentSong()?.let { Play(it, accountRevision()) }
                        ensureStarted()
                    }
                }
        }
    }

    fun onTransition(song: SongRef?, isRepeat: Boolean) {
        when (dedup.onTransition(song?.mediaId, song?.videoId, isRepeat, jamGuestRoom())) {
            PlayDeduplicator.Transition.KEEP -> return
            PlayDeduplicator.Transition.SKIP_DUPLICATE -> {
                val item = song ?: return
                if (play?.item?.videoId == item.videoId) return
                finalizePlay(play, shuttingDown = false)
                play = Play<H>(item, accountRevision()).apply { reported = true }
            }
            PlayDeduplicator.Transition.START_NEW -> {
                finalizePlay(play, shuttingDown = false)
                play = song?.let { Play(it, accountRevision()) }
                if (isPlaying()) ensureStarted()
            }
        }
    }

    fun onIsPlayingChanged(playing: Boolean) {
        tickJob?.cancel()
        tickJob = null
        if (playing) {
            if (play == null) play = currentSong()?.let { Play(it, accountRevision()) }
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
                val elapsedSec = (clockMs() - current.startedAtElapsedMs).coerceAtLeast(0L) / 1000.0
                current.tracker?.updatePosition(currentPositionMs().coerceAtLeast(0L) / 1000.0, elapsedSec)
            }
        }
    }

    fun onSeek(newPositionMs: Long) {
        val current = play ?: return
        val posSec = newPositionMs.coerceAtLeast(0L) / 1000.0
        val tracker = current.tracker
        if (tracker != null) {
            val elapsedSec = (clockMs() - current.startedAtElapsedMs).coerceAtLeast(0L) / 1000.0
            tracker.onSeek(posSec, elapsedSec)
        } else if (current.timingInitialized) {
            current.initialPositionSec = posSec
            current.startedAtElapsedMs = clockMs()
        }
    }

    fun close() {
        tickJob?.cancel()
        tickJob = null
        val current = play
        if (current != null) {
            val elapsedSec = (clockMs() - current.startedAtElapsedMs).coerceAtLeast(0L) / 1000.0
            current.tracker?.updatePosition(currentPositionMs().coerceAtLeast(0L) / 1000.0, elapsedSec)
        }
        if (!historyEnabled()) {
            cancelWatchtimeJobs()
        }
        finalizePlay(current, shuttingDown = true)
        dedup.clear()
        play = null
    }

    private fun cancelWatchtimeJobs() {
        val jobs = synchronized(watchtimeJobs) {
            watchtimeJobs.toList().also { watchtimeJobs.clear() }
        }
        for (job in jobs) {
            job.cancel()
        }
    }

    private fun abandon() {
        val current = play
        current?.startJob?.cancel()
        current?.startJob = null
        current?.inFlight = false
        current?.attempts = 0
        current?.nextRetryAtElapsedMs = 0L
        if (current != null && !current.reported) {
            current.timingInitialized = false
        }
        current?.handle = null
        current?.tracker = null
        cancelWatchtimeJobs()
    }

    private fun ensureStarted() {
        val current = play ?: return
        if (current.reported || current.inFlight) return
        if (current.attempts >= maxReportAttempts) return
        if (!historyEnabled() || !isOnline() || !isPlaying()) return
        val nowMs = clockMs()
        if (current.attempts > 0 && nowMs < current.nextRetryAtElapsedMs) return

        current.inFlight = true
        if (!current.timingInitialized) {
            current.timingInitialized = true
            current.startedAtElapsedMs = nowMs
            current.initialPositionSec = currentPositionMs().coerceAtLeast(0L) / 1000.0
        }

        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                ensureActive()
                if (play !== current || !historyEnabled() || accountRevision() != current.accountRevision) {
                    return@launch
                }
                val report = reporter.reportPlay(current.item.videoId)
                if (play !== current || !historyEnabled() || accountRevision() != current.accountRevision) {
                    return@launch
                }
                if (report == null) {
                    current.attempts = maxReportAttempts
                    return@launch
                }
                current.reported = true
                dedup.markReported(current.item.mediaId, current.item.videoId, jamGuestRoom())
                current.handle = report.handle
                current.tracker = WatchtimeTracker(
                    flushAtSeconds = report.flushAtSeconds,
                    flushEverySeconds = report.flushEverySeconds,
                    initialPositionSec = current.initialPositionSec,
                )
                if (isPlaying()) {
                    val elapsedSec = (clockMs() - current.startedAtElapsedMs).coerceAtLeast(0L) / 1000.0
                    current.tracker?.updatePosition(currentPositionMs().coerceAtLeast(0L) / 1000.0, elapsedSec)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError("YouTube history", e)
                if (play === current) {
                    if (isTransientFailure(e)) {
                        current.attempts += 1
                        if (current.attempts < maxReportAttempts) {
                            current.nextRetryAtElapsedMs = clockMs() + retryDelayMs(e, current.attempts)
                        }
                    } else {
                        current.attempts = maxReportAttempts
                    }
                }
            } finally {
                current.inFlight = false
            }
        }
        current.startJob = job
        job.invokeOnCompletion {
            if (current.startJob === job) {
                current.startJob = null
            }
        }
        job.start()
    }

    internal fun tick() {
        val current = play ?: return
        if (!historyEnabled() || accountRevision() != current.accountRevision) {
            abandon()
            return
        }
        if (!current.reported) {
            ensureStarted()
            return
        }
        val handle = current.handle ?: return
        val tracker = current.tracker ?: return
        val posSec = currentPositionMs().coerceAtLeast(0L) / 1000.0
        val elapsedSec = (clockMs() - current.startedAtElapsedMs).coerceAtLeast(0L) / 1000.0
        val flush = tracker.onTick(posSec, elapsedSec) ?: return
        launchWatchtime(
            dispatchScope = scope,
            targetAccountRevision = current.accountRevision,
            handle = handle,
            flush = flush,
        )
    }

    private fun finalizePlay(old: Play<H>?, shuttingDown: Boolean) {
        if (old == null) return
        old.startJob?.cancel()
        old.startJob = null
        old.inFlight = false
        val handle = old.handle ?: return
        val tracker = old.tracker ?: return
        old.handle = null
        old.tracker = null
        if (!historyEnabled() ||
            accountRevision() != old.accountRevision ||
            !isOnline()
        ) return
        val elapsedSec = (clockMs() - old.startedAtElapsedMs).coerceAtLeast(0L) / 1000.0
        val flush = tracker.finish(elapsedSec)
        val dispatchScope = if (shuttingDown) shutdownScopeFactory() else scope
        launchWatchtime(
            dispatchScope = dispatchScope,
            targetAccountRevision = old.accountRevision,
            handle = handle,
            flush = flush,
            timeoutMs = 5_000L,
        )
    }

    private fun launchWatchtime(
        dispatchScope: CoroutineScope,
        targetAccountRevision: Long,
        handle: H,
        flush: WatchtimeTracker.Flush,
        timeoutMs: Long? = null,
    ) {
        val job = dispatchScope.launch(start = CoroutineStart.LAZY) {
            try {
                ensureActive()
                if (!historyEnabled() || accountRevision() != targetAccountRevision) return@launch
                if (timeoutMs != null) {
                    withTimeout(timeoutMs) {
                        ensureActive()
                        if (!historyEnabled() || accountRevision() != targetAccountRevision) return@withTimeout
                        reporter.reportWatchtime(handle, flush.fromSec, flush.toSec, flush.elapsedSec, flush.isFinal)
                    }
                } else {
                    reporter.reportWatchtime(handle, flush.fromSec, flush.toSec, flush.elapsedSec, flush.isFinal)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError("YouTube watchtime", e)
            }
        }
        synchronized(watchtimeJobs) { watchtimeJobs.add(job) }
        job.invokeOnCompletion { synchronized(watchtimeJobs) { watchtimeJobs.remove(job) } }
        job.start()
    }

    private fun retryDelayMs(e: Exception, attempt: Int): Long {
        if (e is YtmException.RateLimited) {
            val retryAfter = e.retryAfterMs?.toLong()
            if (retryAfter != null) {
                return retryAfter.coerceIn(retryBackoffMs, 30_000L)
            }
        }
        return retryBackoffMs * attempt
    }

    private fun isTransientFailure(e: Exception): Boolean = when (e) {
        is YtmException.InvalidArgument,
        is YtmException.SignInRequired,
        is YtmException.Unavailable,
        is YtmException.AccountChanged,
        is YtmException.ChallengeFailed,
        -> false
        else -> true
    }

    companion object {
        const val MAX_REPORT_ATTEMPTS = 3
    }
}

/**
 * Reports signed-in playback to YouTube (`report_play` + periodic `report_watchtime`) so
 * songs played in Tarane show up in YouTube Music history, Recap and recommendations.
 */
internal class YouTubeHistory(
    private val player: Player,
    music: MusicRepository,
    scope: CoroutineScope,
) : Player.Listener {
    private val session = YouTubeHistorySession(
        scope = scope,
        reporter = object : HistoryReporter<PlayReportHandle> {
            override suspend fun reportPlay(videoId: String): StartedPlay<PlayReportHandle>? {
                val report = music.client().reportPlay(videoId) ?: return null
                return StartedPlay(
                    handle = report.handle,
                    flushAtSeconds = report.flushAtSeconds.map { it.toLong() },
                    flushEverySeconds = report.flushEverySeconds.toLong(),
                )
            }

            override suspend fun reportWatchtime(
                handle: PlayReportHandle,
                fromSec: Double,
                toSec: Double,
                elapsedSec: Double,
                isFinal: Boolean,
            ) {
                music.client().reportWatchtime(handle, fromSec, toSec, elapsedSec, isFinal)
            }
        },
        isPlaying = { player.isPlaying },
        currentPositionMs = { player.currentPosition },
        currentSong = { player.currentMediaItem?.toSongRef() },
        historyEnabled = { music.settings.current.youtubeHistory },
        historyEnabledFlow = music.settings.values.filterNotNull().map { it.youtubeHistory },
        isOnline = { music.isOnline.value },
        isOnlineFlow = music.isOnline,
        accountRevision = { music.accountRevision.value },
        accountRevisionFlow = music.accountRevision,
        jamGuestRoom = { JamControls.status.value.let { if (it.guest) it.code else null } },
        jamGuestRoomFlow = JamControls.status.map { if (it.guest) it.code else null },
    )

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        session.onTransition(
            song = mediaItem?.toSongRef(),
            isRepeat = reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT,
        )
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        session.onIsPlayingChanged(isPlaying)
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        if (reason != Player.DISCONTINUITY_REASON_SEEK) return
        session.onSeek(newPosition.positionMs)
    }

    fun close() {
        session.close()
    }
}

private fun MediaItem.toSongRef() = SongRef(mediaId = mediaId, videoId = videoId)
