package org.ytm.app.playback

import android.content.Context
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.Immutable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.ytm.app.core.LiveLyricsMode
import org.ytm.app.core.MusicRepository
import uniffi.ytm_ffi.LyricsLine

/** The line being sung, with what the pill and the island show around it. */
@Immutable
internal data class LiveLine(
    val videoId: String,
    val title: String,
    val artist: String,
    val artwork: Uri?,
    val line: String,
    /** The part of [line] being sung now, short enough for the island to show without scrolling; null in the intro. */
    val chunk: String?,
    /** The part after [chunk]: the rest of this line or the start of the next. */
    val nextChunk: String?,
    /** How far through [line] the singing is, 0..1, by its share of the line's time. */
    val sung: Float,
    val next: String?,
    val position: Long,
    val duration: Long,
    val playing: Boolean,
)

/**
 * Live lyrics: the line being sung, shown outside the app while it's in the background:
 * in the system's media controls (which the phone's island, the notification and the lock
 * screen show) or in a floating pill over other apps. Only songs with synced lyrics show.
 * Lives with the playback service, so it follows the player with the app closed.
 */
internal class LiveLyrics(
    private val context: Context,
    private val player: ExoPlayer,
    private val queue: SongQueue,
    private val music: MusicRepository,
    private val scope: CoroutineScope,
) : Player.Listener {
    private val live = MutableStateFlow<LiveLine?>(null)
    val state: StateFlow<LiveLine?> = live.asStateFlow()
    private val playingFlow = MutableStateFlow(false)

    private var mode = LiveLyricsMode.OFF
    private var foreground = true
    /** The pill's ✕: hidden until the app is opened again. */
    private var dismissed = false
    private var lyricsFor: String? = null
    private var lines: List<LyricsLine> = emptyList()
    private var loading: Job? = null

    private val pill = LyricsPill(context, player, state) { dismissed = true; render() }
    private val lifecycle = LifecycleEventObserver { owner, _ ->
        val shown = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (shown != foreground) {
            foreground = shown
            if (shown) dismissed = false
            render()
        }
    }

    fun start() {
        // The island used to be a notification of its own; its channel isn't used any more.
        context.getSystemService(android.app.NotificationManager::class.java)?.deleteNotificationChannel("live_lyrics")
        player.addListener(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(lifecycle)
        scope.launch {
            music.settings.values.filterNotNull().map { it.liveLyrics }.distinctUntilChanged().collect {
                mode = it
                update()
            }
        }
        playingFlow.value = player.isPlaying
        scope.launch {
            playingFlow.collectLatest { playing ->
                if (!playing) return@collectLatest
                while (isActive) {
                    update()
                    delay(250)
                }
            }
        }
    }

    fun stop() {
        player.removeListener(this)
        ProcessLifecycleOwner.get().lifecycle.removeObserver(lifecycle)
        queue.showLyric(null)
        LockLyricsState.update(null)
        pill.hide()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        playingFlow.value = isPlaying
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY)) update()
    }

    /** Works out the line for the player's position and shows it where it belongs. */
    private fun update() {
        val item = player.currentMediaItem
        val id = item?.videoId
        val wallpaperActive = LockLyricsState.hasActiveEngine()
        val overlayActive = music.settings.current.lockScreenPlayer
        val widgetActive = NowPlayingWidget.hasPlacedWidgets(context)
        val activePlayback = player.playbackState != Player.STATE_IDLE && player.playbackState != Player.STATE_ENDED
        if ((mode == LiveLyricsMode.OFF && !wallpaperActive && !overlayActive && !widgetActive) || id == null || !activePlayback) {
            live.value = null
            LockLyricsState.update(null)
            render()
            return
        }
        if (id != lyricsFor) {
            lyricsFor = id
            lines = emptyList()
            loading?.cancel()
            loading = scope.launch {
                lines = try {
                    music.client().lyrics(id)?.lines.orEmpty().sortedBy { it.startMs }
                } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
                update()
            }
        }
        val metadata = item.mediaMetadata
        val title = metadata.title?.toString().orEmpty()
        val artist = metadata.artist?.toString().orEmpty()
        if (lines.isEmpty()) {
            live.value = null
            if (wallpaperActive) {
                LockLyricsState.update(
                    LockLyricsSnapshot(
                        videoId = id,
                        title = title,
                        artist = artist,
                        artwork = metadata.artworkUri,
                        prevLine = null,
                        line = null,
                        nextLine = null,
                        sung = 0f,
                        playing = player.isPlaying,
                    ),
                )
            }
            render()
            return
        }
        val position = (player.currentPosition + music.trackExtras.lyricsOffsetMs(id)).coerceAtLeast(0L)
        val index = lines.indexOfLast { it.startMs.toLong() <= position }
        val current = lines.getOrNull(index)
        // How far into the line, by time: to its end, else the next line, else a few seconds.
        val sung = current?.let { at ->
            val start = at.startMs.toLong()
            val end = (at.endMs?.toLong() ?: lines.getOrNull(index + 1)?.startMs?.toLong() ?: (start + 4000))
                .coerceAtLeast(start + 1)
            ((position - start).toFloat() / (end - start)).coerceIn(0f, 1f)
        } ?: 0f
        val pieces = current?.let { chunks(it.text) }.orEmpty()
        val at = chunkIndex(pieces, sung)
        val chunk = pieces.getOrNull(at)
        val nextChunk = pieces.getOrNull(at + 1)
            ?: lines.getOrNull(index + 1)?.let { chunks(it.text).firstOrNull() }
        val liveLine = LiveLine(
            videoId = id,
            title = title,
            artist = artist,
            artwork = metadata.artworkUri,
            // Before the first line, a note while the intro plays.
            line = current?.text ?: "♪",
            chunk = chunk,
            nextChunk = nextChunk,
            sung = sung,
            next = lines.getOrNull(index + 1)?.text,
            position = position,
            duration = player.duration.coerceAtLeast(0),
            playing = player.isPlaying,
        )
        live.value = liveLine
        val prevLineText = if (index > 0) lines.getOrNull(index - 1)?.text else null
        if (widgetActive) {
            NowPlayingWidget.updateLyric(context, id, liveLine.line, prevLineText, liveLine.next)
        }
        if (wallpaperActive) {
            LockLyricsState.update(
                LockLyricsSnapshot(
                    videoId = id,
                    title = title,
                    artist = artist,
                    artwork = metadata.artworkUri,
                    prevLine = prevLineText,
                    line = liveLine.line,
                    nextLine = liveLine.next,
                    sung = sung,
                    playing = player.isPlaying,
                ),
            )
        }
        render()
    }

    private fun render() {
        val line = live.value
        val active = player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING
        val visible = mode != LiveLyricsMode.OFF && !foreground && line != null && active
        // Auto is the island: every phone has media controls, and phones with an island show them there.
        val useIsland = mode == LiveLyricsMode.ISLAND || mode == LiveLyricsMode.AUTO
        val usePill = mode == LiveLyricsMode.FLOATING
        // The island's two lines read as the lyric: what's sung now, then what's next in grey.
        // In the intro it shows the song as usual.
        val showing = line?.chunk?.takeIf { visible && useIsland }
        queue.showLyric(showing, if (showing != null) line.nextChunk else null)
        if (visible && usePill && !dismissed && Settings.canDrawOverlays(context)) pill.show() else pill.hide()
    }
}

/** The island shows about this many characters before it starts scrolling. */
private const val CHUNK = 28

/** [text] cut at word boundaries into pieces of up to [CHUNK] characters. */
internal fun chunks(text: String): List<String> {
    if (text.length <= CHUNK) return listOf(text)
    val pieces = mutableListOf<String>()
    var piece = ""
    for (word in text.split(' ').filter { it.isNotEmpty() }) {
        piece = when {
            piece.isEmpty() -> word
            piece.length + 1 + word.length <= CHUNK -> "$piece $word"
            else -> { pieces += piece; word }
        }
    }
    if (piece.isNotEmpty()) pieces += piece
    return pieces
}

/** Which of [pieces] is being sung when [sung] of the line has passed: each lasts its share of the letters. */
internal fun chunkIndex(pieces: List<String>, sung: Float): Int {
    if (pieces.size <= 1) return 0
    val total = pieces.sumOf { it.length }.coerceAtLeast(1)
    var passed = 0
    pieces.forEachIndexed { i, p ->
        passed += p.length
        if (sung * total < passed) return i
    }
    return pieces.lastIndex
}

/** The piece of [text] being sung when [sung] of the line has passed. */
internal fun chunkAt(text: String, sung: Float): String = chunks(text).let { it[chunkIndex(it, sung)] }
