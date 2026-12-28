// Built on Media3's player internals (sources, data sources, the audio sink), which it marks unstable.
@file:OptIn(UnstableApi::class)

package org.ytm.app.playback

import org.ytm.app.core.covers

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.*
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.*
import org.ytm.app.core.MusicRepository
import uniffi.ytm_ffi.PlaylistCursor
import uniffi.ytm_ffi.Track
import uniffi.ytm_ffi.Thumb
import uniffi.ytm_ffi.JamAction
import uniffi.ytm_ffi.Link
import java.util.UUID
import kotlin.random.Random

fun Track.asMediaItem(playlist: String? = null, radio: Boolean = false, playlistKey: String? = null, playlistIndex: Int = 0): MediaItem {
    val extras = Bundle().apply {
        putStringArray("artistNames", artists.map { it.name }.toTypedArray())
        putStringArray("artistIds", artists.map { it.id }.toTypedArray())
        putString("albumId", album?.id)
        putString("standsFor", standsFor)
        putBoolean("video", video)
        putBoolean("musicVideo", musicVideo)
        plays?.let { putLong("plays", it.toLong()) }
        putString("artist", artists.firstOrNull()?.name)
        putString("playlist", playlist)
        putString("playlistKey", playlistKey)
        putInt("playlistIndex", playlistIndex)
        putBoolean("radio", radio)
        putBoolean("explicit", explicit)
    }
    val metadata = MediaMetadata.Builder().setTitle(title).setArtist(artists.joinToString { it.name })
        .setDurationMs(duration?.toLong()?.times(1000)).setTrackNumber(trackNr?.toInt())
        .setAlbumTitle(album?.name).setArtworkUri(org.ytm.app.core.Covers.url(thumbs, org.ytm.app.core.Covers.HUGE)?.let(Uri::parse))
        .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).setIsPlayable(true).setExtras(extras).build()
    return MediaItem.Builder().setMediaId("$id/${UUID.randomUUID()}").setMediaMetadata(metadata)
        .setUri("ytm://song/$id").build()
}

/** The song a queue item stands for, as the FFI's record (for radio, sharing, menus). */
fun MediaItem.toTrack(): Track = jamTrack()

internal fun MediaItem.jamTrack(): Track {
    val info = mediaMetadata
    val extras = info.extras
    val ids = extras?.getStringArray("artistIds")
    val artists = extras?.getStringArray("artistNames")?.mapIndexed { i, name -> Link(name, ids?.getOrNull(i)) }
        ?: listOfNotNull(info.artist?.let { Link(it.toString(), null) })
    return Track(videoId, info.title?.toString() ?: videoId, artists,
        info.albumTitle?.let { Link(it.toString(), extras?.getString("albumId")) },
        info.durationMs?.div(1000)?.toUInt(), listOfNotNull(info.artworkUri?.let { Thumb(it.toString(), 0u, 0u) }),
        info.trackNumber?.toUShort(), extras?.takeIf { it.containsKey("plays") }?.getLong("plays")?.toULong(),
        extras?.getBoolean("musicVideo") == true, extras?.getBoolean("video") == true,
        extras?.getBoolean("explicit") == true, extras?.getString("standsFor"))
}

// Distribute each group around evenly spaced random positions. When one group is
// about to outnumber its remaining slots it must go next to minimize adjacent repeats.
private fun spread(items: List<MediaItem>, previous: String?, key: (MediaItem) -> String?): List<MediaItem> {
    data class Group(val key: String, val songs: List<MediaItem>, val offset: Double, var index: Int = 0) {
        val left get() = songs.size - index
        val place get() = (index + offset) / songs.size
    }
    val groups = items.groupBy { key(it)?.trim()?.lowercase()?.takeIf(String::isNotEmpty) ?: it.mediaId }
        .map { (k, songs) -> Group(k, songs, Random.nextDouble()) }
    val places = java.util.TreeSet(compareBy<Group> { it.place }.thenBy { it.key }).apply { addAll(groups) }
    val sizes = java.util.TreeSet(compareByDescending<Group> { it.left }.thenBy { it.key }).apply { addAll(groups) }
    val limit = groups.maxOfOrNull { (it.left + (if (it.key == previous) 1 else 0) + items.size - it.left) /
        (items.size - it.left + 1) }?.coerceAtLeast(1) ?: 1
    var last = previous
    return buildList {
        for (left in items.size downTo 1) {
            val biggest = sizes.first()
            val first = places.first()
            val g = when {
                biggest.left.toLong() > limit.toLong() * (left - biggest.left) -> biggest
                first.key == last -> places.higher(first) ?: first
                else -> first
            }
            places.remove(g)
            sizes.remove(g)
            add(g.songs[g.index++])
            last = g.key
            if (g.left > 0) { places.add(g); sizes.add(g) }
        }
    }
}

/** Testable smart shuffle helper: spreads artists apart so repeats are minimized. */
internal fun <T> smartShuffleByArtist(items: List<T>, previousArtist: String? = null, artistKey: (T) -> String?): List<T> {
    if (items.size <= 1) return items
    data class Group(val key: String, val songs: List<T>, val offset: Double, var index: Int = 0) {
        val left get() = songs.size - index
        val place get() = (index + offset) / songs.size
    }
    val groups = items.shuffled()
        .groupBy { artistKey(it)?.trim()?.lowercase()?.takeIf(String::isNotEmpty) ?: "__u_${System.identityHashCode(it)}" }
        .map { (k, songs) -> Group(k, songs, Random.nextDouble()) }
    val places = java.util.TreeSet(compareBy<Group> { it.place }.thenBy { it.key }).apply { addAll(groups) }
    val sizes = java.util.TreeSet(compareByDescending<Group> { it.left }.thenBy { it.key }).apply { addAll(groups) }
    val limit = groups.maxOfOrNull {
        (it.left + (if (it.key == previousArtist) 1 else 0) + items.size - it.left) / (items.size - it.left + 1)
    }?.coerceAtLeast(1) ?: 1
    var last = previousArtist?.trim()?.lowercase()
    return buildList {
        for (left in items.size downTo 1) {
            val biggest = sizes.first()
            val first = places.first()
            val g = when {
                biggest.left.toLong() > limit.toLong() * (left - biggest.left) -> biggest
                first.key == last -> places.higher(first) ?: first
                else -> first
            }
            places.remove(g)
            sizes.remove(g)
            add(g.songs[g.index++])
            last = g.key
            if (g.left > 0) { places.add(g); sizes.add(g) }
        }
    }
}

private fun artist(item: MediaItem) = item.mediaMetadata.extras?.getString("artist")?.trim()?.lowercase()
private fun shuffled(items: List<MediaItem>, previous: MediaItem?, smart: Boolean = true): List<MediaItem> {
    if (!smart) return items.shuffled()
    val byArtist = items.shuffled().groupBy { artist(it) ?: it.mediaId }.values
    val byAlbum = byArtist.flatMap { group -> spread(group, null) { it.mediaMetadata.albumTitle?.toString() } }
    return spread(byAlbum, previous?.let(::artist), ::artist)
}

internal class SongQueue(private val engine: Player, private val music: MusicRepository, private val scope: CoroutineScope) :
    ForwardingSimpleBasePlayer(engine) {
    private var original: MutableList<String>? = null
    private var paging: Job? = null
    private var repeat = Player.REPEAT_MODE_OFF
    private var fillGeneration = 0L
    private var filling = false
    private val history = PlaybackHistory<MediaItem> { it.videoId }

    private val guest get() = JamControls.status.value.guest
    /** The song autoplay last started a radio from, so it asks once per song. */
    private var autoplaySeed: String? = null

    init {
        // Autoplay: as the queue nears its end, carry on with a radio from the song playing.
        engine.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_TIMELINE_CHANGED)) autoplay()
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED)) {
                    if (player.isPlaying && JamControls.status.value.code == null) {
                        player.currentMediaItem?.let(history::played)
                    }
                    rememberPosition()
                }
            }
        })
    }

    private fun rememberPosition() {
        if (!engine.isPlaying || original != null || JamControls.status.value.code != null) return
        val item = engine.currentMediaItem ?: return
        val info = item.mediaMetadata
        val extras = info.extras ?: return
        val key = extras.getString("playlistKey") ?: return
        music.playlistResume.record(key, org.ytm.app.core.PlaylistBookmark(item.videoId, extras.getInt("playlistIndex"),
            info.title?.toString().orEmpty()))
    }

    private fun autoplay() {
        if (!music.settings.current.autoplay || guest || filling) return
        if (engine.repeatMode != Player.REPEAT_MODE_OFF || engine.mediaItemCount == 0) return
        if (engine.currentMediaItem?.let { org.ytm.app.core.isLocalTrackId(it.videoId) } == true) return
        if (paging?.isActive == true) return
        // Two songs from the end, so the next one is ready (and prefetched) before the queue runs out.
        if (engine.currentMediaItemIndex < engine.mediaItemCount - 2) return
        val seed = engine.currentMediaItem?.videoId ?: return
        if (seed == autoplaySeed) return
        startRadio(seed)
    }

    fun followHost() {
        paging?.cancel()
        filling = false
        original = null
        engine.repeatMode = Player.REPEAT_MODE_OFF
        invalidateState()
    }

    fun releaseHost() {
        applyRepeat()
        if (music.settings.current.hideExplicit) removeHidden()
        invalidateState()
    }

    private fun request(action: JamAction): ListenableFuture<*> {
        JamControls.request(action)
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> =
        if (!guest) super.handleSetPlayWhenReady(playWhenReady)
        else if (engine.playWhenReady != playWhenReady) request(JamAction.Toggle)
        else Futures.immediateVoidFuture()

    override fun handleStop(): ListenableFuture<*> = if (!guest) super.handleStop() else handleSetPlayWhenReady(false)

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        if (!guest) {
            if (JamControls.status.value.code == null &&
                (seekCommand == Player.COMMAND_SEEK_TO_PREVIOUS || seekCommand == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)) {
                seekToPreviouslyPlayed()
                return Futures.immediateVoidFuture()
            }
            return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
        return request(when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> JamAction.Skip
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> JamAction.Previous
            Player.COMMAND_SEEK_TO_MEDIA_ITEM -> JamAction.Jump(mediaItemIndex.toUInt())
            else -> JamAction.Seek(positionMs.coerceAtLeast(0).toULong())
        })
    }

    private fun seekToPreviouslyPlayed() {
        val current = engine.currentMediaItem ?: return
        val offline = music.playableOffline.value
        val previous = history.previous(current) { !hidden(it) && (offline == null || org.ytm.app.core.playableOffline(it.videoId, offline)) }
        if (previous == null) {
            if (engine.isCurrentMediaItemSeekable) engine.seekTo(0)
            return
        }
        val index = engine.currentMediaItemIndex
        // Put a replay immediately before the current track so Next returns to it.
        if (index == 0 || engine.getMediaItemAt(index - 1).mediaId != previous.mediaId) {
            val replay = previous.buildUpon().setMediaId("${previous.videoId}/${UUID.randomUUID()}").build()
            engine.addMediaItem(index, replay)
            engine.seekToDefaultPosition(index)
        } else {
            engine.seekToDefaultPosition(index - 1)
        }
        if (engine.playbackState == Player.STATE_IDLE) engine.prepare()
    }

    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> =
        if (guest) Futures.immediateVoidFuture() else super.handleMoveMediaItems(fromIndex, toIndex, newIndex)

    override fun handleReplaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: List<MediaItem>): ListenableFuture<*> =
        if (guest) Futures.immediateVoidFuture() else super.handleReplaceMediaItems(fromIndex, toIndex, mediaItems)

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> =
        if (guest) Futures.immediateVoidFuture() else super.handleRemoveMediaItems(fromIndex, toIndex)

    private fun hidden(item: MediaItem): Boolean =
        music.settings.current.hideExplicit && item.mediaMetadata.extras?.getBoolean("explicit") == true

    /** Snoozed (Settings, Snoozed): left out of what plays on by itself, though a song picked still plays. */
    private fun snoozed(item: MediaItem): Boolean {
        val snoozes = music.settings.current.snoozed
        if (snoozes.isEmpty()) return false
        val extras = item.mediaMetadata.extras
        return snoozes.covers(item.videoId, extras?.getStringArray("artistIds")?.toList().orEmpty(),
            extras?.getStringArray("artistNames")?.toList().orEmpty())
    }

    private fun left(item: MediaItem) = hidden(item) || snoozed(item)

    /** Takes what's snoozed out of the songs still to come, after a new snooze. */
    fun removeSnoozed() {
        if (guest) return
        for (i in engine.mediaItemCount - 1 downTo engine.currentMediaItemIndex + 1) {
            if (snoozed(engine.getMediaItemAt(i))) engine.removeMediaItem(i)
        }
    }

    fun removeHidden() {
        if (guest) return
        for (i in engine.mediaItemCount - 1 downTo 0) {
            if (i != engine.currentMediaItemIndex && hidden(engine.getMediaItemAt(i))) engine.removeMediaItem(i)
        }
    }

    override fun handleAddMediaItems(index: Int, mediaItems: List<MediaItem>): ListenableFuture<*> =
        if (guest) {
            mediaItems.firstOrNull()?.jamTrack()?.let { request(if (index <= engine.currentMediaItemIndex + 1) JamAction.Next(it) else JamAction.Add(it)) }
            Futures.immediateVoidFuture()
        } else super.handleAddMediaItems(index, mediaItems.filterNot(::hidden))

    /** Live lyrics' line, shown as the title in the system's media controls; null shows the song. */
    private var lyric: String? = null
    /** What shows under it: the lyric that follows, or the song when null. */
    private var lyricNext: String? = null

    /**
     * Shows [line] in place of the song's title wherever the system shows what's playing:
     * the phone's island, the notification, the lock screen. The app's own screens read the
     * song itself (the item, not this metadata), so they're unaffected.
     */
    fun showLyric(line: String?, next: String? = null) {
        if (line == lyric && next == lyricNext) return
        lyric = line
        lyricNext = next
        invalidateState()
    }

    override fun getState(): State {
        val state = super.getState().buildUpon()
            .setShuffleModeEnabled(original != null).setRepeatMode(if (guest) Player.REPEAT_MODE_OFF else repeat).build()
        val line = lyric ?: return state
        val index = state.currentMediaItemIndex
        if (index !in state.playlist.indices) return state
        val item = state.playlist[index]
        val song = item.mediaMetadata ?: item.mediaItem.mediaMetadata
        val underneath = lyricNext
            ?: listOfNotNull(song.title, song.artist).map { it.toString() }.filter { it.isNotBlank() }.joinToString(" · ")
        val shown = song.buildUpon().setTitle(line).setDisplayTitle(line).setArtist(underneath).setSubtitle(underneath).build()
        val playlist = state.playlist.toMutableList().also { it[index] = item.buildUpon().setMediaMetadata(shown).build() }
        return state.buildUpon().setPlaylist(playlist).build()
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        if (guest) return Futures.immediateVoidFuture()
        repeat = repeatMode
        applyRepeat()
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    private fun applyRepeat() {
        engine.repeatMode = if (filling && repeat == Player.REPEAT_MODE_ALL) Player.REPEAT_MODE_OFF else repeat
    }
    private fun items() = List(engine.mediaItemCount, engine::getMediaItemAt)

    override fun handleSetShuffleModeEnabled(enabled: Boolean): ListenableFuture<*> {
        if (guest) return Futures.immediateVoidFuture()
        val current = engine.currentMediaItem ?: return Futures.immediateVoidFuture()
        if (enabled == (original != null)) return Futures.immediateVoidFuture()
        val songs = items()
        val ordered = if (enabled) {
            original = songs.map { it.mediaId }.toMutableList()
            listOf(current) + shuffled(songs.filter { it.mediaId != current.mediaId }, current, music.settings.current.smartShuffle)
        } else {
            val positions = original!!.withIndex().associate { it.value to it.index }
            original = null
            val index = engine.currentMediaItemIndex
            val anchor = positions[current.mediaId] ?: songs.take(index).asReversed()
                .firstNotNullOfOrNull { positions[it.mediaId] } ?: -1
            songs.withIndex().sortedWith(compareBy<IndexedValue<MediaItem>> { positions[it.value.mediaId] ?: anchor }
                .thenBy { if (it.value.mediaId in positions) 0 else if (current.mediaId in positions && it.index < index) -1 else 1 })
                .map { it.value }
        }
        // Keep the current MediaSource (and its buffered position) alive.
        engine.removeMediaItems(engine.currentMediaItemIndex + 1, engine.mediaItemCount)
        engine.removeMediaItems(0, engine.currentMediaItemIndex)
        val at = ordered.indexOfFirst { it.mediaId == current.mediaId }
        engine.addMediaItems(0, ordered.take(at))
        engine.addMediaItems(ordered.drop(at + 1))
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        val radioSeed = mediaItems.singleOrNull()?.takeIf { it.mediaMetadata.extras?.getBoolean("radio") == true }
        val selected = radioSeed ?: mediaItems.getOrNull(startIndex)
        if (guest) {
            val track = (selected ?: mediaItems.firstOrNull())?.jamTrack() ?: return Futures.immediateVoidFuture()
            return request(if (track.id == engine.currentMediaItem?.videoId) JamAction.Toggle else JamAction.Add(track))
        }
        // Snoozed songs stay out of a playlist or album you play, except the one you picked.
        val visible = mediaItems.filterNot { hidden(it) || (it !== selected && snoozed(it)) }
        if (mediaItems.isNotEmpty() && (visible.isEmpty() || selected?.let(::hidden) == true)) {
            return Futures.immediateVoidFuture()
        }
        val visibleStart = selected?.let(visible::indexOf) ?: startIndex
        val generation = ++fillGeneration
        paging?.cancel()
        val id = mediaItems.firstOrNull()?.mediaMetadata?.extras?.getString("playlist")
        filling = id != null
        applyRepeat()
        val keepShuffle = original != null && radioSeed == null
        original = null
        // A radio is explicitly requested, so autoplay must leave this seed to that request.
        if (radioSeed != null) autoplaySeed = radioSeed.videoId
        val pendingGuests = JamControls.waitingGuestSongs().filterNot { hidden(it) || it.videoId == selected?.videoId }
        if (radioSeed != null && radioSeed.videoId == engine.currentMediaItem?.videoId) {
            // A radio from the song playing: the session starts from it.
            ListeningTrail.reset(engine.currentMediaItem?.toTrack())
            engine.removeMediaItems(engine.currentMediaItemIndex + 1, engine.mediaItemCount)
            engine.removeMediaItems(0, engine.currentMediaItemIndex)
            engine.addMediaItems(pendingGuests)
            invalidateState()
            startRadio(radioSeed.videoId)
            return Futures.immediateVoidFuture()
        }
        // Something new to play: a new listening session.
        ListeningTrail.reset()
        val withGuests = if (visible.isEmpty() || pendingGuests.isEmpty()) visible else visible.toMutableList().apply {
            addAll((visibleStart + 1).coerceIn(0, size), pendingGuests)
        }
        val result = super.handleSetMediaItems(withGuests, visibleStart, startPositionMs)
        if (keepShuffle) handleSetShuffleModeEnabled(true)
        if (radioSeed != null) startRadio(radioSeed.videoId)
        if (id != null) paging = scope.launch {
            try { fill(id, mediaItems.map { it.videoId }, selected?.mediaMetadata?.extras?.getString("playlistKey")) }
            finally {
                if (isActive && fillGeneration == generation) {
                    filling = false
                    applyRepeat()
                    if (repeat == Player.REPEAT_MODE_ALL && engine.playWhenReady && engine.playbackState == Player.STATE_ENDED) {
                        engine.seekToDefaultPosition(0)
                    }
                }
            }
        }
        return result
    }

    private fun startRadio(seed: String) {
        autoplaySeed = seed
        paging = scope.launch {
            try {
                val songs = music.client().moreQuickPicks(seed)
                ensureActive()
                val seen = items().map { it.videoId }.toMutableSet()
                append(songs.filter { seen.add(it.id) }.map { it.asMediaItem() }.filterNot(::left))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { android.util.Log.w("YtmApp", "Radio failed: ${e.javaClass.simpleName}") }
        }
    }

    /** Compare and insert on the playback thread in one operation. */
    fun insertSteered(args: Bundle): Int {
        val room = JamControls.status.value
        val preferences = music.settings.current
        val targetRoom = args.getString("roomCode")
        val allowed = if (targetRoom == null) preferences.aiSteer && room.code == null
            else preferences.aiJam && room.host && room.code == targetRoom && room.logId == args.getString("roomLog")
        if (!allowed || engine.currentMediaItem == null || !SteeredQueue.matches(engine, args)) return -1
        val replace = args.containsKey("keepUpcoming")
        if (replace && engine.shuffleModeEnabled) return -1
        val next = engine.currentMediaItemIndex + 1
        val keepEnd = if (replace) next + args.getInt("keepUpcoming").coerceIn(0, engine.mediaItemCount - next)
            else engine.mediaItemCount
        val seen = List(keepEnd) { engine.getMediaItemAt(it).videoId }.toMutableSet()
        val songs = SteeredQueue.songs(args).filter { !left(it) && seen.add(it.videoId) }
        if (songs.isNotEmpty()) {
            val waiting = engine.playWhenReady && engine.playbackState == Player.STATE_ENDED
            val insertAt = if (replace || targetRoom != null) keepEnd else next
            if (replace) engine.replaceMediaItems(keepEnd, engine.mediaItemCount, songs)
            else engine.addMediaItems(insertAt, songs)
            if (waiting) engine.seekToDefaultPosition(next)
        }
        return songs.size
    }

    private fun append(songs: List<MediaItem>) {
        if (songs.isEmpty()) return
        val at = engine.mediaItemCount
        val waiting = engine.playWhenReady && engine.playbackState == Player.STATE_ENDED
        engine.addMediaItems(songs)
        if (waiting) engine.seekToDefaultPosition(at)
    }

    private suspend fun fill(id: String, loaded: List<String>, playlistKey: String?) {
        var cursor: PlaylistCursor? = null
        var offset = 0
        var pageStart = 0
        try {
            val client = music.client()
            val first = client.playlist(id)
            cursor = first.continuation
            var tracks = try { first.collection.entries.map { it.track } } finally { first.collection.destroy() }
            while (true) {
                val overlap = minOf(tracks.size, loaded.size - offset)
                if (tracks.take(overlap).map { it.id } != loaded.subList(offset, offset + overlap)) return
                offset += overlap
                val more = tracks.drop(overlap).mapIndexed { index, track ->
                    track.asMediaItem(playlistKey = playlistKey, playlistIndex = pageStart + overlap + index)
                }.filterNot(::left)
                val order = original
                if (order == null) append(more)
                else if (more.isNotEmpty()) {
                    order.addAll(more.map { it.mediaId })
                    val keep = (engine.currentMediaItemIndex + 2).coerceAtMost(engine.mediaItemCount)
                    val rest = items().drop(keep) + more
                    engine.removeMediaItems(keep, engine.mediaItemCount)
                    append(shuffled(rest, engine.getMediaItemAt(keep - 1), music.settings.current.smartShuffle))
                }
                pageStart += tracks.size
                val next = cursor ?: break
                val page = try { client.playlistMore(next) } finally { next.destroy(); cursor = null }
                cursor = page.continuation
                tracks = page.entries.map { it.track }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { android.util.Log.w("YtmApp", "Queue paging failed: ${e.javaClass.simpleName}") }
        finally { cursor?.destroy() }
    }
}
