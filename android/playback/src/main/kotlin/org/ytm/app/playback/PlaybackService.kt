// Built on Media3's player internals (sources, data sources, the audio sink), which it marks unstable.
@file:OptIn(UnstableApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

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
import androidx.media3.exoplayer.DefaultLoadControl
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import uniffi.ytm_ffi.ScrobbleService

class PlaybackService : MediaLibraryService() {
    private lateinit var session: MediaLibrarySession
    private lateinit var engine: ExoPlayer
    private lateinit var equalizer: SessionEqualizer
    private val dspParams = AudioDspParams()
    private lateinit var crossfader: Crossfader
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var jam: JamSession
    private lateinit var liveLyrics: LiveLyrics
    private lateinit var lockScreenOverlay: LockScreenPlayerOverlay
    private lateinit var discordPresence: DiscordPresence
    private lateinit var wifiRemote: WifiWebRemote
    private lateinit var youtubeHistory: YouTubeHistory
    private lateinit var listeningPing: ListeningPing
    private lateinit var dj: DjVoice
    private lateinit var resumeStore: PlaybackResumeStore
    private var resumeSaveJob: Job? = null
    private var audioDeviceCallback: android.media.AudioDeviceCallback? = null
    private var roomLock: PowerManager.WakeLock? = null
    private var roomActive = false
    private var emptyRoomNotification = false
    private val isPlayingFlow = MutableStateFlow(false)

    private fun roomChanged(active: Boolean) {
        roomActive = active
        if (active) {
            startService(Intent(this, PlaybackService::class.java))
            roomLock?.let { if (it.isHeld) it.release() }
            roomLock = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ytm:Jam")
                ?.apply {
                    setReferenceCounted(false)
                    // 4-hour safety cap so an interrupted room can never leak a permanent wake lock.
                    acquire(4L * 60 * 60 * 1000L)
                }
        } else {
            roomLock?.let { if (it.isHeld) it.release() }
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
        if (!roomActive) {
            // Stop playback and clear lock-screen lyrics immediately when the user swipes Tarane from Recents.
            if (::engine.isInitialized) {
                engine.playWhenReady = false
                engine.pause()
            }
            LockLyricsState.update(null)
            if (::engine.isInitialized) {
                val item = engine.currentMediaItem
                val title = item?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() }
                PlaybackTileService.publish(this, PlaybackTileSnapshot(title = title, playing = false, hasTrack = item != null))
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        super.onTaskRemoved(rootIntent)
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
                    .setAudioProcessors(arrayOf(KaraokeAudioProcessor(), EqAudioProcessor(equalizer.params), AudioDspProcessor(dspParams)))
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()
        }
        val sources = SongSources(this, music.downloads, music.songCache, streams)
        // Two players behind one (see PlayerSwitch): the second is lazily created only when crossfade arms,
        // saving ~15-25 MB RAM when crossfade is off. Keep ExoPlayer's default LoadControl and WAKE_MODE_NETWORK
        // (matching the stable release) so mobile and background playback never starve or drop mid-track.
        val initialFocus = !music.settings.current.playAlongside
        fun player(main: Boolean) = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(sources)
            .setAudioAttributes(AudioAttributes.DEFAULT, main && initialFocus)
            .setHandleAudioBecomingNoisy(main)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setUseLazyPreparation(true)
            .build()
        val players = PlayerSwitch(player(true), { player(false) }, initialHandleAudioFocus = initialFocus)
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
        val audioManager = getSystemService(android.media.AudioManager::class.java)
        jam = JamSession(engine, queue, music, scope, ::roomChanged, audioManager)
        JamControls.session = jam
        engine.addListener(jam)
        SleepTimer.player = engine
        SleepTimer.attachContext(this)
        engine.addListener(SleepTimer.listener)
        scope.launch {
            SleepTimer.extendedByShake.collect { mins ->
                android.widget.Toast.makeText(this@PlaybackService, "Sleep timer extended +$mins min", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        // Track playing state reactively so background timers sleep with zero wakeups while paused.
        engine.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                isPlayingFlow.value = isPlaying
            }
        })
        isPlayingFlow.value = engine.isPlaying
        // Monitor active A–B section loop reactively — zero CPU wakeups when inactive or paused.
        scope.launch {
            combine(AbLoop.state, isPlayingFlow) { loop, playing -> loop to playing }
                .collectLatest { (loop, playing) ->
                    if (!loop.active || !playing || loop.startMs == null || loop.endMs == null) return@collectLatest
                    while (currentCoroutineContext().isActive) {
                        val curId = engine.currentMediaItem?.videoId
                        if (loop.videoId != null && loop.videoId != curId) {
                            AbLoop.onTrackChanged(curId)
                            return@collectLatest
                        }
                        if (engine.currentPosition >= loop.endMs) {
                            engine.seekTo(loop.startMs)
                        }
                        delay(150)
                    }
                }
        }
        fun checkLdacAvailability() {
            if (android.os.Build.VERSION.SDK_INT < 26) return
            if (android.os.Build.VERSION.SDK_INT >= 31 &&
                androidx.core.content.ContextCompat.checkSelfPermission(this@PlaybackService, android.Manifest.permission.BLUETOOTH_CONNECT)
                != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) return
            runCatching {
                val manager = getSystemService(android.bluetooth.BluetoothManager::class.java) ?: return
                val adapter = manager.adapter ?: return
                adapter.getProfileProxy(this@PlaybackService, object : android.bluetooth.BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: android.bluetooth.BluetoothProfile) {
                        runCatching {
                            val a2dp = proxy as? android.bluetooth.BluetoothA2dp ?: return
                            val device = a2dp.connectedDevices.firstOrNull() ?: return
                            val statusMethod = a2dp.javaClass.getMethod("getCodecStatus", android.bluetooth.BluetoothDevice::class.java)
                            val status = statusMethod.invoke(a2dp, device) ?: return
                            val currentConfig = status.javaClass.getMethod("getCodecConfig").invoke(status) ?: return
                            val currentType = currentConfig.javaClass.getMethod("getCodecType").invoke(currentConfig) as? Int ?: return
                            val caps = status.javaClass.getMethod("getCodecsSelectableCapabilities").invoke(status) as? List<*> ?: return
                            val ldacType = 4 // BluetoothCodecConfig.SOURCE_CODEC_TYPE_LDAC
                            val supportsLdac = caps.any { cap ->
                                (cap?.javaClass?.getMethod("getCodecType")?.invoke(cap) as? Int) == ldacType
                            }
                            if (supportsLdac && currentType != ldacType) {
                                music.ldacCodecHint.value = true
                            }
                        }
                        adapter.closeProfileProxy(profile, proxy)
                    }
                    override fun onServiceDisconnected(profile: Int) = Unit
                }, android.bluetooth.BluetoothProfile.A2DP)
            }
        }
        var lastOutput: org.ytm.app.core.AudioOutputProfile? = null
        fun refreshAudioOutput() {
            val output = detectAudioOutput(audioManager)
            val prev = lastOutput
            lastOutput = output
            music.activeAudioOutput.value = output
            equalizer.apply(music.settings.current, output)
            val freshBt = output == org.ytm.app.core.AudioOutputProfile.BLUETOOTH &&
                prev != null && prev != org.ytm.app.core.AudioOutputProfile.BLUETOOTH
            if (output == org.ytm.app.core.AudioOutputProfile.BLUETOOTH && prev != org.ytm.app.core.AudioOutputProfile.BLUETOOTH) {
                if (!music.settings.current.monoAudio) music.singleBudMonoPrompt.value = true
                checkLdacAvailability()
            } else if (output != org.ytm.app.core.AudioOutputProfile.BLUETOOTH) {
                music.singleBudMonoPrompt.value = false
                music.ldacCodecHint.value = false
            }
            if (freshBt && music.settings.current.bluetoothAutoPlay && engine.mediaItemCount > 0 && !engine.playWhenReady) {
                if (engine.playbackState == Player.STATE_IDLE) engine.prepare()
                engine.play()
            }
            if (freshBt && music.settings.current.carModeAutoBluetooth) {
                music.carModeTrigger.value = true
            }
        }
        refreshAudioOutput()
        if (audioManager != null) {
            val callback = object : android.media.AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out android.media.AudioDeviceInfo>?) = refreshAudioOutput()
                override fun onAudioDevicesRemoved(removedDevices: Array<out android.media.AudioDeviceInfo>?) = refreshAudioOutput()
            }
            audioDeviceCallback = callback
            audioManager.registerAudioDeviceCallback(callback, android.os.Handler(android.os.Looper.getMainLooper()))
        }
        engine.addListener(ListeningSession(engine, music, scope))
        listeningPing = ListeningPing(engine, scope, music.scope)
        engine.addListener(listeningPing)
        listeningPing.onIsPlayingChanged(engine.isPlaying)
        youtubeHistory = YouTubeHistory(engine, music, scope)
        engine.addListener(youtubeHistory)
        // The next songs in the queue go into the song cache as one plays, for skipping ahead offline.
        engine.addListener(Preloader(music, streams, scope))
        liveLyrics = LiveLyrics(this, engine, queue, music, scope).also { it.start() }
        lockScreenOverlay = LockScreenPlayerOverlay(this, engine, liveLyrics.state, music, scope).also { it.start() }
        discordPresence = DiscordPresence(engine, music, scope).also { it.start() }
        wifiRemote = WifiWebRemote(this, engine, liveLyrics.state, music, scope)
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
        // Persist playback position every 30s only while actively playing (transitions & pause save immediately).
        scope.launch {
            isPlayingFlow.collectLatest { playing ->
                if (!playing) return@collectLatest
                while (currentCoroutineContext().isActive) {
                    delay(30_000)
                    savePlaybackStateAsync()
                }
            }
        }
        // The home-screen widget and Quick Settings tile follow the song, its cover and play/pause.
        fun publishTile() {
            val item = engine.currentMediaItem
            val title = engine.mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() }
                ?: item?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() }
            val playing = engine.playWhenReady && engine.playbackState != Player.STATE_ENDED && engine.playerError == null
            PlaybackTileService.publish(
                this@PlaybackService,
                PlaybackTileSnapshot(title = title, playing = playing, hasTrack = item != null),
            )
        }
        publishTile()
        engine.addListener(object : Player.Listener {
            private var widget: Job? = null

            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_MEDIA_METADATA_CHANGED,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_TIMELINE_CHANGED)) {
                    publishTile()
                    widget?.cancel()
                    widget = scope.launch { NowPlayingWidget.show(this@PlaybackService, engine) }
                }
            }
        })

        // Only run the 2-minute scrobble retry timer when at least one scrobble integration is enabled.
        scope.launch {
            val preferences = music.settings.values.filterNotNull()
                .map { it.lastFm to it.listenBrainz }.distinctUntilChanged()
            preferences.flatMapLatest { (lastFm, listenBrainz) ->
                if (!lastFm && !listenBrainz) {
                    emptyFlow()
                } else {
                    val periodic = flow {
                        while (currentCoroutineContext().isActive) {
                            delay(120_000)
                            emit(Unit)
                        }
                    }
                    merge(music.networkRevision.map { Unit }, periodic)
                }
            }.collect {
                val enabled = ScrobbleService.entries.filter { music.settings.current.scrobbles(it) }
                if (enabled.isNotEmpty()) quietly("Scrobble retry") {
                    val client = music.client()
                    music.refreshScrobbleAccounts()
                    coroutineScope { enabled.forEach { service -> launch { client.retryScrobbles(service) } } }
                    music.refreshScrobbleAccounts()
                }
            }
        }
        /** ReplayGain / LUFS normalization runs inside AudioDspProcessor; keep session volume unity here. */
        fun volumeOf(item: MediaItem?): Float {
            val id = item?.videoId.orEmpty()
            dspParams.setTrackLoudness(id, streams.loudness(id))
            return 1f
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
            applyVolume = ::updateVolume,
            smartAutomix = { music.settings.current.smartAutomix },
            currentEnergy = { dspParams.rms })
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
                val currentKey = engine.currentMediaItem?.mediaMetadata?.extras?.getString("playlistKey")
                val currentTrackId = engine.currentMediaItem?.videoId
                val (effSpeed, effPitch) = preferences.effectiveSpeedPitch(currentKey, currentTrackId)
                val parameters = PlaybackParameters(if (JamControls.status.value.code == null) effSpeed else 1f, effPitch)
                if (engine.playbackParameters != parameters) engine.playbackParameters = parameters
                players.setHandleAudioFocus(!preferences.playAlongside)
                dspParams.set(
                    mono = preferences.monoAudio,
                    balance = preferences.channelBalance,
                    limiter = preferences.peakLimiter,
                    meterEnergy = preferences.smartAutomix && preferences.crossfadeSeconds > 0,
                    reverbWet = preferences.reverbLevel,
                    bassBoost = preferences.bassBoostLevel,
                    normalize = preferences.normalize,
                    targetLufs = preferences.loudnessTargetLufs.toFloat(),
                    stereoWidth = preferences.stereoWidth,
                    crossfeed = preferences.crossfeed,
                    nightMode = preferences.nightMode,
                    spatial8d = preferences.spatial8d,
                )
                SleepTimer.shakeToExtendEnabled = preferences.shakeToExtendSleep
                crossfader.notifyConfigChanged()
                wifiRemote.setEnabled(preferences.wifiRemoteEnabled)
                equalizer.apply(preferences, music.activeAudioOutput.value)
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
        // Auto-recover playback once connectivity returns after a temporary network drop.
        var recoverOnReconnect = false
        scope.launch {
            var wasOnline = music.isOnline.value
            music.isOnline.collect { nowOnline ->
                if (!wasOnline && nowOnline && recoverOnReconnect && engine.playerError != null && engine.playWhenReady) {
                    recoverOnReconnect = false
                    engine.prepare()
                    engine.play()
                }
                wasOnline = nowOnline
            }
        }
        engine.addListener(object : Player.Listener {
            private var lastRefreshMs: Long? = null
            private var refreshAttempts = 0
            private var pending: Job? = null
            private var next: String? = null

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) recoverOnReconnect = false
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) recoverOnReconnect = false
            }

            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                lastRefreshMs = null
                refreshAttempts = 0
                recoverOnReconnect = false
                val id = item?.videoId.orEmpty()
                AbLoop.onTrackChanged(item?.videoId)
                dspParams.setTrackLoudness(id, streams.loudness(id))
                engine.volume = crossfader.incoming * SleepTimer.volume.value * JamControls.volume
                val prefs = music.settings.current
                val (effSpeed, effPitch) = prefs.effectiveSpeedPitch(item?.mediaMetadata?.extras?.getString("playlistKey"))
                val parameters = PlaybackParameters(if (JamControls.status.value.code == null) effSpeed else 1f, effPitch)
                if (engine.playbackParameters != parameters) engine.playbackParameters = parameters
                if (prefs.hideExplicit) queue.removeHidden()
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_TIMELINE_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) {
                    updateVolume()
                    val id = player.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }?.let { player.getMediaItemAt(it).videoId }
                    if (next != id) {
                        next = id
                        pending?.cancel()
                        pending = id?.takeUnless { org.ytm.app.core.isLocalTrackId(it) }?.let {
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
                val root = generateSequence<Throwable>(error) { it.cause }.lastOrNull()
                android.util.Log.e(
                    "YtmPlayback",
                    "onPlayerError code=${error.errorCodeName} root=${root?.javaClass?.simpleName}",
                )
                if (engine.currentMediaItem?.let { org.ytm.app.core.isLocalTrackId(it.videoId) } == true) return
                val isNetworkError = !music.isOnline.value ||
                    error.errorCode in PlaybackException.ERROR_CODE_IO_UNSPECIFIED..PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
                if (isNetworkError) {
                    recoverOnReconnect = true
                }
                val refresh = generateSequence<Throwable>(error) { it.cause }.filterIsInstance<RefreshStream>().firstOrNull()
                // Auto-recover on RefreshStream OR any transient IO/source failure while online.
                val canRetry = refresh != null || (music.isOnline.value && isNetworkError)
                if (!canRetry) return
                if (lastRefreshMs?.let { now - it >= 30_000 } == true) refreshAttempts = 0
                if (refreshAttempts >= 2) return
                val id = engine.currentMediaItem?.videoId
                if (id != null) {
                    if (refreshAttempts == 0) {
                        streams.evict(id)
                    } else {
                        streams.useAlternate(id, refresh?.rejectedHls ?: false)
                    }
                }
                refreshAttempts++
                lastRefreshMs = now
                engine.prepare()
                if (engine.playWhenReady) engine.play()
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

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            WidgetArtRenderer.clear()
        }
    }

    override fun onDestroy() {
        roomLock?.let { if (it.isHeld) it.release() }
        roomLock = null
        savePlaybackStateSync()
        audioDeviceCallback?.let { cb ->
            runCatching { getSystemService(android.media.AudioManager::class.java)?.unregisterAudioDeviceCallback(cb) }
        }
        audioDeviceCallback = null
        val item = engine.currentMediaItem
        val title = item?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() }
        PlaybackTileService.publish(this, PlaybackTileSnapshot(title = title, playing = false, hasTrack = item != null))
        activeQueue = null
        youtubeHistory.close()
        listeningPing.close()
        dj.release()
        discordPresence.stop()
        wifiRemote.stop()
        lockScreenOverlay.stop()
        liveLyrics.stop()
        JamControls.session = null
        SleepTimer.set(null)
        SleepTimer.detachContext()
        SleepTimer.player = null
        SleepTimer.applyVolume = {}
        AbLoop.clear()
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
