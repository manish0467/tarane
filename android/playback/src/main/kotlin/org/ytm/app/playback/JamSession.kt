package org.ytm.app.playback

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.ytm.app.core.JamMemberRow
import org.ytm.app.core.JamReactionRow
import org.ytm.app.core.JamVoteRow
import org.ytm.app.core.JamRow
import org.ytm.app.core.MusicRepository
import uniffi.ytm_ffi.*
import kotlin.math.abs

data class JamStatus(
    val code: String? = null, val link: String = "", val host: Boolean = false,
    val you: String = "", val hostId: String = "", val members: List<JamMember> = emptyList(),
    val control: Boolean = false, val queue: Boolean = true, val reconnecting: Boolean = false,
    val message: String? = null,
    /** This Jam's entry in the phone's play log ([org.ytm.app.core.JamRow.id]), while in a room. */
    val logId: String? = null,
    /** Whether the room passes on reactions and votes: an older relay doesn't. */
    val reactions: Boolean = false,
    /** Each song's votes (by video id), from those in the room now. */
    val votes: Map<String, JamTally> = emptyMap(),
    /** How this phone voted on each song: 1 up, -1 down. */
    val voted: Map<String, Int> = emptyMap(),
    /** Whether the room passes on chat and voice notes: an older relay doesn't. */
    val chat: Boolean = false,
    /** Whether the room passes on who's on a phone call: an older relay doesn't. */
    val calls: Boolean = false,
    /** Who in the room is on a phone call now (member ids, this phone's own included). */
    val onCall: Set<String> = emptySet(),
) {
    val guest get() = code != null && !host
    /** Whether reactions and votes can be sent right now. */
    val canReact get() = code != null && reactions && you.isNotEmpty() && !reconnecting
    /** Whether chat and voice notes can be sent right now. */
    val canChat get() = code != null && chat && you.isNotEmpty() && !reconnecting
}

/** A chat message or voice note in a Jam: someone else's, or this phone's own ([you]). */
data class JamMessage(
    val id: Long, val name: String, val you: Boolean, val at: Long,
    val text: String? = null,
    /** A voice note's audio file on this phone, and its length. */
    val voice: java.io.File? = null, val durationMs: Long = 0,
)

data class JamTally(val up: Int, val down: Int)

/** A reaction to float up the screen: someone else's, or this phone's own ([you]). */
data class JamReaction(val name: String, val emoji: String, val you: Boolean)

/** UI accesses this on the main thread after its MediaController connects. */
object JamControls {
    internal var session: JamSession? = null
    internal val mutable = MutableStateFlow(JamStatus())
    val status = mutable.asStateFlow()
    internal val sent = MutableSharedFlow<JamReaction>(extraBufferCapacity = 32)
    /** Reactions as they come, for the screen to float up. */
    val reactions = sent.asSharedFlow()
    /** What can be sent, in order. */
    val emoji: List<String> by lazy { jamReactions() }

    internal val chatLog = MutableStateFlow<List<JamMessage>>(emptyList())
    /** This room's chat and voice notes, oldest first (the latest 200), until you leave. */
    val messages = chatLog.asStateFlow()
    internal val arrived = MutableSharedFlow<JamMessage>(extraBufferCapacity = 16)
    /** Messages from others as they come, for a bubble on screen and to play voice notes. */
    val incoming = arrived.asSharedFlow()
    internal val unseen = MutableStateFlow(0)
    /** Messages from others since the chat was last open. */
    val unread = unseen.asStateFlow()
    fun markRead() { unseen.value = 0 }
    /** Where voice notes are kept while in a room (the service sets it). */
    internal var voiceDir: java.io.File? = null

    private val ducked = MutableStateFlow(1f)
    /** How loud the music plays while a voice note does: 1 normally. */
    val duck = ducked.asStateFlow()
    fun duck(on: Boolean) { ducked.value = if (on) 0.25f else 1f }

    internal val silenced = MutableStateFlow(false)
    /** On a call, the music plays on without a sound, so it's where the room is when the call ends. */
    val silent = silenced.asStateFlow()
    /** What the Jam makes of the music's volume: a voice note turns it down, a call off. */
    val volume: Float get() = if (silenced.value) 0f else duck.value

    @Volatile private var voiceUntil = 0L
    /**
     * Recording a voice note ([on]), and for a moment after: some phones count the call mic as
     * a call, which it isn't.
     */
    fun recordingVoice(on: Boolean) { voiceUntil = if (on) Long.MAX_VALUE else SystemClock.elapsedRealtime() + 2000 }
    internal val recordingVoice get() = SystemClock.elapsedRealtime() < voiceUntil

    fun open(input: String?, name: String) = session?.open(input, name)
    fun leave() = session?.leave()
    fun permissions(control: Boolean, queue: Boolean) = session?.permissions(control, queue)
    fun request(action: JamAction) = session?.request(action)
    fun react(emoji: String) = session?.react(emoji)
    fun chat(text: String) = session?.chat(text)
    /** Sends a recorded voice note (AAC in MP4) of [durationMs]. */
    fun voice(file: java.io.File, durationMs: Long) = session?.voice(file, durationMs)
    /** 1 up, -1 down, 0 takes the vote back. */
    fun vote(videoId: String, value: Int) = session?.vote(videoId, value)

    /** Who put [videoId] in the Jam's queue, if a guest did. Kept on the phone. */
    fun addedBy(videoId: String): String? = session?.addedBy(videoId)
}

internal class JamSession(
    private val engine: ExoPlayer, private val queue: SongQueue, private val music: MusicRepository,
    private val scope: CoroutineScope, private val activeChanged: (Boolean) -> Unit,
    private val audio: android.media.AudioManager?,
) : Player.Listener {
    private val status get() = JamControls.mutable.value
    private fun show(value: JamStatus) { JamControls.mutable.value = value }
    private val main = Handler(Looper.getMainLooper())
    private var generation = 0L
    private var room: JamRoom? = null
    private var heartbeat: Job? = null
    private var last: JamPlayback? = null
    private var stamp = 0L
    private var loadStarted: Long? = null
    private var loadAheadMs = 800L
    private var sentFrom = 0
    private var sentItems: List<String>? = null
    private var sentIndex = -1
    private var owner = mutableMapOf<String, String>()
    private var by = mutableMapOf<String, String>()
    /** Who is in the room as the play log has it: member id to name. */
    private val present = mutableMapOf<String, String>()
    private var lastReaction = 0L
    private var lastChat = 0L
    private var nextMessage = 0L
    /** Songs the host's app skipped because the room voted them off, so each goes only once. */
    private val votedOff = mutableSetOf<String>()
    /** Watches for this phone's calls while in a room. */
    private var callWatch: Job? = null
    private var yourCall = false
    /** The host's app paused the room for a call, and whether it was playing then. */
    private var held = false
    private var playAfterHold = false

    fun addedBy(videoId: String): String? = if (status.code != null) by[videoId] else null

    fun open(input: String?, name: String) {
        if (room != null) return
        val version = ++generation
        val events = object : JamEvents {
            override fun update(event: JamUpdate) {
                val received = SystemClock.elapsedRealtime()
                main.post { if (generation == version) receive(event, received) }
            }
        }
        scope.launch {
            try {
                val client = music.client()
                if (version != generation) return@launch
                val display = name.trim().take(32).ifEmpty { "Guest" }
                val handle = if (input == null) client.hostJam(display, events) else client.joinJam(input, display, events)
                room = handle
                val log = java.util.UUID.randomUUID().toString()
                show(JamStatus(handle.code(), handle.shareLink(), host = input == null, logId = log))
                val started = System.currentTimeMillis()
                scope.launch { quietly("Jam log") { music.plays.jamStarted(JamRow(log, handle.code(), input == null, started, null)) } }
                if (input != null) queue.followHost()
                engine.playbackParameters = PlaybackParameters(1f, music.settings.current.pitch)
                engine.pauseAtEnd(input != null)
                activeChanged(true)
                watchCalls()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { leave(); show(JamStatus(message = e.localizedMessage ?: "Could not open room")) }
        }
    }

    fun leave(end: Boolean = status.host, message: String? = null) {
        generation++
        heartbeat?.cancel()
        callWatch?.cancel()
        callWatch = null
        yourCall = false
        held = false
        silence(false)
        room?.let { it.leave(end); it.destroy() }
        val active = room != null
        room = null
        status.logId?.let { log ->
            val at = System.currentTimeMillis()
            scope.launch { quietly("Jam log") { music.plays.jamEnded(log, at) } }
        }
        present.clear()
        votedOff.clear()
        JamControls.chatLog.value = emptyList()
        JamControls.unseen.value = 0
        JamControls.duck(false)
        JamControls.voiceDir?.let { dir -> scope.launch(Dispatchers.IO) { dir.deleteRecursively() } }
        by.clear()
        owner.clear()
        last = null
        sentItems = null
        loadStarted = null
        loadAheadMs = 800L
        show(JamStatus(message = message))
        if (active) {
            engine.pauseAtEnd(false)
            engine.playbackParameters = PlaybackParameters(music.settings.current.speed, music.settings.current.pitch)
            queue.releaseHost()
            activeChanged(false)
        }
    }

    fun permissions(control: Boolean, add: Boolean) {
        if (status.host) room?.permissions(control, add)
    }

    fun react(emoji: String) {
        val handle = room ?: return
        if (!status.canReact || emoji !in JamControls.emoji) return
        // Two or three a second is a lot of hearts already, and the relay limits how fast anyone sends.
        val now = SystemClock.elapsedRealtime()
        if (now - lastReaction < 300) return
        lastReaction = now
        handle.react(emoji)
        reacted(status.members.firstOrNull { it.id == status.you }?.name ?: "You", emoji, you = true)
    }

    private fun reacted(name: String, emoji: String, you: Boolean) {
        JamControls.sent.tryEmit(JamReaction(name, emoji, you))
        val log = status.logId ?: return
        val row = JamReactionRow(jamId = log, videoId = engine.currentMediaItem?.videoId, emoji = emoji, name = name, you = you,
            at = System.currentTimeMillis())
        scope.launch { quietly("Jam log") { music.plays.reacted(row) } }
    }

    private fun yourName() = status.members.firstOrNull { it.id == status.you }?.name ?: "You"

    private fun post(message: JamMessage) {
        JamControls.chatLog.value = (JamControls.chatLog.value + message).takeLast(200)
        if (!message.you) {
            JamControls.unseen.value++
            JamControls.arrived.tryEmit(message)
        }
    }

    fun chat(text: String) {
        val handle = room ?: return
        val clean = text.trim().take(500)
        if (!status.canChat || clean.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastChat < 400) return
        lastChat = now
        handle.chat(clean)
        post(JamMessage(nextMessage++, yourName(), you = true, at = System.currentTimeMillis(), text = clean))
    }

    fun voice(file: java.io.File, durationMs: Long) {
        val handle = room ?: return
        if (!status.canChat) return
        val audio = file.readBytes()
        if (audio.isEmpty() || audio.size > 150 * 1024) { show(status.copy(message = "That voice note is too long to send")); return }
        handle.voice(audio, durationMs.coerceIn(1, 30_000).toULong())
        post(JamMessage(nextMessage++, yourName(), you = true, at = System.currentTimeMillis(), voice = file, durationMs = durationMs))
    }

    private fun received(name: String, audio: ByteArray, durationMs: Long) {
        val dir = JamControls.voiceDir ?: return
        val id = nextMessage++
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                dir.mkdirs()
                java.io.File(dir, "in-$id.m4a").also { it.writeBytes(audio) }
            }
            post(JamMessage(id, name, you = false, at = System.currentTimeMillis(), voice = file, durationMs = durationMs))
        }
    }

    fun vote(videoId: String, value: Int) {
        val handle = room ?: return
        if (!status.canReact) return
        val v = value.coerceIn(-1, 1)
        handle.vote(videoId, v.toByte())
        show(status.copy(voted = if (v == 0) status.voted - videoId else status.voted + (videoId to v)))
    }

    /**
     * The host's app skips the song playing when most of the room voted it down (more down than
     * up, from over half of those in it), once per song.
     */
    private fun skipVotedOff() {
        if (!status.host) return
        val song = engine.currentMediaItem ?: return
        val id = song.videoId
        val tally = status.votes[id] ?: return
        if (tally.down <= tally.up || tally.down * 2 <= status.members.size || id in votedOff || !engine.hasNextMediaItem()) return
        votedOff += id
        engine.seekToNextMediaItem()
        show(status.copy(message = "“${song.mediaMetadata.title ?: "That song"}” was voted off"))
    }

    /**
     * Polls the phone's audio mode, once a second while in a room: ringing, a phone call, or a
     * call in another app (WhatsApp, Meet) all leave the normal mode, and none needs a permission.
     */
    private fun watchCalls() {
        callWatch?.cancel()
        callWatch = scope.launch {
            while (isActive) {
                val mode = audio?.mode ?: android.media.AudioManager.MODE_NORMAL
                val calling = mode in 1..6 && !JamControls.recordingVoice
                if (calling != yourCall) {
                    yourCall = calling
                    if (status.calls && status.you.isNotEmpty() && !status.reconnecting) room?.call(calling)
                    if (status.you.isNotEmpty()) show(status.copy(onCall = if (calling) status.onCall + status.you else status.onCall - status.you))
                }
                callsChanged()
                delay(1000)
            }
        }
    }

    /**
     * What calls do to the music. The host's choice: pause the room while anyone's on one, or
     * keep it playing. Keeping it playing, a phone on a call plays on silently, so when the call
     * ends it's where everyone else is; a guest's always does (a paused room just stays paused).
     */
    private fun callsChanged() {
        val pause = status.host && music.settings.current.jamPausesForCalls
        silence(yourCall && !pause)
        val calling = status.onCall.filter { id -> id == status.you || status.members.any { it.id == id } }
        if (pause && calling.isNotEmpty()) {
            if (held) return
            held = true
            playAfterHold = engine.playWhenReady && engine.playbackState != Player.STATE_ENDED
            if (playAfterHold) engine.pause()
            val names = calling.map { id -> if (id == status.you) "you're" else (status.members.firstOrNull { it.id == id }?.name ?: "someone") + " is" }
            show(status.copy(message = "Paused while ${names.first()} on a call"))
        } else if (held) {
            held = false
            // Unless someone pressed play meanwhile, or nothing was playing.
            if (playAfterHold && !engine.playWhenReady && engine.mediaItemCount > 0) {
                if (engine.playbackState == Player.STATE_IDLE) engine.prepare()
                engine.play()
            }
            playAfterHold = false
        }
    }

    /** Plays on without a sound or audio focus ([on]), or back to normal. */
    private fun silence(on: Boolean) {
        if (JamControls.silenced.value == on) return
        JamControls.silenced.value = on
        // Without audio focus the call doesn't pause it; given back, the player asks for it again.
        engine.setAudioAttributes(engine.audioAttributes, !on)
    }

    private fun waiting(id: String) = (engine.currentMediaItemIndex + 1 until engine.mediaItemCount)
        .count { owner[engine.getMediaItemAt(it).videoId] == id }

    fun request(action: JamAction) {
        if (!status.guest) return
        val add = action is JamAction.Add || action is JamAction.Next
        val denied = when {
            status.you.isEmpty() || status.reconnecting -> "Waiting for the room"
            add && !status.queue -> "The host turned off queue additions"
            add && waiting(status.you) >= 5 -> "You already have five songs waiting"
            !add && !status.control -> "Only the host controls playback"
            else -> null
        }
        if (denied != null) show(status.copy(message = denied))
        else room?.request(action)
    }

    private fun receive(event: JamUpdate, received: Long) {
        when (event) {
            is JamUpdate.Welcome -> {
                // A rejoin is a new member to the relay: this phone's earlier votes no longer count.
                show(status.copy(host = event.host == event.you, you = event.you, hostId = event.host,
                    members = event.members, control = event.control, queue = event.queue, reconnecting = false, message = null,
                    reactions = event.reactions, voted = emptyMap(), chat = event.chat, calls = event.calls,
                    onCall = if (yourCall) setOf(event.you) else emptySet(),
                    votes = event.votes.associate { it.videoId to JamTally(it.up.toInt(), it.down.toInt()) }))
                logMembers(event.members)
                roleChanged()
                // A rejoin is a new member: still on the call, say so again.
                if (yourCall && event.calls) room?.call(true)
                callsChanged()
            }
            is JamUpdate.Members -> {
                val wasHost = status.host
                show(status.copy(hostId = event.host, members = event.members, host = event.host == status.you,
                    onCall = status.onCall.filterTo(HashSet()) { id -> id == status.you || event.members.any { it.id == id } }))
                logMembers(event.members)
                if (wasHost != status.host) roleChanged()
                callsChanged()
            }
            is JamUpdate.Permissions -> show(status.copy(control = event.control, queue = event.queue))
            is JamUpdate.Reaction -> if (event.emoji in JamControls.emoji) reacted(event.name, event.emoji, you = false)
            is JamUpdate.Chat -> post(JamMessage(nextMessage++, event.name, you = false, at = System.currentTimeMillis(), text = event.text))
            is JamUpdate.Voice -> received(event.name, event.audio, event.durationMs.toLong())
            is JamUpdate.Call -> {
                show(status.copy(onCall = if (event.on) status.onCall + event.from else status.onCall - event.from,
                    message = if (event.on && !(status.host && music.settings.current.jamPausesForCalls)) "${event.name} is on a call" else status.message))
                callsChanged()
            }
            is JamUpdate.Votes -> {
                val v = event.votes
                val tally = JamTally(v.up.toInt(), v.down.toInt())
                show(status.copy(votes = if (tally.up + tally.down == 0) status.votes - v.videoId else status.votes + (v.videoId to tally)))
                status.logId?.let { log ->
                    scope.launch { quietly("Jam log") { music.plays.voted(JamVoteRow(log, v.videoId, tally.up, tally.down)) } }
                }
                skipVotedOff()
            }
            is JamUpdate.State -> if (status.guest) applyState(event, received)
            is JamUpdate.Tick -> if (status.guest) {
                last = event.playback
                stamp = received
                follow()
            }
            is JamUpdate.Request -> if (status.host) applyRequest(event)
            is JamUpdate.Notice -> show(status.copy(message = event.message))
            is JamUpdate.Closed -> leave(false, event.message)
            JamUpdate.Reconnecting -> {
                heartbeat?.cancel()
                show(status.copy(reconnecting = true))
            }
        }
    }

    /** Notes in the play log who came and who went since the last list of members. */
    private fun logMembers(members: List<JamMember>) {
        val log = status.logId ?: return
        val now = System.currentTimeMillis()
        val came = members.filter { it.id !in present }
        val went = present.keys - members.map { it.id }.toSet()
        went.forEach(present::remove)
        came.forEach { present[it.id] = it.name }
        if (came.isEmpty() && went.isEmpty()) return
        val you = status.you
        scope.launch {
            quietly("Jam log") {
                went.forEach { music.plays.memberLeft(log, it, now) }
                came.forEach { music.plays.memberJoined(JamMemberRow(jamId = log, memberId = it.id, name = it.name, you = it.id == you, joinedAt = now, leftAt = null)) }
            }
        }
    }

    private fun applyState(event: JamUpdate.State, received: Long) {
        val items = event.queue.tracks
        by = event.queue.by.toMutableMap()
        owner = event.queue.owner.toMutableMap()
        val index = event.queue.index.toLong().coerceAtMost(items.lastIndex.toLong()).toInt()
        last = event.playback
        stamp = received
        if (items.isEmpty()) { loadStarted = null; engine.clearMediaItems(); return }
        val ids = items.map { it.id }
        val same = engine.mediaItemCount == ids.size && ids.indices.all { engine.getMediaItemAt(it).videoId == ids[it] }
        if (!same) {
            // Keep the currently buffered source when guests add or reorder other songs.
            val current = engine.currentMediaItemIndex
            if (engine.currentMediaItem?.videoId == ids[index]) {
                engine.removeMediaItems(current + 1, engine.mediaItemCount)
                engine.removeMediaItems(0, current)
                engine.addMediaItems(0, items.take(index).map { it.asMediaItem() })
                engine.addMediaItems(items.drop(index + 1).map { it.asMediaItem() })
            } else engine.setMediaItems(items.map { it.asMediaItem() }, index, startPosition())
        } else if (engine.currentMediaItemIndex != index) engine.seekTo(index, startPosition())
        follow()
    }

    private fun roleChanged() {
        last = null
        loadStarted = null
        sentItems = null
        engine.pauseAtEnd(status.guest)
        heartbeat?.cancel()
        if (status.host) {
            queue.releaseHost()
            heartbeat = scope.launch {
                while (isActive) {
                    publish()
                    val elapsed = SystemClock.elapsedRealtime() - stamp
                    delay(if (last?.playing == true) (15_000 - elapsed).coerceIn(1000, 15_000) else 15_000)
                }
            }
        } else queue.followHost()
    }

    private fun target(): Long {
        val tick = last ?: return 0
        val age = if (tick.playing) SystemClock.elapsedRealtime() - stamp else 0
        return tick.positionMs.toLong().coerceIn(0, Long.MAX_VALUE - age) + age
    }

    private fun startPosition(): Long {
        // Start a new stream ahead by its estimated preparation time, as desktop does.
        loadStarted = if (last?.playing == true) SystemClock.elapsedRealtime() else null
        return target().coerceAtMost(Long.MAX_VALUE - loadAheadMs) + if (loadStarted != null) loadAheadMs else 0
    }

    private fun follow() {
        val tick = last ?: return
        if (!status.guest || status.reconnecting || tick.videoId.isEmpty()) return
        val position = target()
        if (engine.currentMediaItem?.videoId != tick.videoId) {
            val index = (0 until engine.mediaItemCount).firstOrNull { engine.getMediaItemAt(it).videoId == tick.videoId } ?: return
            engine.seekTo(index, startPosition())
        } else if (loadStarted == null && engine.playbackState != Player.STATE_BUFFERING && abs(engine.currentPosition - position) > 350) {
            engine.seekTo(position)
        }
        if (tick.playing && engine.playbackState == Player.STATE_IDLE) engine.prepare()
        engine.playWhenReady = tick.playing
    }

    override fun onEvents(player: Player, events: Player.Events) {
        // A song voted off while it waited in the queue goes when it comes up.
        if (status.host && events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) skipVotedOff()
        if (status.host && events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_TIMELINE_CHANGED,
                Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_POSITION_DISCONTINUITY)) publish(events.contains(Player.EVENT_POSITION_DISCONTINUITY))
        else if (status.guest && events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_READY) {
            loadStarted?.let {
                val took = (SystemClock.elapsedRealtime() - it).coerceIn(0, 8000)
                loadAheadMs = ((loadAheadMs + took) / 2).coerceAtLeast(200)
                loadStarted = null
            }
            follow()
        }
    }

    private fun publish(seek: Boolean = false) {
        if (!status.host || status.you.isEmpty() || status.reconnecting || engine.playbackState == Player.STATE_BUFFERING) return
        val index = engine.currentMediaItemIndex.coerceAtLeast(0)
        val start = (index - 20).coerceAtLeast(0)
        val items = (start until minOf(index + 100, engine.mediaItemCount)).map(engine::getMediaItemAt)
        val ids = items.map { it.mediaId }
        val tick = JamPlayback(engine.currentMediaItem?.videoId.orEmpty(), engine.currentPosition.coerceAtLeast(0).toULong(), engine.isPlaying)
        if (ids != sentItems || index - start != sentIndex || last?.playing != tick.playing) {
            sentItems = ids
            sentFrom = start
            sentIndex = index - start
            val tracks = items.map { it.jamTrack() }
            val videos = tracks.mapTo(HashSet()) { it.id }
            room?.sendState(JamQueue(tracks, sentIndex.toUInt(), by.filterKeys { it in videos }, owner.filterKeys { it in videos }), tick)
        } else if (seek || abs(tick.positionMs.toLong() - target()) > 1500 ||
            (tick.playing && SystemClock.elapsedRealtime() - stamp >= 15_000)) room?.sendTick(tick)
        else return
        last = tick
        stamp = SystemClock.elapsedRealtime()
    }

    private fun applyRequest(event: JamUpdate.Request) {
        val action = event.action
        val track = when (action) {
            is JamAction.Add -> action.track
            is JamAction.Next -> action.track
            else -> null
        }
        if (track != null) {
            if (!status.queue || (track.explicit && music.settings.current.hideExplicit) || waiting(event.from) >= 5) return
            val empty = engine.mediaItemCount == 0
            var index = if (empty) 0 else engine.currentMediaItemIndex + 1
            if (action is JamAction.Add) while (index < engine.mediaItemCount && engine.getMediaItemAt(index).videoId in by) index++
            by[track.id] = event.name
            owner[track.id] = event.from
            engine.addMediaItem(index, track.asMediaItem())
            if (empty) { engine.prepare(); engine.play() }
        } else if (status.control) when (action) {
            JamAction.Toggle -> if (engine.playWhenReady && engine.playbackState != Player.STATE_ENDED) {
                engine.pause()
            } else if (engine.mediaItemCount > 0) {
                if (engine.playbackState == Player.STATE_ENDED) engine.seekToDefaultPosition()
                if (engine.playbackState == Player.STATE_IDLE) engine.prepare()
                engine.play()
            }
            JamAction.Skip -> if (engine.hasNextMediaItem()) {
                engine.seekToNextMediaItem()
                engine.play()
            }
            JamAction.Previous -> if (engine.currentPosition > 3_000) {
                engine.seekTo(0)
            } else if (engine.currentMediaItemIndex > 0) {
                engine.seekToDefaultPosition(engine.currentMediaItemIndex - 1)
                engine.play()
            }
            is JamAction.Seek -> engine.seekTo(action.ms.toLong().coerceAtLeast(0))
            is JamAction.Jump -> {
                val i = sentFrom + action.index.toLong()
                if (i in 0L until engine.mediaItemCount) { engine.seekToDefaultPosition(i.toInt()); engine.play() }
            }
            else -> Unit
        }
    }
}

/** Whether the player stops after each song, for a guest following the host. Media3 marks it unstable. */
@OptIn(UnstableApi::class)
private fun ExoPlayer.pauseAtEnd(on: Boolean) {
    pauseAtEndOfMediaItems = on
}
