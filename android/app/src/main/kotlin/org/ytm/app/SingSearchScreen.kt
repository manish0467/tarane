package org.ytm.app

import org.ytm.app.core.aiMessage
import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ytm.app.core.Dimens
import org.ytm.app.core.LoadState
import org.ytm.app.core.LoadingRow
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.TrackRow
import org.ytm.app.core.chromePadding
import org.ytm.app.core.load
import uniffi.ytm_ffi.AiSingHit
import uniffi.ytm_ffi.AiSingResult
import uniffi.ytm_ffi.AiStatus
import uniffi.ytm_ffi.aiSingText

private const val SAMPLE_RATE = 16_000
private const val SECONDS = 8

@Composable
internal fun SingSearchEntry(compact: Boolean = false, open: () -> Unit) {
    if (compact) {
        IconButton(onClick = open) { Icon(Icons.Filled.GraphicEq, aiSingText("title")) }
    } else {
        TextButton(onClick = open, modifier = Modifier.padding(horizontal = Dimens.gutter)) {
            Icon(Icons.Filled.GraphicEq, null, Modifier.padding(end = 8.dp))
            Text(aiSingText("title"))
        }
    }
}

/** The recorder and its job, so leaving the screen or cancelling always stops and frees the microphone. */
private class ClipRecorder {
    var job: Job? = null
    var record: AudioRecord? = null

    fun cancel() {
        job?.cancel()
        job = null
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
    }
}

/** Reads up to [SECONDS] of 16 kHz mono PCM. Cancelling the coroutine stops the microphone. */
private suspend fun recordClip(holder: ClipRecorder): ByteArray? = withContext(Dispatchers.IO) {
    val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    if (minimum <= 0) return@withContext null
    val record = AudioRecord(
        MediaRecorder.AudioSource.MIC, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        maxOf(minimum, SAMPLE_RATE),
    )
    holder.record = record
    if (record.state != AudioRecord.STATE_INITIALIZED) {
        record.release()
        holder.record = null
        return@withContext null
    }
    val total = SAMPLE_RATE * 2 * SECONDS
    val out = ByteArrayOutputStream(total)
    val buffer = ByteArray(4096)
    try {
        record.startRecording()
        while (isActive && out.size() < total) {
            val read = record.read(buffer, 0, minOf(buffer.size, total - out.size()))
            if (read <= 0) break
            out.write(buffer, 0, read)
        }
    } finally {
        runCatching { record.stop() }
        record.release()
        holder.record = null
    }
    if (isActive) out.toByteArray() else null
}

@Composable
internal fun SingSearchScreen(music: MusicRepository, model: PlayerModel, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val glass = LocalGlass.current
    val preferences by music.settings.values.collectAsStateWithLifecycle()
    val holder = remember { ClipRecorder() }
    DisposableEffect(Unit) { onDispose { holder.cancel() } }

    var hasPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    var recording by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var transcript by remember { mutableStateOf<String?>(null) }
    var hits by remember { mutableStateOf(emptyList<AiSingHit>()) }
    var started by remember { mutableStateOf(preferences?.aiSingNotice == true) }
    var request by remember { mutableStateOf<Job?>(null) }
    androidx.compose.runtime.LaunchedEffect(preferences?.aiSingNotice) {
        if (preferences?.aiSingNotice == true) started = true
    }

    fun transcribe(pcm: ByteArray) {
        if (busy) return
        busy = true
        message = null
        hits = emptyList()
        transcript = null
        request = scope.launch {
            try {
                when (val result = load { music.client().aiSingSearch(pcm, SAMPLE_RATE.toUInt()) }) {
                    is LoadState.Ready -> when (val answer = result.value) {
                        is AiSingResult.Songs -> {
                            transcript = answer.transcript
                            hits = answer.hits
                            if (hits.isEmpty()) message = aiSingText("no-speech")
                        }
                        AiSingResult.NoSpeech -> message = aiSingText("no-speech")
                        is AiSingResult.Failed -> message =
                            if (answer.status == AiStatus.NoKey) aiSingText("needs-groq") else answer.status.aiMessage()
                    }
                    is LoadState.Failed -> message = result.message
                    LoadState.Loading -> Unit
                }
            } finally {
                busy = false
            }
        }
    }

    fun begin() {
        holder.cancel()
        message = null
        transcript = null
        hits = emptyList()
        recording = true
        holder.job = scope.launch {
            val pcm = try {
                recordClip(holder)
            } catch (_: kotlinx.coroutines.CancellationException) {
                null
            } finally {
                recording = false
            }
            if (pcm != null && pcm.isNotEmpty()) transcribe(pcm)
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
        if (granted) begin() else message = aiSingText("permission")
    }

    fun start() {
        if (recording || busy) return
        if (hasPermission) begin() else permission.launch(Manifest.permission.RECORD_AUDIO)
    }

    fun stop() {
        holder.cancel()
        recording = false
    }

    LazyColumn(contentPadding = chromePadding()) {
        item {
            ScreenHeading(aiSingText("title")) {
                IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            }
            Column(Modifier.padding(horizontal = Dimens.gutter), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(aiSingText("hint"), style = MaterialTheme.typography.bodyMedium, color = glass.inkDim)
                if (!started) {
                    Text(aiSingText("notice"), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = {
                        started = true
                        scope.launch { music.settings.aiSingNoticeSeen() }
                        start()
                    }) { Text(aiSingText("notice-accept")) }
                    TextButton(onClick = close) { Text(aiSingText("cancel")) }
                } else {
                    when {
                        recording -> {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(aiSingText("recording"))
                            OutlinedButton(onClick = ::stop) { Text(aiSingText("stop")) }
                        }
                        busy -> LoadingRow()
                        else -> Button(onClick = ::start) { Text(aiSingText("record")) }
                    }
                    if (!recording && !busy && (hits.isNotEmpty() || message != null || transcript != null)) {
                        TextButton(onClick = ::start) { Text(aiSingText("retry")) }
                    }
                    if (recording || busy) TextButton(onClick = {
                        stop()
                        request?.cancel()
                        request = null
                        busy = false
                    }) { Text(aiSingText("cancel")) }
                    transcript?.let { Text("${aiSingText("heard")}: $it", style = MaterialTheme.typography.bodyMedium) }
                }
            }
            message?.let { MessageRow(it) }
            if (hits.isNotEmpty()) Text(aiSingText("found"), Modifier.padding(start = Dimens.gutter, top = 8.dp),
                style = MaterialTheme.typography.titleSmall)
        }
        val tracks = hits.map { it.track }
        items(hits.size, key = { hits[it].track.id }) { index ->
            Column {
                TrackRow(tracks, index)
                hits[index].line?.let {
                    Text(it, Modifier.padding(start = Dimens.gutter + Dimens.rowArt + Dimens.gap, end = Dimens.gutter, bottom = 6.dp),
                        style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                }
            }
        }
    }
}
