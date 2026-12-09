package org.ytm.app.playback

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.ytm.app.core.MusicRepository
import uniffi.ytm_ffi.AiDjResult
import uniffi.ytm_ffi.AiDjSong
import uniffi.ytm_ffi.AiStatus

/** How loud the music plays while the DJ speaks: 1 normally. */
object DjControls {
    private val ducked = MutableStateFlow(1f)
    val duck = ducked.asStateFlow()
    val volume: Float get() = ducked.value
    internal fun lower(on: Boolean) { ducked.value = if (on) 0.25f else 1f }
}

/**
 * Speaks short AI introductions between songs with the phone's own text-to-speech, lowering the
 * music while it talks. It asks for the next five at a time, binds each intro to its track id,
 * and stops asking once the provider says the quota is gone. It stays quiet in a Jam, and stops
 * when playback stops (a call, the sleep timer, or the queue ending).
 */
internal class DjVoice(
    context: Context,
    private val engine: Player,
    private val music: MusicRepository,
    private val scope: CoroutineScope,
) : Player.Listener {
    private var tts: TextToSpeech? = null
    private var ready = false
    private val intros = mutableMapOf<String, String>()
    private val pending = mutableSetOf<String>()
    private var generating = false
    private var exhausted = false
    private var sequence = 0L
    private var speaking: String? = null

    init {
        tts = TextToSpeech(context) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (!ready) return@TextToSpeech
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    scope.launch {
                        if (utteranceId != null && speaking == utteranceId) DjControls.lower(true)
                    }
                }
                override fun onDone(utteranceId: String?) { scope.launch { finish(utteranceId) } }
                @Deprecated("The old callback")
                override fun onError(utteranceId: String?) { scope.launch { finish(utteranceId) } }
                override fun onStop(utteranceId: String?, interrupted: Boolean) { scope.launch { finish(utteranceId) } }
            })
            maybeSpeak()
        }
        scope.launch {
            music.settings.values.filterNotNull().collect { preferences ->
                if (!preferences.aiDj) stopSpeaking() else maybeGenerate()
            }
        }
        // A Jam is shared and in sync: the DJ stays out of it.
        scope.launch { JamControls.status.collect { status -> if (status.code != null) stopSpeaking() } }
    }

    private val enabled get() = music.settings.current.aiDj

    private fun finish(utteranceId: String?) {
        if (speaking != null && speaking == utteranceId) {
            speaking = null
            DjControls.lower(false)
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (speaking != null) stopSpeaking()
        maybeSpeak()
        maybeGenerate()
    }

    override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
        // Queue edits: an intro for a song that left the queue is dropped.
        val present = (0 until engine.mediaItemCount).mapTo(HashSet()) { engine.getMediaItemAt(it).videoId }
        intros.keys.retainAll(present)
        maybeGenerate()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (!isPlaying) stopSpeaking()
    }

    private fun maybeSpeak() {
        if (!enabled || !ready || speaking != null || !engine.isPlaying) return
        if (JamControls.status.value.code != null) return
        if (engine.playbackState != Player.STATE_READY) return
        val id = engine.currentMediaItem?.videoId ?: return
        val text = intros.remove(id) ?: return
        val utterance = (++sequence).toString()
        speaking = utterance
        val engine = tts ?: return finish(utterance)
        val preferred = music.settings.current.djVoice
        val voice = engine.voices.orEmpty().firstOrNull { it.name == preferred && it.availableForDj() }
            ?: engine.defaultVoice
        if (voice != null && engine.voice != voice) engine.setVoice(voice)
        val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH,
            null, utterance)
        if (result != TextToSpeech.SUCCESS) finish(utterance)
    }

    private fun maybeGenerate() {
        if (!enabled || !ready || generating || exhausted) return
        if (JamControls.status.value.code != null) return
        val start = engine.currentMediaItemIndex.takeIf { it >= 0 } ?: return
        val end = minOf(start + 5, engine.mediaItemCount)
        if (end <= start) return
        val missing = (start until end).mapNotNull { index ->
            val item = engine.getMediaItemAt(index)
            val id = item.videoId
            if (id.isEmpty() || id in intros || id in pending) return@mapNotNull null
            AiDjSong(id, item.mediaMetadata.title?.toString().orEmpty(), item.mediaMetadata.artist?.toString().orEmpty())
        }.filter { it.title.isNotBlank() }
        if (missing.isEmpty()) return
        missing.forEach { pending += it.id }
        generating = true
        scope.launch {
            try {
                when (val result = music.client().aiDjIntros(missing)) {
                    is AiDjResult.Intros -> result.intros.forEach { intros[it.trackId] = it.text }
                    is AiDjResult.Failed -> if (result.status == AiStatus.NoKey || result.status is AiStatus.Limited) exhausted = true
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // The next transition tries again.
            } finally {
                generating = false
                missing.forEach { pending -= it.id }
                maybeSpeak()
            }
        }
    }

    private fun stopSpeaking() {
        speaking = null
        DjControls.lower(false)
        tts?.stop()
    }

    fun release() {
        stopSpeaking()
        tts?.shutdown()
        tts = null
    }
}

fun android.speech.tts.Voice.availableForDj(): Boolean =
    !isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features.orEmpty()
