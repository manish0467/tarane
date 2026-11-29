package org.ytm.app.playback

import android.os.SystemClock
import android.app.PendingIntent
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.google.common.util.concurrent.Futures
import kotlinx.coroutines.*
import org.ytm.app.core.YtmApplication
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import uniffi.ytm_ffi.ScrobbleService
import kotlin.math.pow

class PlaybackService : MediaLibraryService() {
    private lateinit var session: MediaLibrarySession
    private lateinit var engine: ExoPlayer
    private lateinit var equalizer: SessionEqualizer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        val music = (application as YtmApplication).music
        val streams = Streams(music)
        engine = ExoPlayer.Builder(this)
            .setMediaSourceFactory(SongSources(this, music.downloads, streams))
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setUseLazyPreparation(true)
            .build()
        val queue = SongQueue(engine, music, scope)
        equalizer = SessionEqualizer(music)
        equalizer.bind(engine.audioSessionId)
        engine.addListener(ListeningSession(engine, music, scope))

        scope.launch {
            val preferences = music.settings.values.filterNotNull()
                .map { it.lastFm to it.listenBrainz }.distinctUntilChanged()
            val changes = combine(music.networkRevision, preferences) { _, _ -> Unit }
            val periodic = flow {
                while (currentCoroutineContext().isActive) {
                    delay(120_000)
                    emit(Unit)
                }
            }
            merge(changes, periodic).collect {
                val enabled = ScrobbleService.entries.filter { music.settings.current.scrobbles(it) }
                if (enabled.isNotEmpty()) quietly("Scrobble retry") {
                    val client = music.client()
                    music.refreshScrobbleAccounts()
                    coroutineScope { enabled.forEach { service -> launch { client.retryScrobbles(service) } } }
                    music.refreshScrobbleAccounts()
                }
            }
        }
        fun updateVolume() {
            val loudness = if (music.settings.current.normalize) {
                streams.loudness(engine.currentMediaItem?.videoId.orEmpty())
            } else null
            engine.volume = 10.0.pow(-(loudness ?: 0f) / 20.0).toFloat().coerceIn(0f, 1f)
        }
        scope.launch {
            var previous = music.settings.read().quality
            music.settings.values.filterNotNull().collect { preferences ->
                updateVolume()
                val parameters = PlaybackParameters(preferences.speed, preferences.pitch)
                if (engine.playbackParameters != parameters) engine.playbackParameters = parameters
                equalizer.apply(preferences)
                if (preferences.hideExplicit) queue.removeHidden()
                if (previous != preferences.quality && engine.playbackState in listOf(Player.STATE_READY, Player.STATE_BUFFERING)) {
                    // Recreate the source at the same position with the new format.
                    engine.stop()
                    engine.prepare()
                }
                previous = preferences.quality
            }
        }
        engine.addListener(object : Player.Listener {
            private var lastRefreshMs: Long? = null
            private var pending: Job? = null
            private var next: String? = null

            override fun onAudioSessionIdChanged(audioSessionId: Int) = equalizer.bind(audioSessionId)

            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                lastRefreshMs = null
                engine.volume = 1f
                if (music.settings.current.hideExplicit) queue.removeHidden()
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_TIMELINE_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) {
                    updateVolume()
                    val id = player.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }?.let { player.getMediaItemAt(it).videoId }
                    if (next != id) {
                        next = id
                        pending?.cancel()
                        pending = id?.let {
                            scope.launch {
                                try { if (music.downloads.local(it) == null) streams.get(it) } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { /* Preparation retries when this item plays. */ }
                            }
                        }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val now = SystemClock.elapsedRealtime()
                val recentlyRetried = lastRefreshMs?.let { now - it < 30_000 } == true
                if (!recentlyRetried && generateSequence<Throwable>(error) { it.cause }.any { it is RefreshStream }) {
                    lastRefreshMs = now
                    // Rebuild the source at the retained position, including a fresh HLS
                    // playlist if the rejected URL belonged to an individual segment.
                    engine.prepare()
                }
            }
        })
        val callback = object : MediaLibrarySession.Callback {
            override fun onAddMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo,
                mediaItems: List<MediaItem>) = Futures.immediateFuture(mediaItems.map { item ->
                item.buildUpon().setUri("ytm://song/${item.videoId}").build()
            })
        }
        session = MediaLibrarySession.Builder(this, queue, callback).apply {
            packageManager.getLaunchIntentForPackage(packageName)?.let {
                setSessionActivity(PendingIntent.getActivity(this@PlaybackService, 0, it, PendingIntent.FLAG_IMMUTABLE))
            }
        }.build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        session.takeIf { controllerInfo.uid == applicationInfo.uid || controllerInfo.isTrusted }

    override fun onDestroy() {
        scope.cancel()
        session.release()
        equalizer.release()
        engine.release()
        super.onDestroy()
    }
}
