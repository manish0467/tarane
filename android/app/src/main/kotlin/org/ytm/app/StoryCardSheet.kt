package org.ytm.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShortText
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.PillSegmentedControl
import org.ytm.app.core.Shapes
import uniffi.ytm_ffi.Lyrics

/** Untimed lyrics get this long a line on a card. */
private const val PLAIN_LINE_MS = 2500L

/** The lyrics as card lines, in order: the timed lines with their length, else the plain text's lines. */
internal fun Lyrics.storyLines(): List<StoryLine> {
    val timed = lines.sortedBy { it.startMs }
    if (timed.isNotEmpty()) return timed.mapIndexed { i, line ->
        val end = line.endMs?.toLong() ?: timed.getOrNull(i + 1)?.startMs?.toLong() ?: (line.startMs.toLong() + PLAIN_LINE_MS)
        StoryLine(line.text, (end - line.startMs.toLong()).coerceIn(600, 8000))
    }
    return plainText.orEmpty().lines().filter { it.isNotBlank() }.map { StoryLine(it.trim(), PLAIN_LINE_MS) }
}

/**
 * Making a lyric story card from [first] (an index into [Lyrics.storyLines]) and up to two
 * lines after it: a preview, how many lines, then share the video or just the words.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StoryCardSheet(song: MediaItem, lyrics: Lyrics, first: Int, close: () -> Unit) {
    val context = LocalContext.current
    val glass = LocalGlass.current
    val all = remember(lyrics) { lyrics.storyLines() }
    if (all.isEmpty()) { close(); return }
    val start = first.coerceIn(0, all.lastIndex)
    val most = minOf(3, all.size - start)
    var count by remember { mutableIntStateOf(minOf(2, most)) }
    val title = song.mediaMetadata.title?.toString().orEmpty()
    val artist = song.mediaMetadata.artist?.toString().orEmpty()
    val spec = remember(count) { StorySpec(title, artist, song.mediaMetadata.artworkUri, all.subList(start, start + count)) }
    var frame by remember { mutableStateOf<StoryCard.Frame?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(spec) {
        val prepared = StoryCard.prepare(context, spec)
        frame = prepared
        // The card as it looks once every line has been sung.
        preview = withContext(Dispatchers.Default) {
            Bitmap.createBitmap(StoryCard.WIDTH / 3, StoryCard.HEIGHT / 3, Bitmap.Config.ARGB_8888).also {
                val canvas = android.graphics.Canvas(it)
                canvas.scale(1f / 3, 1f / 3)
                prepared.draw(canvas, prepared.durationMs - 400)
            }
        }
    }
    val scope = rememberCoroutineScope()
    var making by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var failed by remember { mutableStateOf(false) }
    val words = spec.lines.joinToString("\n") { it.text }
    ModalBottomSheet(onDismissRequest = { making?.cancel(); close() }, containerColor = glass.page) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Lyric card", style = MaterialTheme.typography.titleLarge, color = glass.ink)
            val shown = preview
            if (shown != null) Image(shown.asImageBitmap(), "Preview of the card",
                Modifier.height(340.dp).aspectRatio(StoryCard.WIDTH / StoryCard.HEIGHT.toFloat()).clip(Shapes.card))
            else androidx.compose.foundation.layout.Box(Modifier.height(340.dp).aspectRatio(StoryCard.WIDTH / StoryCard.HEIGHT.toFloat())
                .clip(Shapes.card).then(Modifier.padding(0.dp)))
            if (most > 1) PillSegmentedControl((1..most).map { if (it == 1) "1 line" else "$it lines" }, count - 1,
                Modifier.fillMaxWidth()) { if (making == null) count = it + 1 }
            if (making != null) {
                Text("Making your video…", style = MaterialTheme.typography.bodyMedium, color = glass.inkDim)
                LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
            } else if (failed) {
                Text("This phone couldn't make the video. You can still share the words.", style = MaterialTheme.typography.bodyMedium, color = glass.inkDim)
            }
            Text("A silent video: in Instagram, add the song with the music sticker.", style = MaterialTheme.typography.bodySmall, color = glass.inkFaint)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                GlowButton("Video", Icons.Filled.Movie, enabled = frame != null && making == null) {
                    val ready = frame ?: return@GlowButton
                    failed = false
                    progress = 0f
                    making = scope.launch {
                        try {
                            val file = StoryCard.file(context)
                            StoryCard.render(ready, file) { progress = it }
                            shareVideo(context, file, shareText(words, title, artist, song.mediaId))
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { failed = true }
                        finally { making = null }
                    }
                }
                GlassButton("Image", Icons.Filled.Image, enabled = frame != null && making == null) {
                    val ready = frame ?: return@GlassButton
                    scope.launch {
                        val file = withContext(Dispatchers.Default) {
                            val full = Bitmap.createBitmap(StoryCard.WIDTH, StoryCard.HEIGHT, Bitmap.Config.ARGB_8888)
                            ready.draw(android.graphics.Canvas(full), ready.durationMs - 400)
                            val outDir = java.io.File(context.cacheDir, "cards").apply { mkdirs() }
                            val png = java.io.File(outDir, "tarane-lyric-card.png")
                            java.io.FileOutputStream(png).use { full.compress(Bitmap.CompressFormat.PNG, 95, it) }
                            full.recycle()
                            png
                        }
                        shareImage(context, file, shareText(words, title, artist, song.mediaId))
                    }
                }
                GlassButton("Words", Icons.AutoMirrored.Filled.ShortText) {
                    org.ytm.app.core.share(context, title, shareText(words, title, artist, song.mediaId))
                }
            }
        }
    }
}

private fun shareText(words: String, title: String, artist: String, mediaId: String) =
    "“$words”\n— $title · $artist\n${org.ytm.app.core.Links.song(mediaId.substringBefore('/'))}"

private fun shareImage(context: Context, file: java.io.File, text: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).setType("image/png")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_TEXT, text)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri("", uri)
    context.startActivity(Intent.createChooser(send, "Share lyric card").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun shareVideo(context: Context, file: java.io.File, text: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).setType("video/mp4")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_TEXT, text)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri("", uri)
    context.startActivity(Intent.createChooser(send, "Share lyric card").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
