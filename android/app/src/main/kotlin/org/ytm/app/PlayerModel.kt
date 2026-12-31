package org.ytm.app

import org.ytm.app.core.aiMessage
import org.ytm.app.core.LoadState
import org.ytm.app.core.load
import android.app.Application
import android.content.ComponentName
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.*
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.session.SessionResult
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.ytm.app.core.*
import org.ytm.app.playback.JamControls
import org.ytm.app.core.covers
import uniffi.ytm_ffi.JamAction
import org.ytm.app.playback.PlaybackService
import org.ytm.app.playback.asMediaItem
import org.ytm.app.playback.SteeredQueue
import org.ytm.app.playback.toTrack
import uniffi.ytm_ffi.SearchScope
import uniffi.ytm_ffi.AiMixResult
import uniffi.ytm_ffi.JamContribution
import uniffi.ytm_ffi.aiJamText
import uniffi.ytm_ffi.AiExplanation
import uniffi.ytm_ffi.AiStatus
import uniffi.ytm_ffi.DuplicatePolicy
import uniffi.ytm_ffi.Track
import uniffi.ytm_ffi.Lyrics
import uniffi.ytm_ffi.LyricsExtras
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
    val advancing: Boolean = false,
) {
    val current get() = queue.getOrNull(index)
}

internal class PlayerModel(app: Application) : AndroidViewModel(app), SongActions {
    private val music = (app as YtmApplication).music
    /** Whether there's a connection: Jam needs one. */
    val online = music.isOnline
    private val future = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
    private val connected = CompletableDeferred<MediaController>()
    private var player: MediaController? = null
    /** Incremented whenever the queue is replaced so stale Undo actions cannot mutate a new queue. */
    private var queueGeneration = 0L
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    private val mutable = MutableStateFlow(Playing())
    val state = mutable.asStateFlow()
    private val dismissedState = MutableStateFlow(false)
    /** The mini player was swiped away: playback stopped, the queue kept, and the mini player hidden until something plays. */
    val dismissed = dismissedState.asStateFlow()
    private val lyricsState = MutableStateFlow<Pair<String, LoadState<Lyrics?>>?>(null)
    val lyrics = lyricsState.asStateFlow()
    private val lyricsVisible = MutableStateFlow(false)
    fun showLyrics(visible: Boolean) { lyricsVisible.value = visible }
    private val extrasState = MutableStateFlow<Pair<String, LoadState<LyricsExtras?>>?>(null)
    /** The playing song's lyrics translated and in English letters, while either is switched on. */
    val lyricsExtras = extrasState.asStateFlow()

    val settings = music.settings
    /** The phone's play log, for what's played in the Jam so far. */
    val plays = music.plays
    val equalizerBands = music.equalizerBands.asStateFlow()
    fun scrub(mediaId: String, active: Boolean) {
        if (active) music.scrubbingMediaId = mediaId
        else if (music.scrubbingMediaId == mediaId) music.scrubbingMediaId = null
    }

    fun position() = player?.currentPosition?.coerceAtLeast(0L) ?: 0L

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = update()
        override fun onPlayerError(error: PlaybackException) {
            val failedItem = player?.currentMediaItem?.mediaId
            viewModelScope.launch {
                kotlinx.coroutines.delay(650)
                val current = player ?: return@launch
                if (current.currentMediaItem?.mediaId == failedItem && current.playerError === error) {
                    messages.tryEmit("Playback interrupted. Tap Play to retry.")
                }
            }
        }
    }

    init {
        viewModelScope.launch { org.ytm.app.playback.SleepTimer.ended.collect { messages.emit("Sleep timer ended") } }
        viewModelScope.launch {
            combine(state, lyricsVisible) { playing, visible ->
                playing.current?.mediaId?.substringBefore('/')?.takeIf { visible }
            }.distinctUntilChanged().collectLatest { id ->
                if (id == null) return@collectLatest
                if (lyricsState.value?.let { it.first == id && it.second is LoadState.Ready } == true) return@collectLatest
                lyricsState.value = id to LoadState.Loading
                lyricsState.value = id to load { music.client().lyrics(id) }
            }
        }
        viewModelScope.launch {
            val wanted = settings.values.map { it?.lyricsTranslate == true || it?.lyricsRomanize == true }.distinctUntilChanged()
            combine(lyricsState, wanted, lyricsVisible) { lyrics, on, visible -> lyrics.takeIf { on && visible } }
                .distinctUntilChanged().collectLatest { loaded ->
                val (id, state) = loaded ?: run { extrasState.value = null; return@collectLatest }
                val words = (state as? LoadState.Ready)?.value ?: run { extrasState.value = null; return@collectLatest }
                extrasState.value = id to LoadState.Loading
                extrasState.value = id to load {
                    music.client().lyricsExtras(id, words.source, words.textLines(), words.language, translationLanguage())
                }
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
        val playing = p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playerError == null
        val duration = p.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            ?: p.currentMediaItem?.mediaMetadata?.durationMs?.coerceAtLeast(0L)
            ?: 0L
        mutable.value = Playing(List(p.mediaItemCount, p::getMediaItemAt), p.currentMediaItemIndex,
            playing, p.shuffleModeEnabled, p.repeatMode, duration, p.playerError != null,
            position(), advancing = p.isPlaying)
        // Playing again, from wherever it was started, brings the mini player back.
        if (playing) dismissedState.value = false
    }

    /**
     * Swiping the mini player down: stops playback and hides the mini player. The queue and
     * the position stay, so Play (a headset, the car, a tap on the song) picks up from there.
     */
    fun dismiss() = command { p ->
        // A guest's player follows the host's, so there's nothing here for a guest to stop.
        if (jam.value.guest) return@command
        p.pause()
        // In a Jam the room follows this player: pause it, but keep it ready.
        if (jam.value.code == null) p.stop()
        dismissedState.value = true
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
    fun guestQueueLimit(limit: Int) = command { JamControls.guestQueueLimit(limit) }
    /** Listening sessions saved as playlists. */
    val sessions get() = music.sessions
    /** Google Drive sync: whether it's connected, for where saved sessions are kept. */
    val drive get() = music.drive

    /** Keeps [songs] (a listening session) as a playlist called [name]. */
    fun saveSession(name: String, songs: List<Track>) {
        viewModelScope.launch {
            val saved = (load { music.sessions.save(name, songs.map { it.sessionSong() }) } as? LoadState.Failed)
            messages.emit(saved?.message ?: "Saved “${name.trim()}” in your Library")
        }
    }
    fun removeSessionSong(session: org.ytm.app.core.SavedSession, index: Int) {
        viewModelScope.launch {
            when (val result = load { music.sessions.removeSongs(session, setOf(index)) }) {
                is LoadState.Ready -> messages.emit("Removed from playlist")
                is LoadState.Failed -> messages.emit(result.message)
                LoadState.Loading -> Unit
            }
        }
    }

    fun renameSession(id: String, name: String) { viewModelScope.launch { load { music.sessions.rename(id, name) } } }
    fun deleteSession(id: String) {
        viewModelScope.launch { (load { music.sessions.delete(id) } as? LoadState.Failed)?.let { messages.emit(it.message) } }
    }

    /** Hosting: whether the music stops for everyone while anyone in the Jam is on a call. */
    fun jamPausesForCalls(on: Boolean) { viewModelScope.launch { music.settings.jamPausesForCalls(on) } }

    override fun play(songs: List<Track>, index: Int, playlist: String?) = playTracks(songs, index, playlist)

    override fun playPlaylist(songs: List<Track>, index: Int, key: String, continuation: String?, toggle: Boolean, ordered: Boolean) {
        if (toggle && toggles(songs, index)) toggle()
        else playTracks(songs, index, continuation, key, ordered)
    }

    private fun playTracks(songs: List<Track>, index: Int, playlist: String?, key: String? = null, ordered: Boolean = false) {
        command { p ->
            if (jam.value.guest) {
                songs.getOrNull(index)?.let { track ->
                    JamControls.request(if (p.currentMediaItem?.mediaId?.substringBefore('/') == track.id) JamAction.Toggle else JamAction.Add(track))
                }
                return@command
            }
            // Offline, only the songs on the phone go in the queue, from the one tapped (or the next that can play).
            val offline = music.playableOffline.value
            val (list, start) = offlineQueue(songs, index, offline) ?: run {
                messages.emit("None of these songs are on this phone. They play once you're back online.")
                return@command
            }
            val indices = if (offline == null) songs.indices.toList() else songs.indices.filter { songs[it].id in offline }
            if (ordered && p.shuffleModeEnabled) p.shuffleModeEnabled = false
            queueGeneration++
            p.setMediaItems(list.mapIndexed { i, song ->
                song.asMediaItem(playlist = playlist.takeIf { offline == null }, playlistKey = key, playlistIndex = indices[i])
            }, start, 0)
            p.prepare()
            p.play()
        }
    }

    /**
     * Plays the songs another app asked for ([SongLink]): each is searched for and the matching recording taken; the
     * first one found starts at once, the rest follow it in order, ahead of any autoplay radio. A song with no
     * matching hit is skipped, and when none is found that is said.
     */
    fun playRequested(request: SongRequest) {
        viewModelScope.launch {
            val total = request.songs.size
            var found = 0
            var previous = ""
            for (song in request.songs) {
                val track = try {
                    val hits = music.client().search(song.query, SearchScope.EVERYWHERE).tracks
                    SongLink.best(hits, song, { it.title }, { hit -> hit.artists.map { it.name } })
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                } ?: continue
                if (found == 0) play(listOf(track), 0, null) else insertAfter(previous, track)
                previous = track.id
                found++
            }
            when {
                found == 0 && total == 1 -> messages.emit("Couldn't find this song.")
                found == 0 -> messages.emit("Couldn't find these songs.")
                found < total -> messages.emit("Playing $found of $total songs; the rest weren't found.")
            }
        }
    }

    /**
     * Adds [track] right behind the queue's last [previousId]: autoplay may already have added a radio after the first
     * requested song, and the requested songs go before it, in order. A Jam guest asks the host to add it.
     */
    private fun insertAfter(previousId: String, track: Track) {
        command { p ->
            if (jam.value.guest) {
                JamControls.request(JamAction.Add(track))
                return@command
            }
            val at = (0 until p.mediaItemCount).lastOrNull { p.getMediaItemAt(it).mediaId.substringBefore('/') == previousId }
                ?.plus(1) ?: p.mediaItemCount
            p.addMediaItem(at, track.asMediaItem())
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

    override fun enqueueMany(tracks: List<Track>, next: Boolean) {
        if (tracks.isEmpty()) return
        command { p ->
            if (jam.value.guest) {
                val ordered = if (next) tracks.asReversed() else tracks
                ordered.forEach { track ->
                    JamControls.request(if (next) JamAction.Next(track) else JamAction.Add(track))
                }
                return@command
            }
            val empty = p.mediaItemCount == 0
            val at = if (next && !empty) p.currentMediaItemIndex + 1 else p.mediaItemCount
            p.addMediaItems(at, tracks.map { it.asMediaItem() })
            if (empty) { p.prepare(); p.play() }
            val label = if (tracks.size == 1) "1 song" else "${tracks.size} songs"
            messages.emit(if (next) "Playing $label next" else "Added $label to queue")
        }
    }

    override fun radio(track: Track) {
        command { p ->
            if (jam.value.guest) { JamControls.request(JamAction.Add(track)); return@command }
            queueGeneration++
            p.setMediaItem(track.asMediaItem(radio = true))
            p.prepare()
            p.play()
        }
    }

    suspend fun previewChatQueue(request: String, forJam: Boolean): ChatQueuePreview {
        val room = jam.value
        val player = connected.await()
        val current = player.currentMediaItem?.toTrack() ?: throw ChatSkillException("Start playing a song first.")
        val prefs = settings.current
        if (forJam) {
            if (!prefs.aiJam || !room.host || room.code == null) throw ChatSkillException("Host a Jam and enable Blend for the room in AI settings.")
        } else {
            if (!prefs.aiSteer || room.code != null) throw ChatSkillException("Enable Steer the radio in AI settings and leave the Jam to refine your queue.")
            if (player.shuffleModeEnabled) throw ChatSkillException("Turn off shuffle before refining the queue.")
        }
        val snapshot = SteeredQueue.snapshot(player)
        val rows = List(player.mediaItemCount) { player.getMediaItemAt(it).toTrack() }
        val next = player.currentMediaItemIndex + 1
        val upcoming = rows.drop(next)
        val keep = if (forJam) upcoming.size else chatKeepCount(request).coerceAtMost(upcoming.size)
        val excluded = rows.take(next + keep).map { it.id }.distinct()
        val guests = if (forJam) upcoming.mapNotNull { track ->
            JamControls.addedBy(track.id)?.let { it to track }
        }.groupBy({ it.first }, { it.second }).values.mapNotNull { it.firstOrNull() } else emptyList()
        val client = music.client()
        val seeds = (listOf(current) + if (forJam) guests else upcoming.drop(keep)).map { it.id }.distinct().take(3)
        val radio = client.aiRadioCandidates(seeds, excluded)
        val candidates = eligibleAiSongs(if (forJam) radio else upcoming.drop(keep).take(25) + radio)
            .filter { it.id !in excluded }.distinctBy { it.id }
        val guestContext = guests.take(5).joinToString { it.title.take(20) }
        val instruction = if (forJam && guestContext.isNotEmpty())
            "$request. Existing guest picks that will play first: $guestContext." else request
        val picks = chatRank(client, candidates, instruction, if (forJam) 10u else 15u)
        if (picks.isEmpty()) throw ChatSkillException("No songs matched. Try a different description.")
        return ChatQueuePreview(snapshot, picks, keep.takeUnless { forJam }, room.code, room.logId, keep)
    }

    suspend fun applyChatQueue(preview: ChatQueuePreview): String {
        val controller = connected.await()
        val pending = controller.sendCustomCommand(SteeredQueue.command,
            SteeredQueue.request(preview.snapshot, preview.tracks.map { it.asMediaItem() }, preview.keepUpcoming,
                preview.roomCode, preview.roomLog))
        val result = withContext(Dispatchers.IO) { pending.get(5, java.util.concurrent.TimeUnit.SECONDS) }
        if (result.resultCode != SessionResult.RESULT_SUCCESS || result.extras.getInt("count") == 0) {
            throw ChatSkillException("The queue or room changed, or the proposed songs are unavailable. Refresh the preview.")
        }
        return "Queue updated."
    }

    private val steeringState = MutableStateFlow(false)
    val steering = steeringState.asStateFlow()
    private var playlistRecommendations: Job? = null

    fun steerRadio(request: String) {
        if (steeringState.value || !settings.current.aiSteer || jam.value.code != null) return
        steeringState.value = true
        command { p ->
            val seed = p.currentMediaItem?.mediaId?.substringBefore('/') ?: return@command
            val snapshot = SteeredQueue.snapshot(p)
            val excluded = List(p.mediaItemCount) { p.getMediaItemAt(it).mediaId.substringBefore('/') }.distinct()
            val client = music.client()
            val candidates = eligibleAiSongs(client.aiRadioCandidates(listOf(seed), excluded))
            if (snapshot != SteeredQueue.snapshot(p) || jam.value.code != null || !settings.current.aiSteer) {
                messages.emit("The queue changed. Try steering again.")
                return@command
            }
            when (val result = client.aiSteer(candidates, request, 15u)) {
                is AiMixResult.Failed -> messages.emit(result.status.aiMessage())
                is AiMixResult.Songs -> {
                    val picks = eligibleAiSongs(result.tracks)
                    if (picks.isEmpty()) {
                        messages.emit("No radio songs matched that request.")
                        return@command
                    }
                    val pending = p.sendCustomCommand(SteeredQueue.command,
                        SteeredQueue.request(snapshot, picks.map { it.asMediaItem() }))
                    val applied = withContext(Dispatchers.IO) { pending.get(5, java.util.concurrent.TimeUnit.SECONDS) }
                    messages.emit(if (applied.resultCode != SessionResult.RESULT_SUCCESS) "The queue changed. Try steering again."
                        else {
                            val count = applied.extras.getInt("count")
                            if (count == 0) "No new radio songs were added." else "Added $count songs to play next."
                        })
                }
            }
        }.invokeOnCompletion { steeringState.value = false }
    }

    fun addSimilarToPlaylist(id: String) {
        if (!settings.current.aiSteer || playlistRecommendations?.isActive == true) return
        playlistRecommendations = viewModelScope.launch {
            messages.emit("Finding similar songs…")
            val revision = music.accountRevision.value
            when (val result = load {
                val client = music.client()
                val playlist = music.playlistTracks(id)
                val existing = eligibleAiSongs(playlist)
                if (existing.isEmpty()) return@load "This playlist has no eligible songs to start from."
                val seeds = listOf(existing.first(), existing[existing.size / 2], existing.last()).map { it.id }.distinct()
                val candidates = eligibleAiSongs(client.aiRadioCandidates(seeds, playlist.map { it.id }.distinct()))
                if (!settings.current.aiSteer || revision != music.accountRevision.value) return@load "The account or AI setting changed. Try again."
                when (val suggestions = client.aiSteer(candidates, "Choose songs similar to the radio seeds, with a variety of artists.", 10u)) {
                    is AiMixResult.Failed -> suggestions.status.aiMessage()
                    is AiMixResult.Songs -> {
                        val picks = eligibleAiSongs(suggestions.tracks)
                        if (picks.isEmpty()) return@load "No similar songs were found."
                        if (!settings.current.aiSteer || revision != music.accountRevision.value) return@load "The account or AI setting changed. Try again."
                        client.addToPlaylist(id, picks, DuplicatePolicy.SKIP)
                        music.playlistsChanged()
                        "Playlist updated with similar songs."
                    }
                }
            }) {
                is LoadState.Ready -> messages.emit(result.value)
                is LoadState.Failed -> messages.emit(result.message)
                LoadState.Loading -> Unit
            }
        }
    }

    private val blendingState = MutableStateFlow(false)
    /** A Jam blend is being picked. */
    val blending = blendingState.asStateFlow()

    /**
     * The host asks for the room's next songs: real radio candidates, balanced by what each
     * member added. Member names stay here; contributions are grouped locally and sent under
     * anonymous labels. Members may join or leave during the request, so the snapshot taken
     * now is what is ranked, and only the original room can receive the result.
     */
    fun blendJam() {
        val room = jam.value
        if (!room.host || room.code == null || blendingState.value || !settings.current.aiJam) return
        fun canApplyBlend() = settings.current.aiJam && jam.value.let {
            it.host && it.code == room.code && it.logId == room.logId
        }
        val playing = state.value
        val current = playing.current?.mediaId?.substringBefore('/') ?: return
        val upcoming = playing.queue.drop(playing.index + 1)
        val excluded = playing.queue.map { it.mediaId.substringBefore('/') }.distinct()
        val seeds = (listOf(current) + upcoming.map { it.mediaId.substringBefore('/') }).distinct().take(3)
        val byMember = LinkedHashMap<String, MutableList<String>>()
        upcoming.forEach { item ->
            val id = item.mediaId.substringBefore('/')
            val who = JamControls.addedBy(id) ?: return@forEach
            byMember.getOrPut(who) { mutableListOf() }
                .add("${item.mediaMetadata.title} - ${item.mediaMetadata.artist}")
        }
        val contributions = byMember.values.take(8).mapIndexed { index, songs ->
            JamContribution("member ${index + 1}", songs.take(10))
        }
        blendingState.value = true
        viewModelScope.launch {
            try {
                val client = music.client()
                val candidates = eligibleAiSongs(client.aiRadioCandidates(seeds, excluded))
                if (!canApplyBlend()) return@launch
                val result = client.aiJamBlend(candidates, contributions, 10u)
                if (!canApplyBlend()) return@launch
                when (result) {
                    is AiMixResult.Failed -> messages.emit(result.status.aiMessage())
                    is AiMixResult.Songs -> {
                        val picks = eligibleAiSongs(result.tracks).filter { it.id !in excluded }
                        if (picks.isEmpty()) { messages.emit(aiJamText("empty")); return@launch }
                        val player = connected.await()
                        if (!canApplyBlend()) return@launch
                        val wasEmpty = player.mediaItemCount == 0
                        player.addMediaItems(picks.map { it.asMediaItem() })
                        if (wasEmpty) { player.prepare(); player.play() }
                        messages.emit(aiJamText("added"))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                messages.emit(e.readableMessage())
            } finally {
                blendingState.value = false
            }
        }
    }

    private fun eligibleAiSongs(songs: List<Track>): List<Track> {
        val prefs = settings.current
        return songs.filterNot { (prefs.hideExplicit && it.explicit) || prefs.snoozed.covers(it) }
    }

    override fun download(tracks: List<Track>, playlist: String?) {
        viewModelScope.launch {
            // A long playlist takes a moment to read to its end: say so, rather than seem to do nothing.
            if (playlist != null) messages.emit("Getting the playlist's songs…")
            when (val result = load {
                val songs = if (playlist == null) tracks else music.playlistTracks(playlist)
                music.downloads.enqueue(songs)
            }) {
                is LoadState.Ready -> messages.emit(downloadMessage(result.value))
                is LoadState.Failed -> messages.emit(result.message)
                LoadState.Loading -> Unit
            }
        }
    }

    private fun downloadMessage(queued: org.ytm.app.core.DownloadRepository.Queued): String {
        fun songs(n: Int) = if (n == 1) "1 song" else "$n songs"
        val (added, downloading, downloaded) = queued
        return when {
            added > 0 -> "Downloading ${songs(added)}" +
                (if (downloaded > 0) " · ${songs(downloaded)} already on your phone" else "") + "."
            downloading > 0 -> "Already downloading" + (if (downloaded > 0) " · ${songs(downloaded)} done" else "") + "."
            downloaded > 0 -> if (downloaded == 1) "Already downloaded." else "All ${songs(downloaded)} are downloaded already."
            else -> "No songs to download."
        }
    }

    override fun removeDownload(track: Track) {
        viewModelScope.launch {
            (load { music.downloads.remove(track.id) } as? LoadState.Failed)?.let { messages.emit(it.message) }
                ?: messages.emit("Removed from Downloads.")
        }
    }

    private val playlistEdit = MutableStateFlow<SongPlaylistEdit?>(null)
    val edit = playlistEdit.asStateFlow()
    fun closePlaylistEdit() { playlistEdit.value = null }

    private val storyState = MutableStateFlow<StoryRequest?>(null)
    val story = storyState.asStateFlow()
    fun closeStory() { storyState.value = null }
    fun emitMessage(text: String) { viewModelScope.launch { messages.emit(text) } }

    override fun shareStory(track: Track) {
        val loaded = lyricsState.value?.takeIf { it.first == track.id }?.second as? LoadState.Ready
        storyState.value = StoryRequest(
            videoId = track.id,
            title = track.title,
            artist = track.artists.joinToString { it.name },
            album = track.album?.name,
            coverUrl = Covers.url(track.thumbs, Covers.HUGE),
            lyricLines = LyricSelection.extractLines(loaded?.value),
        )
    }

    fun shareCurrentStory(initialRawLyricIndex: Int? = null) {
        val current = state.value.current ?: return
        val id = current.mediaId.substringBefore('/')
        val loaded = lyricsState.value?.takeIf { it.first == id }?.second as? LoadState.Ready
        val lyrics = loaded?.value
        val lines = LyricSelection.extractLines(lyrics)
        val initialIndex = LyricSelection.mapRawIndex(lyrics, initialRawLyricIndex)
        val meta = current.mediaMetadata
        storyState.value = StoryRequest(
            videoId = id,
            title = meta.title?.toString().orEmpty(),
            artist = meta.artist?.toString().orEmpty(),
            album = meta.albumTitle?.toString(),
            coverUrl = meta.artworkUri?.toString(),
            lyricLines = lines,
            initialLyricIndex = initialIndex,
        )
    }

    override fun addToPlaylist(track: Track) { playlistEdit.value = SongPlaylistEdit.Add(track) }

    override fun addManyToPlaylist(tracks: List<Track>) {
        when (tracks.size) {
            0 -> Unit
            1 -> playlistEdit.value = SongPlaylistEdit.Add(tracks.first())
            else -> playlistEdit.value = SongPlaylistEdit.AddMany(tracks)
        }
    }

    fun addQueueToPlaylist(ids: Set<String>) {
        val tracks = state.value.queue.filter { it.mediaId in ids }.map { it.toTrack() }
        if (tracks.isNotEmpty()) playlistEdit.value = SongPlaylistEdit.AddMany(tracks)
    }

    fun removeFromQueue(ids: Set<String>) = command { player ->
        if (!jam.value.guest) {
            for (index in player.mediaItemCount - 1 downTo player.currentMediaItemIndex + 1) {
                if (player.getMediaItemAt(index).mediaId in ids) player.removeMediaItem(index)
            }
        }
    }

    /** Removes a single upcoming queue item by [mediaId] at execution time and reports what was actually removed. */
    fun removeQueueItem(mediaId: String, onRemoved: (Pair<Int, MediaItem>, Long) -> Unit) = command { player ->
        if (jam.value.guest) return@command
        val index = (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == mediaId }
            ?: return@command
        if (index == player.currentMediaItemIndex) return@command
        val removed = player.getMediaItemAt(index)
        val gen = queueGeneration
        player.removeMediaItem(index)
        onRemoved(index to removed, gen)
    }

    /** Clears all upcoming items after the currently playing song and reports the removed entries for Undo. */
    fun clearUpcomingQueue(onCleared: (List<Pair<Int, MediaItem>>, Long) -> Unit) = command { player ->
        if (jam.value.guest) return@command
        val start = player.currentMediaItemIndex + 1
        if (start >= player.mediaItemCount) return@command
        val removed = (start until player.mediaItemCount).map { it to player.getMediaItemAt(it) }
        val gen = queueGeneration
        for (index in player.mediaItemCount - 1 downTo start) {
            player.removeMediaItem(index)
        }
        if (removed.isNotEmpty()) onCleared(removed, gen)
    }

    /** Restores previously removed queue items back to their original indices if the queue has not been replaced. */
    fun restoreQueueItems(entries: List<Pair<Int, MediaItem>>, generation: Long) = command { player ->
        if (jam.value.guest || generation != queueGeneration) return@command
        val existing = (0 until player.mediaItemCount).mapTo(HashSet()) { player.getMediaItemAt(it).mediaId }
        entries.sortedBy { it.first }.forEach { (index, item) ->
            if (item.mediaId !in existing) {
                player.addMediaItem(index.coerceIn(0, player.mediaItemCount), item)
                existing.add(item.mediaId)
            }
        }
    }

    /** Snoozes a song or artist; when that's what's playing, it moves on to the next song. */
    override fun snooze(snooze: org.ytm.app.core.Snooze) {
        command { p ->
            music.settings.snooze(snooze)
            val days = ((snooze.until - System.currentTimeMillis() + 3_600_000) / 86_400_000).coerceAtLeast(1)
            messages.emit("${snooze.label} snoozed for ${if (days == 1L) "a day" else "$days days"}")
            val playing = p.currentMediaItem?.toTrack() ?: return@command
            if (!jam.value.guest && listOf(snooze).covers(playing) && p.hasNextMediaItem()) p.seekToNextMediaItem()
        }
    }

    fun wake(snooze: org.ytm.app.core.Snooze) = viewModelScope.launch { music.settings.wake(snooze.kind, snooze.id) }

    override fun removeFromPlaylist(track: Track, playlistId: String, setId: String) {
        playlistEdit.value = SongPlaylistEdit.Remove(track, playlistId, setId)
    }

    private fun toggles(songs: List<Track>, index: Int): Boolean = toggles(songs.getOrNull(index))

    private fun toggles(track: Track?): Boolean {
        // A swiped-away song isn't shown as playing, so a tap on it starts it like any other.
        val playingId = state.value.current?.takeUnless { dismissed.value }?.mediaId?.substringBefore('/')
        return settings.current.tapToToggle && playingId != null && track?.id == playingId
    }

    override fun tap(songs: List<Track>, index: Int, playlist: String?) {
        if (toggles(songs, index)) toggle()
        else play(songs, index, playlist)
    }

    override fun tapRadio(track: Track) {
        if (toggles(track)) toggle()
        else if (jam.value.guest || !music.isOnline.value) play(listOf(track), 0)
        else radio(track)
    }

    fun lyricsTranslate(on: Boolean) = viewModelScope.launch { settings.lyricsTranslate(on) }
    suspend fun explainLyrics(id: String, song: String, lines: List<String>, line: Int?): AiExplanation {
        if (!settings.current.aiLyrics) return AiExplanation.Failed(AiStatus.NoKey)
        return music.client().aiExplainLyrics(id, song, lines, line?.toUInt())
    }

    fun lyricsRomanize(on: Boolean) = viewModelScope.launch { settings.lyricsRomanize(on) }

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

    val sleepTimer = org.ytm.app.playback.SleepTimer.until
    val sleepMinutes = org.ytm.app.playback.SleepTimer.durationMinutes
    val sleepSongs = org.ytm.app.playback.SleepTimer.remainingSongs

    fun sleepIn(minutes: Int?) {
        org.ytm.app.playback.SleepTimer.set(minutes)
        if (minutes != null) viewModelScope.launch { settings.lastSleepMinutes(minutes) }
        messages.tryEmit(if (minutes == null) "Sleep timer canceled" else "Sleep timer set")
    }

    fun sleepAfterSongs(count: Int) {
        org.ytm.app.playback.SleepTimer.afterSongs(count)
        messages.tryEmit("Sleep timer set")
    }

    fun sleepLonger(minutes: Int) {
        org.ytm.app.playback.SleepTimer.extend(minutes)
        messages.tryEmit("$minutes minutes added to the sleep timer")
    }

    /** 1 normally, falling to 0 while the sleep timer fades the music out. */
    val sleepFade = org.ytm.app.playback.SleepTimer.volume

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
    /**
     * The album [song] is on: its own id, or, for songs that came without one (home shelves
     * often name the album but don't link it), the album search finds by name and artist.
     */
    suspend fun albumOf(song: MediaItem): String? {
        val extras = song.mediaMetadata.extras
        extras?.getString("albumId")?.takeIf { it.isNotBlank() }?.let { return it }
        val title = song.mediaMetadata.albumTitle?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val artist = song.mediaMetadata.artist?.toString().orEmpty()
        val albums = music.client().search("$title $artist".trim(), uniffi.ytm_ffi.SearchScope.EVERYWHERE).albums
        val album = albums.firstOrNull { it.title.equals(title, ignoreCase = true) } ?: albums.firstOrNull()
        return (album?.target as? uniffi.ytm_ffi.Target.Album)?.id
    }

    /** Whether the song is liked: a like made offline and not sent yet counts first. */
    suspend fun liked(id: String): Boolean {
        music.edits.pendingLike(id)?.let { pending ->
            music.markLiked(id, pending)
            return pending
        }
        val isLiked = music.client().songRating(id) == SongRating.LIKE
        music.markLiked(id, isLiked)
        return isLiked
    }

    private val likingSongs = mutableSetOf<String>()

    private suspend fun likeIfNeeded(id: String): LikeOutcome {
        val pending = music.edits.pendingLike(id)
        if (pending == true) {
            music.markLiked(id, true)
            return LikeOutcome.ALREADY_LIKED
        }
        if (pending == null) {
            if (id in music.likedSongs.value) return LikeOutcome.ALREADY_LIKED
            if (music.isOnline.value) {
                val alreadyLiked = try {
                    music.client().songRating(id) == SongRating.LIKE
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: uniffi.ytm_ffi.YtmException.Offline) {
                    false
                } catch (_: uniffi.ytm_ffi.YtmException.Timeout) {
                    false
                }
                if (alreadyLiked) {
                    music.markLiked(id, true)
                    return LikeOutcome.ALREADY_LIKED
                }
            }
        }
        return if (like(id, true, notify = false)) LikeOutcome.LIKED_NOW else LikeOutcome.QUEUED_OFFLINE
    }

    override fun likeSong(track: Track) {
        if (!likingSongs.add(track.id)) return
        viewModelScope.launch {
            try {
                when (val result = load { likeIfNeeded(track.id) }) {
                    is LoadState.Ready -> {
                        val outcome = result.value
                        if (outcome == LikeOutcome.LIKED_NOW) music.likedSongsChanged()
                        messages.emit(
                            when (outcome) {
                                LikeOutcome.LIKED_NOW -> "Added to Liked songs"
                                LikeOutcome.QUEUED_OFFLINE -> "Will like when back online"
                                LikeOutcome.ALREADY_LIKED -> "Already in Liked songs"
                            },
                        )
                    }
                    is LoadState.Failed -> messages.emit(result.message)
                    LoadState.Loading -> Unit
                }
            } finally {
                likingSongs.remove(track.id)
            }
        }
    }

    override fun likeSongs(tracks: List<Track>) {
        val unique = tracks.distinctBy { it.id }
        if (unique.isEmpty()) return
        if (unique.size == 1) {
            likeSong(unique.first())
            return
        }
        val ids = unique.map { it.id }.filter { likingSongs.add(it) }
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                val result = runBulkLike(ids, ::likeIfNeeded)
                if (result.likedNow > 0) music.likedSongsChanged()
                messages.emit(
                    bulkLikeMessage(
                        likedNow = result.likedNow,
                        queuedOffline = result.queuedOffline,
                        failed = result.failed,
                        firstError = result.firstError,
                        alreadyLiked = result.alreadyLiked,
                    ),
                )
            } finally {
                ids.forEach(likingSongs::remove)
            }
        }
    }

    /** Likes or unlikes the song; offline it's kept and sent later. True when it went now. */
    suspend fun like(id: String, value: Boolean, notify: Boolean = true): Boolean {
        val sent = music.edits.sendOrKeep(
            org.ytm.app.core.PendingEdit(
                kind = if (value) org.ytm.app.core.EditKind.LIKE else org.ytm.app.core.EditKind.UNLIKE,
                videoId = id,
            ),
        ) {
            music.client().like(id, value)
        }
        music.markLiked(id, value)
        if (sent && notify) music.likedSongsChanged()
        return sent
    }
    val accountRevision = music.accountRevision

    override fun onCleared() {
        player?.removeListener(listener)
        MediaController.releaseFuture(future)
    }
}


/**
 * What to queue for [songs] from [index]. Online ([playable] null): all of them. Offline: only those
 * on the phone, from the tapped song, or the next one that can play (or the first, at the end).
 * Null when none can.
 */
internal fun <T : Any> offlineQueue(songs: List<T>, index: Int, playable: Set<String>?, id: (T) -> String): Pair<List<T>, Int>? {
    if (playable == null) return songs to index
    val kept = songs.filter { id(it) in playable }
    val from = songs.drop(index).firstOrNull { id(it) in playable } ?: kept.firstOrNull() ?: return null
    return kept to kept.indexOf(from)
}

internal fun offlineQueue(songs: List<Track>, index: Int, playable: Set<String>?) = offlineQueue(songs, index, playable) { it.id }

internal enum class LikeOutcome { LIKED_NOW, QUEUED_OFFLINE, ALREADY_LIKED }

internal data class BulkLikeResult(
    val likedNow: Int,
    val queuedOffline: Int,
    val alreadyLiked: Int,
    val failed: Int,
    val firstError: String? = null,
)

internal suspend fun runBulkLike(
    ids: List<String>,
    likeOne: suspend (String) -> LikeOutcome,
): BulkLikeResult {
    var likedNow = 0
    var queuedOffline = 0
    var alreadyLiked = 0
    var failed = 0
    var firstError: String? = null
    for (index in ids.indices) {
        try {
            when (likeOne(ids[index])) {
                LikeOutcome.LIKED_NOW -> likedNow++
                LikeOutcome.QUEUED_OFFLINE -> queuedOffline++
                LikeOutcome.ALREADY_LIKED -> alreadyLiked++
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (firstError == null) firstError = error.readableMessage()
            if (isFatalBulkLikeError(error)) {
                failed += ids.size - index
                break
            }
            failed++
        }
    }
    return BulkLikeResult(likedNow, queuedOffline, alreadyLiked, failed, firstError)
}

internal fun isFatalBulkLikeError(error: Throwable): Boolean =
    error is uniffi.ytm_ffi.YtmException.SignInRequired ||
        error is uniffi.ytm_ffi.YtmException.AccountChanged ||
        error is uniffi.ytm_ffi.YtmException.RateLimited

internal fun bulkLikeMessage(
    likedNow: Int,
    queuedOffline: Int,
    failed: Int,
    firstError: String? = null,
    alreadyLiked: Int = 0,
): String {
    val total = likedNow + queuedOffline + failed
    val alreadySuffix = if (alreadyLiked > 0) " · $alreadyLiked already liked" else ""
    return when {
        total == 0 && alreadyLiked > 0 ->
            if (alreadyLiked == 1) "Already in Liked songs" else "All $alreadyLiked songs are already in Liked songs"
        failed == 0 && queuedOffline == 0 ->
            (if (likedNow == 1) "Added to Liked songs" else "Added $likedNow songs to Liked songs") + alreadySuffix
        failed == 0 && likedNow == 0 ->
            (if (queuedOffline == 1) "Will like when back online" else "Will like $queuedOffline songs when back online") + alreadySuffix
        failed == 0 ->
            "Liked $likedNow · $queuedOffline will sync when back online$alreadySuffix"
        likedNow == 0 && queuedOffline == 0 ->
            if (alreadyLiked > 0) "$alreadyLiked already liked · $failed failed."
            else firstError ?: "Couldn't like these songs."
        queuedOffline == 0 ->
            "Liked $likedNow of $total songs$alreadySuffix."
        likedNow == 0 ->
            "Will like $queuedOffline of $total songs when back online$alreadySuffix."
        else ->
            "Liked $likedNow, queued $queuedOffline$alreadySuffix · $failed failed."
    }
}
