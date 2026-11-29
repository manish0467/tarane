package org.ytm.app

import android.app.Application
import android.content.ComponentName
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.*
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.ytm.app.core.*
import org.ytm.app.playback.JamControls
import uniffi.ytm_ffi.JamAction
import org.ytm.app.playback.PlaybackService
import org.ytm.app.playback.asMediaItem
import uniffi.ytm_ffi.Track
import uniffi.ytm_ffi.Lyrics
import uniffi.ytm_ffi.SongRating
import androidx.core.content.ContextCompat

internal data class Playing(
    val queue: List<MediaItem> = emptyList(),
    val index: Int = 0,
    val playing: Boolean = false,
    val shuffled: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val duration: Long = 0,
    val failed: Boolean = false,
    val position: Long = 0,
) {
    val current get() = queue.getOrNull(index)
}

internal class PlayerModel(app: Application) : AndroidViewModel(app), SongActions {
    private val music = (app as YtmApplication).music
    private val future = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
    private val connected = CompletableDeferred<MediaController>()
    private var player: MediaController? = null
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    private val mutable = MutableStateFlow(Playing())
    val state = mutable.asStateFlow()
    private val lyricsState = MutableStateFlow<Pair<String, LoadState<Lyrics?>>?>(null)
    val lyrics = lyricsState.asStateFlow()

    val settings = music.settings
    val equalizerBands = music.equalizerBands.asStateFlow()
    fun scrub(mediaId: String, active: Boolean) {
        if (active) music.scrubbingMediaId = mediaId
        else if (music.scrubbingMediaId == mediaId) music.scrubbingMediaId = null
    }

    fun position() = player?.currentPosition?.coerceAtLeast(0L) ?: 0L

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = update()
        override fun onPlayerError(error: PlaybackException) {
            messages.tryEmit("Playback interrupted. Tap Play to retry.")
        }
    }

    init {
        viewModelScope.launch {
            state.map { it.current?.mediaId?.substringBefore('/') }.distinctUntilChanged().collectLatest { id ->
                lyricsState.value = id?.let { it to LoadState.Loading }
                if (id != null) lyricsState.value = id to load { music.client().lyrics(id) }
            }
        }
        viewModelScope.launch {
            JamControls.status.map { it.message }.distinctUntilChanged().filterNotNull().collect { messages.emit(it) }
        }
        future.addListener({
            try {
                val controller = future.get()
                player = controller
                controller.addListener(listener)
                update()
                connected.complete(controller)
            } catch (e: Exception) { connected.completeExceptionally(e) }
        }, ContextCompat.getMainExecutor(app))
    }

    private fun update() {
        val p = player ?: return
        mutable.value = Playing(List(p.mediaItemCount, p::getMediaItemAt), p.currentMediaItemIndex,
            p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playerError == null,
            p.shuffleModeEnabled, p.repeatMode, p.duration.coerceAtLeast(0), p.playerError != null, position())
    }

    private fun command(action: suspend (MediaController) -> Unit) = viewModelScope.launch {
        try { action(connected.await()) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { messages.emit(e.readableMessage()) }
    }

    val jam = JamControls.status
    private val sheet = MutableStateFlow<String?>(null)
    val jamSheet = sheet.asStateFlow()
    fun showJam(input: String = "") { sheet.value = input }
    fun closeJam() { sheet.value = null }
    fun openJam(input: String?, name: String) = command { JamControls.open(input, name) }
    fun leaveJam() = command { JamControls.leave() }
    fun permissions(control: Boolean, queue: Boolean) = command { JamControls.permissions(control, queue) }

    override fun play(songs: List<Track>, index: Int, playlist: String?) {
        command { p ->
            if (jam.value.guest) {
                songs.getOrNull(index)?.let { track ->
                    JamControls.request(if (p.currentMediaItem?.mediaId?.substringBefore('/') == track.id) JamAction.Toggle else JamAction.Add(track))
                }
                return@command
            }
            p.setMediaItems(songs.map { it.asMediaItem(playlist) }, index, 0)
            p.prepare()
            p.play()
        }
    }

    override fun enqueue(track: Track, next: Boolean) {
        command { p ->
            if (jam.value.guest) {
                JamControls.request(if (next) JamAction.Next(track) else JamAction.Add(track))
                return@command
            }
            val empty = p.mediaItemCount == 0
            val at = if (next && !empty) p.currentMediaItemIndex + 1 else p.mediaItemCount
            p.addMediaItem(at, track.asMediaItem())
            if (empty) { p.prepare(); p.play() }
        }
    }

    override fun radio(track: Track) {
        command { p ->
            if (jam.value.guest) { JamControls.request(JamAction.Add(track)); return@command }
            p.setMediaItem(track.asMediaItem(radio = true))
            p.prepare()
            p.play()
        }
    }

    override fun download(tracks: List<Track>, playlist: String?) {
        viewModelScope.launch {
            when (val result = load {
                val songs = if (playlist == null) tracks else playlistTracks(playlist)
                music.downloads.enqueue(songs)
                songs.isNotEmpty()
            }) {
                is LoadState.Ready -> messages.emit(if (result.value) "Added to Downloads." else "No songs to download.")
                is LoadState.Failed -> messages.emit(result.message)
                LoadState.Loading -> Unit
            }
        }
    }

    private suspend fun playlistTracks(id: String): List<Track> {
        val client = music.client()
        val first = client.playlist(id)
        var cursor = first.continuation
        try {
            val songs = try { first.collection.entries.map { it.track }.toMutableList() }
                finally { first.collection.destroy() }
            while (true) {
                val current = cursor ?: break
                val page = client.playlistMore(current)
                cursor = page.continuation
                current.destroy()
                songs += page.entries.map { it.track }
            }
            return songs
        } finally {
            cursor?.destroy()
        }
    }

    private val playlistEdit = MutableStateFlow<SongPlaylistEdit?>(null)
    val edit = playlistEdit.asStateFlow()
    fun closePlaylistEdit() { playlistEdit.value = null }

    override fun addToPlaylist(track: Track) { playlistEdit.value = SongPlaylistEdit.Add(track) }

    override fun removeFromPlaylist(track: Track, playlistId: String, setId: String) {
        playlistEdit.value = SongPlaylistEdit.Remove(track, playlistId, setId)
    }

    fun toggle() = command { p ->
        if (jam.value.guest) { JamControls.request(JamAction.Toggle); return@command }
        if (state.value.playing) p.pause() else {
            if (p.playbackState == Player.STATE_ENDED) p.seekToDefaultPosition()
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            p.play()
        }
    }
    fun previous() = command { it.seekToPrevious() }
    fun next() = command { it.seekToNextMediaItem() }
    fun seek(ms: Long) = command { it.seekTo(ms) }
    fun shuffle() = command { it.shuffleModeEnabled = !it.shuffleModeEnabled }

    /** Jump back (negative) or forward within the song, as the notification's skip buttons do. */
    fun skip(seconds: Int) = command { org.ytm.app.playback.skipBy(it, seconds * 1000L) }

    /** When the sleep timer stops playback: an elapsed-realtime deadline, [SLEEP_END_OF_SONG], or null when off. */
    private val sleep = MutableStateFlow<Long?>(null)
    val sleepTimer = sleep.asStateFlow()
    private var sleepJob: Job? = null

    /** Pause after [minutes], at the end of this song ([SLEEP_END_OF_SONG]), or never (null). */
    fun sleepIn(minutes: Int?) {
        sleepJob?.cancel()
        sleep.value = null
        when {
            minutes == null -> Unit
            minutes == SLEEP_END_OF_SONG.toInt() -> {
                val playing = state.value.current?.mediaId ?: return
                sleep.value = SLEEP_END_OF_SONG
                // Pause as the next song starts, which is as close to the end as a controller can tell.
                sleepJob = viewModelScope.launch {
                    state.first { it.current?.mediaId != playing }
                    command { it.pause() }
                    sleep.value = null
                }
            }
            else -> {
                sleep.value = android.os.SystemClock.elapsedRealtime() + minutes * 60_000L
                sleepJob = viewModelScope.launch {
                    delay(minutes * 60_000L)
                    command { it.pause() }
                    sleep.value = null
                }
            }
        }
    }

    override fun playShuffled(songs: List<Track>, playlist: String?) {
        if (songs.isEmpty()) return
        play(songs, songs.indices.random(), playlist)
        // A Jam guest asks the host instead, and the host keeps its own shuffle setting.
        if (!jam.value.guest) command { it.shuffleModeEnabled = true }
    }
    fun repeat() = command { it.repeatMode = when (it.repeatMode) {
        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
        else -> Player.REPEAT_MODE_OFF
    } }
    fun jump(i: Int) = command {
        if (jam.value.guest) JamControls.request(JamAction.Jump(i.toUInt()))
        else { it.seekToDefaultPosition(i); it.play() }
    }
    fun move(i: Int, to: Int) = command { if (to in 0 until it.mediaItemCount) it.moveMediaItem(i, to) }
    fun remove(i: Int) = command { if (i != it.currentMediaItemIndex) it.removeMediaItem(i) }
    suspend fun liked(id: String) = music.client().songRating(id) == SongRating.LIKE
    suspend fun like(id: String, value: Boolean) = music.client().like(id, value)
    val accountRevision = music.accountRevision

    override fun onCleared() {
        player?.removeListener(listener)
        MediaController.releaseFuture(future)
    }
}

/** [PlayerModel.sleepIn] value for "at the end of this song". */
internal const val SLEEP_END_OF_SONG = -1L
