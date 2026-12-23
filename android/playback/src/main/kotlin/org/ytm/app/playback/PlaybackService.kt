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
import androidx.media3.session.LibraryResult
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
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
    private lateinit var crossfader: Crossfader
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var jam: JamSession
    private lateinit var liveLyrics: LiveLyrics
    private lateinit var youtubeHistory: YouTubeHistory
    private lateinit var dj: DjVoice
    private lateinit var resumeStore: PlaybackResumeStore
    private var resumeSaveJob: Job? = null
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

    private fun savePlaybackStateAsync() {
        if (!::resumeStore.isInitialized || !::engine.isInitialized) return
        if (JamControls.status.value.guest) return
        val snapshot = resumeStore.capture(engine)
        resumeSaveJob?.cancel()
        resumeSaveJob = scope.launch(Dispatchers.IO) {
            resumeStore.save(snapshot)
        }
    }

    private fun savePlaybackStateSync() {
        if (!::resumeStore.isInitialized || !::engine.isInitialized) return
        if (JamControls.status.value.guest) return
        resumeSaveJob?.cancel()
        val snapshot = resumeStore.capture(engine)
        resumeStore.save(snapshot)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        savePlaybackStateSync()
        if (!roomActive) super.onTaskRemoved(rootIntent)
    }

    override fun onCreate() {
        super.onCreate()
        val music = (application as YtmApplication).music
        val streams = Streams(music)
        equalizer = SessionEqualizer(music)
        // Karaoke and the equalizer run in the player's own audio path, ahead of speed and pitch.
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(KaraokeAudioProcessor(), EqAudioProcessor(equalizer.params)))
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()
        }
        val sources = SongSources(this, music.downloads, music.songCache, streams)
        // Two players behind one (see PlayerSwitch): the second starts the next song for a crossfade.
        // Only the one playing for the listener holds audio focus and pauses for unplugged headphones.
        fun player(main: Boolean) = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(sources)
            .setAudioAttributes(AudioAttributes.DEFAULT, main)
            .setHandleAudioBecomingNoisy(main)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setUseLazyPreparation(true)
            .build()
        val players = PlayerSwitch(player(true), player(false))
        engine = players.player
        resumeStore = PlaybackResumeStore(this)
        val restored = resumeStore.load()
        if (restored != null) {
            // Restore paused in STATE_IDLE so the queue and timestamp appear immediately
            // without fetching streams or logging history until the user taps Play.
            engine.setMediaItems(restored.items.map { it.toMediaItem() }, restored.index, restored.positionMs)
        }
        val queue = SongQueue(engine, music, scope)
        activeQueue = queue
        if (restored != null) {
            queue.repeatMode = restored.repeatMode
        }
        jam = JamSession(engine, queue, music, scope, ::roomChanged, getSystemService(android.media.AudioManager::class.java))
        JamControls.session = jam
        engine.addListener(jam)
        SleepTimer.player = engine
        engine.addListener(SleepTimer.listener)
        equalizer.apply(music.settings.current)
        engine.addListener(ListeningSession(engine, music, scope))
        engine.addListener(ListeningPing(engine, music, scope))
        youtubeHistory = YouTubeHistory(engine, music, scope)
        engine.addListener(youtubeHistory)
        // The next songs in the queue go into the song cache as one plays, for skipping ahead offline.
        engine.addListener(Preloader(music, streams, scope))
        liveLyrics = LiveLyrics(this, engine, queue, music, scope).also { it.start() }
        dj = DjVoice(this, engine, music, scope)
        engine.addListener(dj)
        // Persist the active queue and timestamp on state transitions so reopening resumes where the user left off.
        engine.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(
                        Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED,
                        Player.EVENT_TIMELINE_CHANGED,
                        Player.EVENT_REPEAT_MODE_CHANGED,
                        Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                        Player.EVENT_POSITION_DISCONTINUITY,
                    )
                ) {
                    savePlaybackStateAsync()
                }
            }
        })
        scope.launch {
            while (currentCoroutineContext().isActive) {
                delay(10_000)
                if (engine.isPlaying) savePlaybackStateAsync()
            }
        }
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
        /** A song's volume with its loudness normalized (when that's on), 0..1. */
        fun volumeOf(item: MediaItem?): Float {
            val loudness = if (music.settings.current.normalize) streams.loudness(item?.videoId.orEmpty()) else null
            return 10.0.pow(-(loudness ?: 0f) / 20.0).toFloat().coerceIn(0f, 1f)
        }
        // While a crossfade brings the next song in, its volume rises from nothing to its own.
        fun updateVolume() {
            engine.volume = volumeOf(engine.currentMediaItem) * crossfader.incoming * SleepTimer.volume.value *
                JamControls.volume * DjControls.volume
        }
        crossfader = Crossfader(players, scope,
            fadeMs = { music.settings.current.crossfadeSeconds * 1000L },
            allowed = { JamControls.status.value.code == null && SleepTimer.until.value != SleepTimer.END_OF_SONG },
            volumeOf = ::volumeOf,
            applyVolume = ::updateVolume)
        crossfader.start()
        // Only now that the crossfader exists: these set the volume straight away.
        // A Jam voice note playing turns the music down, and back up after.
        scope.launch { JamControls.duck.collect { updateVolume() } }
        // On a call in a Jam, the music plays on without a sound.
        scope.launch { JamControls.silent.collect { updateVolume() } }
        // The AI DJ lowers the music while its introduction speaks, and brings it back after.
        scope.launch { DjControls.duck.collect { updateVolume() } }
        JamControls.voiceDir = java.io.File(cacheDir, "jam-voice")
        SleepTimer.applyVolume = ::updateVolume
        scope.launch {
            music.settings.read()
            var previous = music.streamQuality()
            var snoozes = music.settings.current.snoozed
            music.settings.values.filterNotNull().collect { preferences ->
                // A new snooze takes its songs out of what's still to come.
                if (preferences.snoozed != snoozes) {
                    if (preferences.snoozed.any { it !in snoozes }) queue.removeSnoozed()
                    snoozes = preferences.snoozed
                }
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
            private var refreshAttempts = 0
            private var pending: Job? = null
            private var next: String? = null

            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                lastRefreshMs = null
                refreshAttempts = 0
                engine.volume = crossfader.incoming * SleepTimer.volume.value * JamControls.volume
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
                val refresh = generateSequence<Throwable>(error) { it.cause }.filterIsInstance<RefreshStream>().firstOrNull() ?: return
                if (lastRefreshMs?.let { now - it >= 30_000 } == true) refreshAttempts = 0
                if (refreshAttempts >= 2) return
                if (refreshAttempts == 1) {
                    val id = engine.currentMediaItem?.videoId
                    if (id != null && refresh.rejectedHls != null) streams.useAlternate(id, refresh.rejectedHls)
                }
                refreshAttempts++
                lastRefreshMs = now
                engine.prepare()
            }
        })
        val auto = AutoLibrary(this, music)
        val callback = object : MediaLibrarySession.Callback {
            // The skip buttons are custom commands: allow them, and offer them from the start.
            override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
                MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                    .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                        .add(SKIP_BACK).add(SKIP_FORWARD).apply {
                            if (controller.packageName == packageName) add(SteeredQueue.command)
                        }.build())
                    .setMediaButtonPreferences(skipButtons(music.settings.current.skipBackSeconds, music.settings.current.skipForwardSeconds))
                    .build()

            override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
                if (customCommand.customAction == SteeredQueue.command.customAction && controller.packageName == packageName) {
                    val count = queue.insertSteered(args)
                    val code = if (count < 0) SessionResult.RESULT_ERROR_INVALID_STATE else SessionResult.RESULT_SUCCESS
                    return Futures.immediateFuture(SessionResult(code, Bundle().apply { putInt("count", count) }))
                }
                val seconds = when (customCommand.customAction) {
                    SKIP_BACK.customAction -> -music.settings.current.skipBackSeconds
                    SKIP_FORWARD.customAction -> music.settings.current.skipForwardSeconds
                    else -> return super.onCustomCommand(session, controller, customCommand, args)
                }
                skipBy(queue, seconds * 1000L)
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }

            override fun onAddMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo,
                mediaItems: List<MediaItem>): ListenableFuture<List<MediaItem>> {
                if (mediaItems.none { it.mediaId.startsWith(AutoLibrary.SONG) }) return Futures.immediateFuture(mediaItems.map { item ->
                    item.buildUpon().setUri("ytm://song/${item.videoId}").build()
                })
                // Songs the car added to the queue: each becomes the song itself.
                return scope.listenable {
                    mediaItems.mapNotNull { item ->
                        if (!item.mediaId.startsWith(AutoLibrary.SONG)) item.buildUpon().setUri("ytm://song/${item.videoId}").build()
                        else auto.queueFor(item.mediaId)?.let { (items, start) -> items[start] }
                    }
                }
            }

            // Android Auto: a song picked from a list plays with the rest of the list; a spoken
            // request ("play … on Tarane") plays what a search finds.
            override fun onSetMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo,
                mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                val single = mediaItems.singleOrNull()
                val query = single?.requestMetadata?.searchQuery?.takeIf { single.mediaId.isEmpty() }
                if (single == null || (query == null && !single.mediaId.startsWith(AutoLibrary.SONG))) {
                    return super.onSetMediaItems(session, controller, mediaItems, startIndex, startPositionMs)
                }
                return scope.listenable {
                    val (items, start) = (if (query != null) auto.voice(query) else auto.queueFor(single.mediaId))
                        ?: throw IllegalStateException("Nothing to play")
                    MediaSession.MediaItemsWithStartPosition(items, start, C.TIME_UNSET)
                }
            }

            override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo,
                params: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> =
                Futures.immediateFuture(LibraryResult.ofItem(auto.root(), LibraryParams.Builder().setExtras(auto.rootExtras()).build()))

            override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String,
                page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
                scope.browse { LibraryResult.ofItemList(auto.children(parentId).page(page, pageSize), params) }

            override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String,
                params: LibraryParams?): ListenableFuture<LibraryResult<Void>> {
                scope.launch {
                    val count = try { auto.search(query).size } catch (e: CancellationException) { throw e } catch (_: Exception) { 0 }
                    session.notifySearchResultChanged(browser, query, count, params)
                }
                return Futures.immediateFuture(LibraryResult.ofVoid())
            }

            override fun onGetSearchResult(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String,
                page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
                scope.browse { LibraryResult.ofItemList(auto.search(query).page(page, pageSize), params) }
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
        session.takeIf { controllerInfo.uid == applicationInfo.uid || controllerInfo.isTrusted || controllerInfo.packageName in CARS }

    override fun onDestroy() {
        savePlaybackStateSync()
        activeQueue = null
        youtubeHistory.close()
        dj.release()
        liveLyrics.stop()
        JamControls.session = null
        SleepTimer.set(null)
        SleepTimer.player = null
        SleepTimer.applyVolume = {}
        jam.leave(end = false)
        scope.cancel()
        NowPlayingWidget.clear(this)
        session.release()
        equalizer.release()
        crossfader.release()
        engine.release()
        super.onDestroy()
    }

    internal companion object {
        @Volatile private var activeQueue: Player? = null

        /** Handles widget transport buttons directly on the live session player when the service is running. */
        fun handleWidgetTransport(action: String): Boolean {
            val player = activeQueue ?: return false
            WidgetActionReceiver.applyTransport(player, action)
            return true
        }
    }
}

/** Android Auto on the phone, Android Automotive's media app, and the car's assistant. */
private val CARS = setOf("com.google.android.projection.gearhead", "com.android.car.media", "com.google.android.carassistant")

/** Runs [block] in this scope as a future for Media3; cancelling the future cancels the work. */
private fun <T> CoroutineScope.listenable(block: suspend () -> T): ListenableFuture<T> {
    val future = SettableFuture.create<T>()
    val job = launch {
        try {
            future.set(block())
        } catch (e: CancellationException) {
            future.cancel(false)
            throw e
        } catch (e: Exception) {
            future.setException(e)
        }
    }
    future.addListener({ if (future.isCancelled) job.cancel() }, MoreExecutors.directExecutor())
    return future
}

/** A browse answer for the car; a failure (no connection, no account) is an error it can show, not a crash. */
private fun CoroutineScope.browse(block: suspend () -> LibraryResult<ImmutableList<MediaItem>>) = listenable {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        LibraryResult.ofError<ImmutableList<MediaItem>>(SessionError.ERROR_IO)
    }
}

/** One page of a list, as the car asks for them. */
private fun List<MediaItem>.page(page: Int, size: Int): ImmutableList<MediaItem> =
    ImmutableList.copyOf(if (size <= 0 || size == Int.MAX_VALUE) this else drop(page * size).take(size))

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
