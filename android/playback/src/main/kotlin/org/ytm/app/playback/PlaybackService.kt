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
import kotlin.math.pow

class PlaybackService : MediaLibraryService() {
    private lateinit var session: MediaLibrarySession
    private lateinit var engine: ExoPlayer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        val music = (application as YtmApplication).music
        val streams = Streams(music)
        engine = ExoPlayer.Builder(this)
            .setMediaSourceFactory(SongSources(streams))
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setUseLazyPreparation(true)
            .build()
        engine.addListener(object : Player.Listener {
            private var lastRefreshMs: Long? = null
            private var pending: Job? = null
            private var next: String? = null

            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                lastRefreshMs = null
                engine.volume = 1f
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_TIMELINE_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) {
                    val gain = streams.loudness(player.currentMediaItem?.videoId.orEmpty()) ?: 0f
                    engine.volume = 10.0.pow(-gain / 20.0).toFloat().coerceIn(0f, 1f)
                    val id = player.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }?.let { player.getMediaItemAt(it).videoId }
                    if (next != id) {
                        next = id
                        pending?.cancel()
                        pending = id?.let {
                            scope.launch {
                                try { streams.get(it) } catch (e: CancellationException) { throw e }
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
        val queue = SongQueue(engine, music, scope)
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
        engine.release()
        super.onDestroy()
    }
}
