package org.ytm.app

import android.content.Context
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
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.SystemClock
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ytm.app.core.ArtAccent
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** A lyric line on a story card, and how long it takes to sing. */
internal class StoryLine(val text: String, val durationMs: Long)

/** What a story card shows: a song and up to three lines of it. */
internal class StorySpec(val title: String, val artist: String, val artworkUri: Uri?, val lines: List<StoryLine>)

/**
 * Lyric story cards: a short, silent 1080×1920 video for Instagram or WhatsApp status. The
 * cover's colours drift behind the cover, the song's name, and the chosen lines lighting up
 * as they're sung, with Tarane's name at the foot. The song itself isn't in it: Instagram's
 * own music sticker adds it, licensed. Frames are drawn with a Canvas straight into the
 * phone's H.264 encoder, so there's nothing to bundle.
 */
internal object StoryCard {
    const val WIDTH = 1080
    const val HEIGHT = 1920
    private const val FPS = 30
    /** Before the first line starts and after the last has filled. */
    private const val INTRO_MS = 700L
    private const val OUTRO_MS = 1600L
    /** Lines sung slower or faster than this are fitted to it, so a card is 4–12 s long. */
    private const val MIN_LINE_MS = 1200L
    private const val MAX_LINES_MS = 9000L
    /** How much faster than real time frames are fed to the encoder (it's given exact times anyway). */
    private const val SPEED = 3

    /** Where the card is written; shared through the app's file provider. */
    fun file(context: Context) = File(context.cacheDir, "cards/tarane-lyrics.mp4")

    /** Loads what a card needs once (the cover and its colours, the fonts), to draw it at any moment. */
    suspend fun prepare(context: Context, spec: StorySpec): Frame = withContext(Dispatchers.Default) {
        val cover = spec.artworkUri?.let { uri ->
            val request = ImageRequest.Builder(context).data(uri).size(640).allowHardware(false)
                .transformations(org.ytm.app.core.SquareCrop).build()
            (context.imageLoader.execute(request) as? SuccessResult)?.drawable?.toBitmap()
        }
        val mesh = cover?.let { ArtAccent.mesh(it).toList() } ?: listOf(0xFF5A2752, 0xFFA8435C, 0xFF2B1745, 0xFFE2735A).map { it.toInt() }
        val font = { id: Int -> ResourcesCompat.getFont(context, id) ?: Typeface.DEFAULT }
        Frame(spec, cover, mesh, font(R.font.inter_extrabold), font(R.font.inter_semibold), font(R.font.inter_medium))
    }

    /**
     * Encodes [frame] as an MP4 at [file], reporting progress 0..1. Throws when the phone's
     * encoder fails; a cancelled coroutine stops it and leaves no file.
     */
    suspend fun render(frame: Frame, file: File, progress: (Float) -> Unit) = withContext(Dispatchers.Default) {
        file.parentFile?.mkdirs()
        file.delete()
        val total = frame.durationMs
        val frames = (total * FPS / 1000).toInt()
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 10_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        var muxer: MediaMuxer? = null
        var done = false
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            codec.start()
            val out = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = out
            val info = MediaCodec.BufferInfo()
            var track = -1
            var written = 0
            // Canvas frames can't carry their own times, so each encoded frame gets the next one.
            fun drain(end: Boolean) {
                while (true) {
                    val index = codec.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                    when {
                        index == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!end) return
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            track = out.addTrack(codec.outputFormat)
                            out.start()
                        }
                        index >= 0 -> {
                            val buffer = codec.getOutputBuffer(index)
                            val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                            if (buffer != null && info.size > 0 && !config && track >= 0) {
                                info.presentationTimeUs = written * 1_000_000L / FPS
                                buffer.position(info.offset).limit(info.offset + info.size)
                                out.writeSampleData(track, buffer, info)
                                written++
                            }
                            codec.releaseOutputBuffer(index, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                        }
                    }
                }
            }
            val start = SystemClock.elapsedRealtime()
            for (i in 0 until frames) {
                coroutineContext.ensureActive()
                val canvas = surface.lockHardwareCanvas()
                try { frame.draw(canvas, i * 1000L / FPS) } finally { surface.unlockCanvasAndPost(canvas) }
                drain(false)
                progress((i + 1f) / frames)
                // Paced a little, so the encoder's rate control sees evenly spaced frames.
                val due = start + (i + 1) * 1000L / FPS / SPEED
                delay((due - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            }
            codec.signalEndOfInputStream()
            drain(true)
            surface.release()
            done = true
        } finally {
            runCatching { codec.stop() }
            codec.release()
            runCatching { if (done) muxer?.stop() }
            runCatching { muxer?.release() }
            if (!done) file.delete()
        }
    }

    /** A card's look, drawn at any moment of it. */
    class Frame internal constructor(
        val spec: StorySpec,
        private val cover: Bitmap?,
        private val mesh: List<Int>,
        private val bold: Typeface,
        private val semibold: Typeface,
        private val medium: Typeface,
    ) {
        /** Each line's start and length in the card, its singing fitted between 1.2 s a line and 9 s in all. */
        private val timing: List<Pair<Long, Long>>
        val durationMs: Long

        init {
            val sung = spec.lines.map { it.durationMs.coerceAtLeast(MIN_LINE_MS) }
            val scale = min(1f, MAX_LINES_MS / sung.sum().coerceAtLeast(1).toFloat())
            var at = INTRO_MS
            timing = sung.map { length -> val fitted = (length * scale).toLong(); (at to fitted).also { at += fitted } }
            durationMs = at + OUTRO_MS
        }

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val lyric = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = bold; textSize = 78f; letterSpacing = -0.02f }
        private val margin = 96f
        private val layouts = spec.lines.map {
            StaticLayout.Builder.obtain(it.text, 0, it.text.length, lyric, (WIDTH - 2 * margin).toInt())
                .setLineSpacing(0f, 1.08f).setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).build()
        }
        private val coverShader = cover?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }

        fun draw(canvas: Canvas, ms: Long) {
            val t = ms / 1000f
            background(canvas, t)
            // The cover and the song, rising in over the first moment.
            val rise = ease(min(1f, ms / 500f))
            canvas.save()
            canvas.translate(0f, (1f - rise) * 40f)
            paint.alpha = (255 * rise).toInt()
            val side = 340f
            val left = margin
            val top = 260f
            coverShader?.let { shader ->
                val bitmap = cover!!
                shader.setLocalMatrix(Matrix().apply {
                    setScale(side / bitmap.width, side / bitmap.height)
                    postTranslate(left, top)
                })
                paint.shader = shader
                canvas.drawRoundRect(RectF(left, top, left + side, top + side), 34f, 34f, paint)
                paint.shader = null
            }
            val name = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = semibold; textSize = 46f; color = Color.WHITE; alpha = (255 * rise).toInt()
            }
            val by = TextPaint(name).apply { typeface = medium; textSize = 38f; alpha = (170 * rise).toInt() }
            val width = WIDTH - 2 * margin
            canvas.drawText(TextUtils.ellipsize(spec.title, name, width, TextUtils.TruncateAt.END).toString(), margin, top + side + 84f, name)
            canvas.drawText(TextUtils.ellipsize(spec.artist, by, width, TextUtils.TruncateAt.END).toString(), margin, top + side + 140f, by)
            canvas.restore()
            paint.alpha = 255

            // The lines, each filling in as it's sung, under the song.
            var y = top + side + 260f
            layouts.forEachIndexed { i, layout ->
                val (start, length) = timing[i]
                val shown = ease(((ms - start + 300) / 300f).coerceIn(0f, 1f))
                val sung = ((ms - start).toFloat() / length).coerceIn(0f, 1f)
                canvas.save()
                canvas.translate(margin, y + (1f - shown) * 24f)
                lyric.color = Color.WHITE
                lyric.alpha = (255 * 0.30f * (0.4f + 0.6f * shown)).toInt()
                layout.draw(canvas)
                fill(canvas, layout, sung)
                canvas.restore()
                y += layout.height + 44f
            }

            // Tarane's name at the foot.
            val foot = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = semibold; textSize = 40f; color = Color.WHITE; alpha = 230 }
            val link = TextPaint(foot).apply { typeface = medium; textSize = 30f; alpha = 150 }
            canvas.drawText("♪ Tarane", margin, HEIGHT - 190f, foot)
            canvas.drawText("tarane.gettarane.workers.dev", margin, HEIGHT - 140f, link)
        }

        /** The sung part of [layout] in full white, row by row up to [fraction] of its letters. */
        private fun fill(canvas: Canvas, layout: StaticLayout, fraction: Float) {
            if (fraction <= 0f) return
            val upTo = (layout.text.length * fraction).toInt()
            lyric.alpha = 255
            for (row in 0 until layout.lineCount) {
                val rowStart = layout.getLineStart(row)
                if (rowStart >= upTo) break
                val right = if (upTo >= layout.getLineEnd(row)) layout.getLineRight(row) else layout.getPrimaryHorizontal(upTo)
                canvas.save()
                canvas.clipRect(0f, layout.getLineTop(row).toFloat(), right, layout.getLineBottom(row).toFloat())
                layout.draw(canvas)
                canvas.restore()
            }
        }

        /** The cover's colours as four soft blobs wandering slowly, as Now Playing's backdrop does. */
        private fun background(canvas: Canvas, t: Float) {
            canvas.drawColor(0xFF07050A.toInt())
            val anchors = listOf(0.15f to 0.12f, 0.88f to 0.30f, 0.18f to 0.72f, 0.85f to 0.92f)
            val reach = max(WIDTH, HEIGHT) * 0.62f
            mesh.take(4).forEachIndexed { i, color ->
                val angle = t * 0.5f + i * (PI / 2).toFloat()
                val x = WIDTH * (anchors[i].first + 0.10f * cos(angle))
                val y = HEIGHT * (anchors[i].second + 0.06f * sin(angle))
                paint.shader = RadialGradient(x, y, reach, intArrayOf(withAlpha(color, 0.85f), withAlpha(color, 0f)), null, Shader.TileMode.CLAMP)
                canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), paint)
            }
            // Darker toward the words, so white reads on any cover.
            paint.shader = LinearGradient(0f, 0f, 0f, HEIGHT.toFloat(),
                intArrayOf(withAlpha(Color.BLACK, 0.15f), withAlpha(Color.BLACK, 0.40f), withAlpha(Color.BLACK, 0.62f)), null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), paint)
            paint.shader = null
        }
    }

    private fun withAlpha(color: Int, alpha: Float) = (color and 0x00FFFFFF) or ((alpha * 255).toInt().coerceIn(0, 255) shl 24)
    private fun ease(x: Float) = 1f - (1f - x) * (1f - x) * (1f - x)
}
