package org.ytm.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassIconButton
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.ytm.app.core.ArtAccent
import org.ytm.app.core.JamRecap
import org.ytm.app.core.JamStats
import org.ytm.app.core.PlayLog
import org.ytm.app.core.listenTime
import org.ytm.app.playback.JamControls
import java.io.File
import kotlin.math.max

/**
 * A Jam's recap as a picture to share, story-sized: how long, how many songs and people, the
 * crowd favourite, who picked most, the reactions, what played and who was there.
 */
internal object JamRecapCard {
    private const val WIDTH = 1080
    private const val HEIGHT = 1920
    private const val MARGIN = 96f

    /** The recap of the Jam [jamId] from the play log, or null when it has none. */
    suspend fun recap(log: PlayLog, jamId: String): JamRecap? = withContext(Dispatchers.IO) {
        val summary = JamStats.summaries(
            log.observeJams().first(), log.observeJamMembers().first(), log.observeJamPlays().first(),
            System.currentTimeMillis(), JamControls.status.value.logId,
        ).firstOrNull { it.jam.id == jamId } ?: return@withContext null
        JamStats.recap(summary, log.observeJamReactions().first(), log.observeJamVotes().first())
    }

    /** Draws [recap]'s card and opens the share sheet with it. */
    suspend fun share(context: Context, recap: JamRecap) {
        val file = withContext(Dispatchers.Default) {
            val card = draw(context, recap)
            File(context.cacheDir, "cards/tarane-jam.png").also { file ->
                file.parentFile?.mkdirs()
                file.outputStream().use { card.compress(Bitmap.CompressFormat.PNG, 100, it) }
                card.recycle()
            }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val minutes = recap.summary.durationMs / 60_000
        val text = "Our Jam: ${recap.songs.size} ${if (recap.songs.size == 1) "song" else "songs"}, " +
            "${if (minutes > 0) "$minutes min" else "a few minutes"} together on Tarane"
        val send = Intent(Intent.ACTION_SEND).setType("image/png")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TEXT, text)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri("", uri)
        context.startActivity(Intent.createChooser(send, "Share Jam recap").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private suspend fun cover(context: Context, url: String?): Bitmap? {
        url ?: return null
        val request = ImageRequest.Builder(context).data(url).size(520).allowHardware(false)
            .transformations(org.ytm.app.core.SquareCrop).build()
        return (context.imageLoader.execute(request) as? SuccessResult)?.drawable?.toBitmap()
    }

    private suspend fun draw(context: Context, recap: JamRecap): Bitmap {
        val star = recap.favourite ?: recap.songs.firstOrNull()
        val art = cover(context, star?.cover)
        val font = { id: Int -> ResourcesCompat.getFont(context, id) ?: Typeface.DEFAULT }
        val bold = font(R.font.inter_extrabold)
        val semibold = font(R.font.inter_semibold)
        val medium = font(R.font.inter_medium)
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val width = WIDTH - 2 * MARGIN
        fun text(face: Typeface, size: Float, alpha: Int = 255) =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; textSize = size; color = Color.WHITE; this.alpha = alpha }
        fun line(s: String, x: Float, y: Float, p: TextPaint, room: Float = width) =
            canvas.drawText(TextUtils.ellipsize(s, p, room, TextUtils.TruncateAt.END).toString(), x, y, p)

        // The favourite's colours, as soft blobs, darkened toward the foot.
        canvas.drawColor(0xFF07050A.toInt())
        val mesh = art?.let { ArtAccent.mesh(it).toList() } ?: listOf(0xFF5A2752, 0xFFA8435C, 0xFF2B1745, 0xFFE2735A).map { it.toInt() }
        val anchors = listOf(0.2f to 0.1f, 0.85f to 0.32f, 0.15f to 0.7f, 0.8f to 0.95f)
        mesh.take(4).forEachIndexed { i, color ->
            val (x, y) = anchors[i]
            paint.shader = RadialGradient(WIDTH * x, HEIGHT * y, max(WIDTH, HEIGHT) * 0.6f,
                intArrayOf((color and 0x00FFFFFF) or (0xD9 shl 24), color and 0x00FFFFFF), null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), paint)
        }
        paint.shader = LinearGradient(0f, 0f, 0f, HEIGHT.toFloat(), intArrayOf(0x33000000, 0x77000000, 0xAA000000.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), paint)
        paint.shader = null

        var y = 190f
        line("JAM RECAP", MARGIN, y, text(semibold, 34f, 200).apply { letterSpacing = 0.2f })
        y += 100f
        val day = DateUtils.formatDateTime(context, recap.summary.jam.startedAt,
            DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL)
        line(day, MARGIN, y, text(bold, 84f).apply { letterSpacing = -0.02f })
        y += 62f
        line("Room ${recap.summary.jam.code} · ${if (recap.summary.jam.host) "you hosted" else "you joined"}", MARGIN, y, text(medium, 36f, 180))

        // Three tiles: how long, how many songs, how many people.
        y += 60f
        val gap = 24f
        val tile = (width - 2 * gap) / 3
        val minutes = recap.summary.durationMs / 60_000
        val tiles = listOf(
            (if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m") to "together",
            "${recap.songs.size}" to if (recap.songs.size == 1) "song" else "songs",
            "${recap.people.size}" to if (recap.people.size == 1) "person" else "people",
        )
        tiles.forEachIndexed { i, (value, label) ->
            val left = MARGIN + i * (tile + gap)
            paint.color = 0x26FFFFFF
            canvas.drawRoundRect(RectF(left, y, left + tile, y + 190f), 36f, 36f, paint)
            val big = text(bold, 68f)
            canvas.drawText(value, left + (tile - big.measureText(value)) / 2, y + 102f, big)
            val small = text(medium, 32f, 190)
            canvas.drawText(label, left + (tile - small.measureText(label)) / 2, y + 154f, small)
        }
        y += 190f + 90f

        // The crowd favourite (or the first song, when nobody reacted or voted), cover and all.
        if (star != null) {
            line(if (recap.favourite != null) "CROWD FAVOURITE" else "OPENED WITH", MARGIN, y, text(semibold, 30f, 190).apply { letterSpacing = 0.16f })
            y += 30f
            val side = 220f
            art?.let { bitmap ->
                paint.shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                    setLocalMatrix(Matrix().apply { setScale(side / bitmap.width, side / bitmap.height); postTranslate(MARGIN, y) })
                }
                canvas.drawRoundRect(RectF(MARGIN, y, MARGIN + side, y + side), 30f, 30f, paint)
                paint.shader = null
            }
            val x = MARGIN + (if (art != null) side + 40f else 0f)
            val room = WIDTH - MARGIN - x
            line(star.title, x, y + 78f, text(bold, 52f), room)
            line(star.artist, x, y + 134f, text(medium, 38f, 190), room)
            if (recap.favourite != null) line("♥ ${recap.favouriteLove}", x, y + 196f, text(semibold, 36f, 220), room)
            y += side + 80f
        }

        // Who picked most, and the reactions.
        recap.topPicker?.let { (name, count) ->
            line("TOP PICKER", MARGIN, y, text(semibold, 30f, 190).apply { letterSpacing = 0.16f })
            y += 62f
            line("$name · added $count ${if (count == 1) "song" else "songs"}", MARGIN, y, text(semibold, 44f))
            y += 80f
        }
        if (recap.reactions.isNotEmpty()) {
            val emoji = text(medium, 52f)
            val count = text(semibold, 40f, 220)
            var x = MARGIN
            for ((e, n) in recap.reactions.take(6)) {
                val label = "$n"
                val wide = emoji.measureText(e) + 10f + count.measureText(label)
                if (x + wide > WIDTH - MARGIN) break
                canvas.drawText(e, x, y + 20f, emoji)
                canvas.drawText(label, x + emoji.measureText(e) + 10f, y + 16f, count)
                x += wide + 44f
            }
            y += 100f
        }

        // What played, as many as fit above the foot.
        val foot = HEIGHT - 300f
        val songLine = text(semibold, 38f)
        val artistLine = text(medium, 38f, 160)
        if (recap.songs.isNotEmpty() && y + 120f < foot) {
            line("ON THE QUEUE", MARGIN, y, text(semibold, 30f, 190).apply { letterSpacing = 0.16f })
            y += 64f
            val distinct = recap.songs.distinctBy { it.videoId }
            val fit = ((foot - y) / 60f).toInt().coerceAtLeast(0)
            val shown = if (distinct.size > fit) distinct.take((fit - 1).coerceAtLeast(0)) else distinct
            shown.forEachIndexed { i, play ->
                val number = "${i + 1}  "
                canvas.drawText(number, MARGIN, y, artistLine)
                val x = MARGIN + artistLine.measureText("00  ")
                val title = TextUtils.ellipsize(play.title, songLine, (WIDTH - MARGIN - x) * 0.62f, TextUtils.TruncateAt.END).toString()
                canvas.drawText(title, x, y, songLine)
                val after = x + songLine.measureText(title)
                line(" · ${play.artist}", after, y, artistLine, WIDTH - MARGIN - after)
                y += 60f
            }
            if (shown.size < distinct.size) { line("and ${distinct.size - shown.size} more", MARGIN, y, artistLine); y += 60f }
        }

        // Who was there, and Tarane at the foot.
        if (recap.people.isNotEmpty()) line("With " + recap.people.joinToString(), MARGIN, HEIGHT - 250f, text(medium, 36f, 200))
        line("♪ Tarane · ${listenTime(recap.summary.durationMs)} of music together", MARGIN, HEIGHT - 160f, text(semibold, 36f, 230))
        return bitmap
    }
}

/** Makes the Jam [jamId]'s recap card and shares it; one at a time. */
@Composable
private fun rememberShareRecap(model: PlayerModel, jamId: String): Pair<Boolean, () -> Unit> {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var making by remember { mutableStateOf(false) }
    return making to {
        if (!making) {
            making = true
            scope.launch {
                try {
                    val recap = JamRecapCard.recap(model.plays, jamId)
                    if (recap == null || recap.songs.isEmpty()) Toast.makeText(context, "Nothing played in this Jam yet", Toast.LENGTH_SHORT).show()
                    else JamRecapCard.share(context, recap)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { Toast.makeText(context, "Couldn't make the recap", Toast.LENGTH_SHORT).show() }
                finally { making = false }
            }
        }
    }
}

/** A small share button for a Jam's recap card, as on each Jam in History. */
@Composable
internal fun ShareRecapButton(model: PlayerModel, jamId: String) {
    val (making, share) = rememberShareRecap(model, jamId)
    GlassIconButton(Icons.Filled.IosShare, "Share Jam recap", size = 36.dp, enabled = !making, onClick = share)
}

/** The full-width button, for the Jam that just ended. */
@Composable
internal fun ShareRecapWideButton(model: PlayerModel, jamId: String, modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier) {
    val (making, share) = rememberShareRecap(model, jamId)
    GlassButton(if (making) "Making your recap…" else "Share the recap", Icons.Filled.IosShare, modifier, enabled = !making, onClick = share)
}
