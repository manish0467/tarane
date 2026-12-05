// Built on Media3's player internals (sources, data sources, the audio sink), which it marks unstable.
@file:OptIn(UnstableApi::class)

package org.ytm.app.playback

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi

import android.os.SystemClock
import android.app.PendingIntent
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.google.common.util.concurrent.ListenableFuture
import androidx.media3.common.*
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import android.os.Bundle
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

    private lateinit var jam: JamSession
    private lateinit var liveLyrics: LiveLyrics
    private var roomLock: PowerManager.WakeLock? = null
    private var roomActive = false
    private var emptyRoomNotification = false

    private fun roomChanged(active: Boolean) {
        roomActive = active
        if (active) {
            startService(Intent(this, PlaybackService::class.java))
            roomLock = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ytm:Jam")?.apply { acquire() }
        } else {
            roomLock?.release()
            roomLock = null
            if (emptyRoomNotification) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                emptyRoomNotification = false
            }
            if (!engine.playWhenReady) stopSelf()
        }
        triggerNotificationUpdate()
    }

    override fun onUpdateNotificationAsync(session: MediaSession, startInForegroundRequired: Boolean): ListenableFuture<Void?> {
        if (roomActive && engine.mediaItemCount == 0) {
            // Media3 omits its notification when the timeline is empty. A host can
            // still receive the first queue addition while the phone is locked.
            val channel = "jam-room"
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(channel, "Jam room", NotificationManager.IMPORTANCE_LOW))
            val notification = Notification.Builder(this, channel).setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Jam · ${JamControls.status.value.code}").setContentText("Waiting for songs")
                .setContentIntent(session.sessionActivity).setOngoing(true).build()
            startForeground(6132, notification)
            emptyRoomNotification = true
            return Futures.immediateVoidFuture()
        }
        if (emptyRoomNotification) {
            getSystemService(NotificationManager::class.java)?.cancel(6132)
            emptyRoomNotification = false
        }
        return super.onUpdateNotificationAsync(session, startInForegroundRequired || roomActive)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!roomActive) super.onTaskRemoved(rootIntent)
    }

    override fun onCreate() {
        super.onCreate()
        val music = (application as YtmApplication).music
        val streams = Streams(music)
        equalizer = SessionEqualizer(music)
        // The equalizer runs in the player's own audio path, ahead of speed and pitch.
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(EqAudioProcessor(equalizer.params)))
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()
        }
        engine = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(SongSources(this, music.downloads, music.songCache, streams))
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setUseLazyPreparation(true)
            .build()
        val queue = SongQueue(engine, music, scope)
        jam = JamSession(engine, queue, music, scope, ::roomChanged)
        JamControls.session = jam
        engine.addListener(jam)
        SleepTimer.player = engine
        engine.addListener(SleepTimer.listener)
        equalizer.apply(music.settings.current)
        engine.addListener(ListeningSession(engine, music, scope))
        engine.addListener(ListeningPing(engine, music, scope))
        // The next songs in the queue go into the song cache as one plays, for skipping ahead offline.
        engine.addListener(Preloader(music, streams, scope))
        liveLyrics = LiveLyrics(this, engine, queue, music, scope).also { it.start() }
        // The home-screen widget follows the song, its cover and play/pause.
        engine.addListener(object : Player.Listener {
            private var widget: Job? = null

            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_MEDIA_METADATA_CHANGED,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_TIMELINE_CHANGED)) {
                    widget?.cancel()
                    widget = scope.launch { NowPlayingWidget.show(this@PlaybackService, engine) }
                }
            }
        })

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
            music.settings.read()
            var previous = music.streamQuality()
            music.settings.values.filterNotNull().collect { preferences ->
                updateVolume()
                val parameters = PlaybackParameters(if (JamControls.status.value.code == null) preferences.speed else 1f, preferences.pitch)
                if (engine.playbackParameters != parameters) engine.playbackParameters = parameters
                equalizer.apply(preferences)
                if (engine.skipSilenceEnabled != preferences.skipSilence) engine.skipSilenceEnabled = preferences.skipSilence
                if (preferences.hideExplicit) queue.removeHidden()
                if (previous != music.streamQuality() && engine.playbackState in listOf(Player.STATE_READY, Player.STATE_BUFFERING)) {
                    // Recreate the source at the same position with the new format.
                    engine.stop()
                    engine.prepare()
                }
                previous = music.streamQuality()
            }
        }
        engine.addListener(object : Player.Listener {
            private var lastRefreshMs: Long? = null
            private var pending: Job? = null
            private var next: String? = null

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
                                try { if (music.downloads.local(it) == null && music.songCache.wholeKey(it) == null) streams.get(it) } catch (e: CancellationException) { throw e }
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
            // The skip buttons are custom commands: allow them, and offer them from the start.
            override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
                MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                    .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                        .add(SKIP_BACK).add(SKIP_FORWARD).build())
                    .setMediaButtonPreferences(skipButtons(music.settings.current.skipBackSeconds, music.settings.current.skipForwardSeconds))
                    .build()

            override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
                val seconds = when (customCommand.customAction) {
                    SKIP_BACK.customAction -> -music.settings.current.skipBackSeconds
                    SKIP_FORWARD.customAction -> music.settings.current.skipForwardSeconds
                    else -> return super.onCustomCommand(session, controller, customCommand, args)
                }
                skipBy(queue, seconds * 1000L)
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }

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
        // Follow the settings: new jumps get new buttons (and icons) in the notification.
        scope.launch {
            music.settings.values.filterNotNull().map { it.skipBackSeconds to it.skipForwardSeconds }.distinctUntilChanged()
                .collect { (back, forward) -> session.setMediaButtonPreferences(skipButtons(back, forward)) }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        session.takeIf { controllerInfo.uid == applicationInfo.uid || controllerInfo.isTrusted }

    override fun onDestroy() {
        liveLyrics.stop()
        JamControls.session = null
        SleepTimer.set(null)
        SleepTimer.player = null
        jam.leave(end = false)
        scope.cancel()
        NowPlayingWidget.clear(this)
        session.release()
        equalizer.release()
        engine.release()
        super.onDestroy()
    }
}

private val SKIP_BACK = SessionCommand("org.ytm.app.SKIP_BACK", Bundle.EMPTY)
private val SKIP_FORWARD = SessionCommand("org.ytm.app.SKIP_FORWARD", Bundle.EMPTY)

/** Android's own icon for a jump, so the notification says how far it goes. */
private fun backIcon(seconds: Int) = when (seconds) {
    5 -> CommandButton.ICON_SKIP_BACK_5
    15 -> CommandButton.ICON_SKIP_BACK_15
    30 -> CommandButton.ICON_SKIP_BACK_30
    else -> CommandButton.ICON_SKIP_BACK_10
}

private fun forwardIcon(seconds: Int) = when (seconds) {
    5 -> CommandButton.ICON_SKIP_FORWARD_5
    15 -> CommandButton.ICON_SKIP_FORWARD_15
    30 -> CommandButton.ICON_SKIP_FORWARD_30
    else -> CommandButton.ICON_SKIP_FORWARD_10
}

/**
 * Skip back and forward by seconds, beside previous and next in the notification and on
 * the lock screen (the secondary slots keep the main ones for changing songs).
 *
 * Android 13 and later draw the notification's buttons themselves, from the platform media
 * session, and Media3 hands that session only the buttons that may go in the overflow slot:
 * a button with only a secondary slot never reaches it. So each also allows the overflow,
 * which is where the system puts its custom actions, after previous, play and next.
 */
private fun skipButtons(back: Int, forward: Int) = listOf(
    CommandButton.Builder(backIcon(back)).setSessionCommand(SKIP_BACK).setDisplayName("Back $back seconds")
        .setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW).build(),
    CommandButton.Builder(forwardIcon(forward)).setSessionCommand(SKIP_FORWARD).setDisplayName("Forward $forward seconds")
        .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW).build(),
)

/** Jumps [deltaMs] within the song, kept inside it; through the session's player so Jam rules hold. */
fun skipBy(player: Player, deltaMs: Long) {
    if (!player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) return
    val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
    player.seekTo((player.currentPosition + deltaMs).coerceIn(0L, (duration - 1000L).coerceAtLeast(0L)))
}
