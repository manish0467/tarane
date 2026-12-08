package org.ytm.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.Shapes
import org.ytm.app.core.glassFill
import org.ytm.app.core.rememberTick
import org.ytm.app.playback.JamControls
import org.ytm.app.playback.JamMessage
import org.ytm.app.playback.JamStatus
import java.io.File

/**
 * Jam voice notes on this phone: recording one while the talk button is held (the music
 * turned down meanwhile, so the mic hears you, not the song), and playing them one after
 * another, the music turned down while each plays. HE-AAC at 32 kbps mono (AAC where the
 * phone can't): 30 seconds is about 120 KB, inside the 150 KB the relay passes on. Every phone
 * plays AAC, so notes play in any Jam, whatever Tarane version the others have.
 */
internal object JamVoice {
    private const val MAX_MS = 30_000
    private const val MIN_MS = 600L
    /** What the relay passes on (MAX_VOICE_BYTES in ytm-core); the recorder stops there. */
    private const val MAX_BYTES = 150L * 1024

    /**
     * How notes are recorded, best first. HE-AAC keeps a voice's crisp top end at this bitrate;
     * a phone whose encoder refuses it gets plain AAC at a rate that bitrate carries well.
     */
    private val qualities = listOf(
        Triple(MediaRecorder.AudioEncoder.HE_AAC, 44_100, 32_000),
        Triple(MediaRecorder.AudioEncoder.AAC, 24_000, 32_000),
    )

    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var started = 0L
    private val recordingState = MutableStateFlow(false)
    val recording = recordingState.asStateFlow()

    private var player: MediaPlayer? = null
    private val waiting = ArrayDeque<JamMessage>()
    private val playingState = MutableStateFlow<Long?>(null)
    /** The voice note playing, by message id. */
    val playing = playingState.asStateFlow()

    fun start(context: Context): Boolean {
        if (recorder != null) return true
        stopPlaying()
        return qualities.any { (encoder, rate, bitrate) -> tryStart(context, encoder, rate, bitrate) }
    }

    private fun tryStart(context: Context, encoder: Int, rate: Int, bitrate: Int): Boolean {
        JamControls.recordingVoice(true)
        val out = File(context.cacheDir, "jam-voice/out-${SystemClock.elapsedRealtime()}.m4a").apply { parentFile?.mkdirs() }
        val made = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        return try {
            // The call mic: its echo cancelling keeps the Jam's music, still faintly playing, out of the note.
            made.setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            made.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            made.setAudioEncoder(encoder)
            made.setAudioSamplingRate(rate)
            made.setAudioChannels(1)
            made.setAudioEncodingBitRate(bitrate)
            made.setMaxDuration(MAX_MS)
            // An encoder running over its bitrate still ends inside what the relay takes.
            made.setMaxFileSize(MAX_BYTES - 4 * 1024)
            made.setOutputFile(out.path)
            // Held past 30 seconds (or the size): what's recorded goes.
            made.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED ||
                    what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) stop(send = true)
            }
            made.prepare()
            made.start()
            recorder = made
            file = out
            started = SystemClock.elapsedRealtime()
            recordingState.value = true
            JamControls.duck(true)
            true
        } catch (_: Exception) {
            made.release()
            out.delete()
            JamControls.recordingVoice(false)
            false
        }
    }

    /** Stops recording; sends it when [send] and it's long enough to be words. Returns whether it went. */
    fun stop(send: Boolean): Boolean {
        val made = recorder ?: return false
        val out = file
        val length = (SystemClock.elapsedRealtime() - started).coerceAtMost(MAX_MS.toLong())
        recorder = null
        file = null
        recordingState.value = false
        JamControls.recordingVoice(false)
        JamControls.duck(false)
        val finished = try { made.stop(); true } catch (_: RuntimeException) { false } finally { made.release() }
        if (!finished || !send || length < MIN_MS || out == null) { out?.delete(); return false }
        JamControls.voice(out, length)
        return true
    }

    /** Plays [message]'s voice note now, or after the one playing ([queue]). */
    fun play(message: JamMessage, queue: Boolean = false) {
        if (message.voice == null || recorder != null) return
        if (queue && player != null) { waiting.addLast(message); return }
        stopPlaying()
        startPlaying(message)
    }

    private fun startPlaying(message: JamMessage) {
        val made = MediaPlayer()
        try {
            made.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            made.setDataSource(message.voice!!.path)
            made.setOnCompletionListener { next() }
            made.setOnErrorListener { _, _, _ -> next(); true }
            made.prepare()
            made.start()
            player = made
            playingState.value = message.id
            JamControls.duck(true)
        } catch (_: Exception) {
            made.release()
            next()
        }
    }

    private fun next() {
        player?.release()
        player = null
        playingState.value = null
        val following = waiting.removeFirstOrNull()
        if (following != null) startPlaying(following) else JamControls.duck(false)
    }

    fun stopPlaying() {
        waiting.clear()
        player?.release()
        player = null
        if (playingState.value != null) JamControls.duck(false)
        playingState.value = null
    }
}

/** The room's chat in the Jam sheet: messages and voice notes, a box to type in, and a button to hold and talk. */
@Composable
internal fun JamChatPanel(room: JamStatus) {
    val glass = LocalGlass.current
    val context = LocalContext.current
    val messages by JamControls.messages.collectAsStateWithLifecycle()
    val playing by JamVoice.playing.collectAsStateWithLifecycle()
    val recording by JamVoice.recording.collectAsStateWithLifecycle()
    var draft by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    // Open, the chat is read; new messages scroll into view.
    LaunchedEffect(messages.size) {
        JamControls.markRead()
        if (messages.isNotEmpty()) list.animateScrollToItem(messages.lastIndex)
    }
    Column(Modifier.fillMaxWidth().glassFill(Shapes.card).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Chat", style = MaterialTheme.typography.titleMedium, color = glass.ink)
        if (messages.isEmpty()) Text("Say hi, or hold the mic to send a voice note.", style = MaterialTheme.typography.bodyMedium, color = glass.inkDim)
        else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp), state = list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(messages, key = { it.id }) { message -> Bubble(message, playing == message.id) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            fun send() { if (draft.isNotBlank()) { JamControls.chat(draft); draft = "" } }
            BasicTextField(
                draft, { draft = it.take(500) }, Modifier.weight(1f),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = glass.ink),
                cursorBrush = SolidColor(glass.glow),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                enabled = room.canChat,
                decorationBox = { field ->
                    Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).glassFill(CircleShape, strong = true).padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = Alignment.CenterStart) {
                        if (draft.isEmpty()) Text(if (recording) "Recording… let go to send" else "Message", style = MaterialTheme.typography.bodyLarge, color = glass.inkFaint)
                        field()
                    }
                },
            )
            if (draft.isNotBlank()) Box(
                Modifier.size(44.dp).clip(CircleShape).background(glass.glow).clickable(enabled = room.canChat) { send() }
                    .semantics { contentDescription = "Send" },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Filled.Send, null, tint = Color.White) }
            else TalkButton(room.canChat, recording) { granted ->
                if (!granted) Toast.makeText(context, "Tarane needs the microphone for voice notes", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

/** Hold to record a voice note; let go to send it, or slide off the button to cancel. */
@Composable
private fun TalkButton(enabled: Boolean, recording: Boolean, denied: (Boolean) -> Unit) {
    val glass = LocalGlass.current
    val context = LocalContext.current
    val tick = rememberTick()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (!granted) denied(false) }
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(if (recording) Color(0xFFE5484D) else glass.fillStrong)
            .semantics { contentDescription = "Hold to record a voice note" }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(onPress = {
                    if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        ask.launch(Manifest.permission.RECORD_AUDIO)
                        return@detectTapGestures
                    }
                    tick()
                    if (!JamVoice.start(context)) {
                        Toast.makeText(context, "Couldn't start recording", Toast.LENGTH_SHORT).show()
                        return@detectTapGestures
                    }
                    val released = tryAwaitRelease()
                    tick()
                    // Past 30 seconds it already went by itself.
                    if (JamVoice.recording.value && !JamVoice.stop(send = released) && released) {
                        Toast.makeText(context, "Hold the mic while you talk", Toast.LENGTH_SHORT).show()
                    }
                })
            },
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Filled.Mic, null, tint = if (recording) Color.White else glass.ink) }
}

@Composable
private fun Bubble(message: JamMessage, playing: Boolean) {
    val glass = LocalGlass.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (message.you) Alignment.End else Alignment.Start) {
        if (!message.you) Text(message.name, style = MaterialTheme.typography.labelSmall, color = glass.inkDim, modifier = Modifier.padding(start = 10.dp, bottom = 2.dp))
        val shape = RoundedCornerShape(16.dp)
        val tint = if (message.you) glass.glow.copy(alpha = 0.35f) else glass.fillStrong
        if (message.voice != null) Row(
            Modifier.clip(shape).background(tint).clickable { if (playing) JamVoice.stopPlaying() else JamVoice.play(message) }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(if (playing) Icons.Filled.Stop else Icons.Filled.PlayArrow, if (playing) "Stop" else "Play voice note", Modifier.size(20.dp), tint = glass.ink)
            Text("Voice note · ${(message.durationMs + 500) / 1000}s", style = MaterialTheme.typography.bodyMedium, color = glass.ink)
        } else Text(message.text.orEmpty(), Modifier.widthIn(max = 280.dp).clip(shape).background(tint).padding(horizontal = 12.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodyMedium, color = glass.ink)
    }
}

/**
 * Others' messages as they arrive, as a bubble at the top of the screen for a few seconds
 * (tap it to open the chat), and their voice notes played as they come while the app is
 * on screen, one after another, the music turned down meanwhile.
 */
@Composable
internal fun JamChatBubbles(openJam: () -> Unit, modifier: Modifier = Modifier) {
    val glass = LocalGlass.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var shown by remember { mutableStateOf<JamMessage?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        JamControls.incoming.collect { message ->
            shown = message
            if (message.voice != null && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) JamVoice.play(message, queue = true)
            scope.launch {
                delay(4_000)
                if (shown?.id == message.id) shown = null
            }
        }
    }
    DisposableEffect(Unit) { onDispose { JamVoice.stopPlaying() } }
    Box(modifier.statusBarsPadding().padding(top = 8.dp), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(shown != null, enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
            val message = shown ?: return@AnimatedVisibility
            Row(
                Modifier.padding(horizontal = 24.dp).clip(CircleShape).background(glass.raised).clickable { shown = null; openJam() }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Initials(message.name, 28.dp)
                Text(
                    message.name + ": " + (message.text ?: "🎙 Voice note · ${(message.durationMs + 500) / 1000}s"),
                    style = MaterialTheme.typography.bodyMedium, color = glass.ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
