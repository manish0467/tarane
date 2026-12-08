package org.ytm.app

import org.ytm.app.core.GlassIconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import android.Manifest
import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.*
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.SongActions
import org.ytm.app.core.readableMessage
import uniffi.ytm_ffi.Recognition
import uniffi.ytm_ffi.YtmException

@Composable
internal fun RecognizeScreen(music: MusicRepository, songs: SongActions, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var capture by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("Use your microphone to identify music playing nearby.") }
    var progress by remember { mutableFloatStateOf(0f) }
    var answer by remember { mutableStateOf<Recognition?>(null) }
    LifecycleStartEffect(Unit) {
        onStopOrDispose { capture?.cancel() }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (!allowed) {
            status = "Microphone access is needed to recognize nearby music. You can allow it in Android Settings."
        } else {
            capture = scope.launch {
                answer = null
                progress = 0f
                status = "Listening…"
                try {
                    val (rate, pcm) = recordPcm { progress = it }
                    status = "Identifying…"
                    answer = identifyRetrying({ music.client().recognize(rate.toUInt(), pcm.asList()) }) { status = it }
                    status = if (answer == null) "No match found." else ""
                } catch (e: CancellationException) {
                    status = "Listening stopped."
                    throw e
                } catch (_: YtmException.RateLimited) {
                    status = "Shazam is busy on this network right now. Try again in a minute, or on Wi-Fi."
                } catch (e: Exception) {
                    status = e.readableMessage()
                } finally {
                    capture = null
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", Modifier.padding(start = 12.dp, top = 4.dp), onClick = close)
        Text("Recognize song", style = MaterialTheme.typography.headlineSmall)
        if (status.isNotEmpty()) Text(status)
        if (capture != null) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            TextButton({ capture?.cancel() }) { Text("Cancel") }
        } else {
            Button({ permission.launch(Manifest.permission.RECORD_AUDIO) }) { Text("Listen") }
        }
        answer?.let { match ->
            Text(match.title, style = MaterialTheme.typography.titleLarge)
            Text(match.artist)
            val song = match.song
            if (song == null) Text("No confident YouTube Music match.")
            else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ songs.play(listOf(song), 0) }) { Text("Play") }
                TextButton({ songs.enqueue(song, false) }) { Text("Add to queue") }
            }
        }
    }
}

/** How long to wait before each new try when Shazam says too many requests. */
internal val RECOGNIZE_RETRY_SECONDS = listOf(5, 10)

/**
 * Asks Shazam, and when it says too many requests (as it does for a busy mobile network's
 * shared address), asks again with the same recording after a short wait, counting down in
 * [status]. Throws [YtmException.RateLimited] if it still says so after the last try.
 */
internal suspend fun <T> identifyRetrying(
    identify: suspend () -> T,
    waits: List<Int> = RECOGNIZE_RETRY_SECONDS,
    sleep: suspend (Long) -> Unit = { delay(it) },
    status: (String) -> Unit,
): T {
    for (seconds in waits) {
        try {
            return identify()
        } catch (_: YtmException.RateLimited) {
            for (left in seconds downTo 1) {
                status("Shazam is busy. Trying again in $left s…")
                sleep(1_000)
            }
            status("Identifying…")
        }
    }
    return identify()
}

@SuppressLint("MissingPermission")
private suspend fun recordPcm(progress: (Float) -> Unit): Pair<Int, ShortArray> = withContext(Dispatchers.IO) {
    val input = AudioFormat.CHANNEL_IN_MONO
    val encoding = AudioFormat.ENCODING_PCM_16BIT
    val (rate, recorder) = sequenceOf(16_000, 48_000, 44_100).firstNotNullOfOrNull { rate ->
        val minimum = AudioRecord.getMinBufferSize(rate, input, encoding)
        if (minimum <= 0) return@firstNotNullOfOrNull null
        val candidate = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, rate, input, encoding, maxOf(minimum, rate / 5))
        } catch (_: IllegalArgumentException) { return@firstNotNullOfOrNull null }
        if (candidate.state == AudioRecord.STATE_INITIALIZED) rate to candidate
        else { candidate.release(); null }
    } ?: error("The microphone is unavailable.")
    try {
        recorder.startRecording()
        check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Could not start the microphone." }
        val samples = ShortArray(rate * 12)
        var written = 0
        withTimeoutOrNull(17_000) {
            while (written < samples.size) {
                ensureActive()
                val count = recorder.read(samples, written, minOf(rate / 10, samples.size - written), AudioRecord.READ_NON_BLOCKING)
                check(count >= 0) { "The microphone stopped recording." }
                written += count
                withContext(Dispatchers.Main) { progress(written.toFloat() / samples.size) }
                delay(25)
            }
            rate to samples
        } ?: error("The microphone timed out.")
    } finally {
        if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        recorder.release()
    }
}
