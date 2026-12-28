package org.ytm.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassChip
import org.ytm.app.core.GlowButton
import org.ytm.app.core.PlayRow
import org.ytm.app.core.Shapes
import org.ytm.app.core.TaraneSheet
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar

internal enum class WrappedTheme(
    val label: String,
    val bgTop: Int,
    val bgBottom: Int,
    val glowPrimary: Int,
    val glowSecondary: Int,
    val accent: Int,
) {
    MIDNIGHT_GLASS(
        "Midnight Glass",
        0xFF100A18.toInt(),
        0xFF06060B.toInt(),
        0xFFFA2D48.toInt(),
        0xFF7B42F6.toInt(),
        0xFFFF4F6D.toInt(),
    ),
    AURORA_GLOW(
        "Aurora Glow",
        0xFF081B24.toInt(),
        0xFF050A12.toInt(),
        0xFF2ED3C6.toInt(),
        0xFF4F7DF9.toInt(),
        0xFF4BE3D5.toInt(),
    ),
    SUNSET_VINYL(
        "Sunset Vinyl",
        0xFF25110A.toInt(),
        0xFF0B0707.toInt(),
        0xFFF59E42.toInt(),
        0xFFE54D7C.toInt(),
        0xFFFFAE54.toInt(),
    ),
}

internal data class WrappedStats(
    val periodLabel: String,
    val minutes: Long,
    val plays: Int,
    val uniqueSongs: Int,
    val uniqueArtists: Int,
    val streakDays: Int,
    val peakHour: Int,
    val personaTitle: String,
    val personaTagline: String,
    val topSongs: List<Pair<String, String>>,
    val topArtists: List<Pair<String, Int>>,
) {
    companion object {
        fun compute(periodLabel: String, rows: List<PlayRow>): WrappedStats {
            val minutes = rows.sumOf { it.listenedMs } / 60_000L
            val bySong = rows.groupBy { it.videoId }.values
                .sortedWith(compareByDescending<List<PlayRow>> { it.size }.thenByDescending { g -> g.sumOf { it.listenedMs } })
            val byArtist = rows.groupBy { it.artist.ifBlank { "Unknown" } }.entries
                .sortedByDescending { e -> e.value.sumOf { it.listenedMs } }

            // Compute peak hour and longest consecutive day streak
            val hourCounts = IntArray(24)
            val activeDays = HashSet<Long>()
            val cal = Calendar.getInstance()
            for (r in rows) {
                cal.timeInMillis = r.playedAt
                hourCounts[cal.get(Calendar.HOUR_OF_DAY)]++
                activeDays += r.playedAt / 86_400_000L
            }
            val peakHour = hourCounts.indices.maxByOrNull { hourCounts[it] } ?: 20
            val sortedDays = activeDays.sorted()
            var bestStreak = if (sortedDays.isEmpty()) 0 else 1
            var curStreak = bestStreak
            for (i in 1 until sortedDays.size) {
                if (sortedDays[i] == sortedDays[i - 1] + 1L) {
                    curStreak++
                    if (curStreak > bestStreak) bestStreak = curStreak
                } else {
                    curStreak = 1
                }
            }

            val topShare = if (rows.isEmpty()) 0f else (bySong.firstOrNull()?.size ?: 0).toFloat() / rows.size
            val diversity = if (rows.isEmpty()) 0f else byArtist.size.toFloat() / rows.size
            val (personaTitle, personaTagline) = when {
                peakHour in 22..23 || peakHour in 0..4 -> "Midnight Dreamer" to "Your best playlists come alive after dark"
                peakHour in 5..10 -> "Morning Energizer" to "Starting every day with the right tempo"
                topShare >= 0.18f && rows.size >= 8 -> "Obsessed Looper" to "When a track hits, you live in it"
                diversity >= 0.65f && byArtist.size >= 10 -> "Deep-Cut Explorer" to "Always chasing a fresh artist and sound"
                bestStreak >= 5 -> "Daily Devotee" to "$bestStreak days straight without missing a beat"
                else -> "Golden Hour Listener" to "Effortless taste across moods and moments"
            }

            return WrappedStats(
                periodLabel = periodLabel,
                minutes = minutes,
                plays = rows.size,
                uniqueSongs = bySong.size,
                uniqueArtists = byArtist.size,
                streakDays = bestStreak,
                peakHour = peakHour,
                personaTitle = personaTitle,
                personaTagline = personaTagline,
                topSongs = bySong.take(5).map { group ->
                    val first = group.first()
                    first.title to first.artist
                },
                topArtists = byArtist.take(5).map { (name, list) -> name to list.size },
            )
        }
    }
}

internal object WrappedCardRenderer {
    const val WIDTH = 1080
    const val HEIGHT = 1920

    fun render(stats: WrappedStats, theme: WrappedTheme): Bitmap {
        val bmp = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        // Deep gradient background
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), theme.bgTop, theme.bgBottom, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), bgPaint)

        // Two ambient radial aura blooms
        drawAura(canvas, WIDTH * 0.18f, HEIGHT * 0.16f, WIDTH * 0.85f, (0x55 shl 24) or (theme.glowPrimary and 0x00FFFFFF))
        drawAura(canvas, WIDTH * 0.86f, HEIGHT * 0.78f, WIDTH * 0.90f, (0x4D shl 24) or (theme.glowSecondary and 0x00FFFFFF))

        val bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        val regular = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)

        // Top pill badge
        val pillRect = RectF(84f, 112f, 520f, 178f)
        drawGlassRect(canvas, pillRect, 33f, 0x26FFFFFF, 0x44FFFFFF)
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = theme.accent
            textSize = 28f
            typeface = bold
            letterSpacing = 0.12f
        }
        canvas.drawText("TARANE · ${stats.periodLabel.uppercase()}", 114f, 155f, badgePaint)

        // Hero Persona Heading
        val heroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 84f
            typeface = bold
        }
        canvas.drawText(stats.personaTitle, 84f, 296f, heroPaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCFFFFFF.toInt()
            textSize = 34f
            typeface = regular
        }
        canvas.drawText(stats.personaTagline, 84f, 354f, subPaint)

        // 2x2 Frosted Stat Cards
        val statItems = listOf(
            "${stats.minutes}" to "MINUTES LISTENED",
            "${stats.plays}" to "TRACKS PLAYED",
            "${stats.uniqueArtists}" to "ARTISTS",
            (if (stats.streakDays > 1) "${stats.streakDays}d" else "${stats.uniqueSongs}") to
                (if (stats.streakDays > 1) "DAY STREAK" else "UNIQUE SONGS"),
        )
        val cardW = 440f
        val cardH = 166f
        val gap = 32f
        val startX = 84f
        val startY = 420f
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 62f
            typeface = bold
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x99FFFFFF.toInt()
            textSize = 24f
            typeface = bold
            letterSpacing = 0.08f
        }
        statItems.forEachIndexed { idx, (value, label) ->
            val col = idx % 2
            val row = idx / 2
            val left = startX + col * (cardW + gap)
            val top = startY + row * (cardH + gap)
            drawGlassRect(canvas, RectF(left, top, left + cardW, top + cardH), 34f, 0x1EFFFFFF, 0x33FFFFFF)
            canvas.drawText(value, left + 34f, top + 88f, valuePaint)
            canvas.drawText(label, left + 34f, top + 134f, labelPaint)
        }

        // Top Songs Glass Card
        val songsTop = 824f
        val songsRect = RectF(84f, songsTop, WIDTH - 84f, songsTop + 470f)
        drawGlassRect(canvas, songsRect, 38f, 0x1AFFFFFF, 0x30FFFFFF)
        val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = theme.accent
            textSize = 28f
            typeface = bold
            letterSpacing = 0.1f
        }
        canvas.drawText("TOP TRACKS", 122f, songsTop + 62f, sectionPaint)

        val rankPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = theme.accent
            textSize = 36f
            typeface = bold
        }
        val rowTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 34f
            typeface = bold
        }
        val rowSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xAAFFFFFF.toInt()
            textSize = 26f
            typeface = regular
        }
        stats.topSongs.take(5).forEachIndexed { i, (title, artist) ->
            val y = songsTop + 128f + i * 74f
            canvas.drawText("${i + 1}", 122f, y, rankPaint)
            canvas.drawText(ellipsize(title, 28), 180f, y - 4f, rowTitlePaint)
            canvas.drawText(ellipsize(artist, 34), 180f, y + 26f, rowSubPaint)
        }

        // Top Artists Glass Card
        val artistsTop = 1326f
        val artistsRect = RectF(84f, artistsTop, WIDTH - 84f, artistsTop + 420f)
        drawGlassRect(canvas, artistsRect, 38f, 0x1AFFFFFF, 0x30FFFFFF)
        canvas.drawText("TOP ARTISTS", 122f, artistsTop + 62f, sectionPaint)
        stats.topArtists.take(5).forEachIndexed { i, (name, count) ->
            val y = artistsTop + 124f + i * 64f
            canvas.drawText("${i + 1}", 122f, y, rankPaint)
            canvas.drawText(ellipsize(name, 26), 180f, y, rowTitlePaint)
            val countText = "${count}×"
            val cw = rowSubPaint.measureText(countText)
            canvas.drawText(countText, WIDTH - 122f - cw, y, rowSubPaint)
        }

        // Clean subtle footer
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x99FFFFFF.toInt()
            textSize = 26f
            typeface = bold
            letterSpacing = 0.14f
        }
        val footer = "MADE WITH TARANE · ANYTIME WRAPPED"
        val fw = footerPaint.measureText(footer)
        canvas.drawText(footer, (WIDTH - fw) / 2f, HEIGHT - 84f, footerPaint)

        return bmp
    }

    fun shareCard(context: Context, bitmap: Bitmap, periodLabel: String) {
        val dir = File(context.cacheDir, "cards").apply { mkdirs() }
        val file = File(dir, "tarane-wrapped.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("image/png")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TEXT, "My Tarane $periodLabel Wrapped")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri("", uri)
        context.startActivity(Intent.createChooser(send, "Share Wrapped card").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun drawAura(canvas: Canvas, cx: Float, cy: Float, radius: Float, argb: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(cx, cy, radius, intArrayOf(argb, 0x00000000), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.drawCircle(cx, cy, radius, p)
    }

    private fun drawGlassRect(canvas: Canvas, rect: RectF, radius: Float, fillArgb: Int, borderArgb: Int) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillArgb }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
            color = borderArgb
        }
        canvas.drawRoundRect(rect, radius, radius, fill)
        canvas.drawRoundRect(rect, radius, radius, stroke)
    }

    private fun ellipsize(text: String, maxChars: Int): String =
        if (text.length <= maxChars) text else text.take(maxChars - 1).trimEnd() + "…"
}

@Composable
internal fun WrappedStorySheet(
    stats: WrappedStats,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var theme by remember { mutableStateOf(WrappedTheme.MIDNIGHT_GLASS) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(stats, theme) {
        preview = withContext(Dispatchers.Default) { WrappedCardRenderer.render(stats, theme) }
    }

    TaraneSheet(
        title = "Anytime Wrapped",
        subtitle = "${stats.personaTitle} · 9:16 card ready for Stories & Status",
        icon = Icons.Filled.AutoAwesome,
        onDismiss = onDismiss,
    ) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            WrappedTheme.entries.forEach { option ->
                GlassChip(option.label, selected = theme == option) { theme = option }
            }
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val bmp = preview
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Wrapped story card preview",
                    modifier = Modifier
                        .height(340.dp)
                        .aspectRatio(9f / 16f)
                        .clip(Shapes.card),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassButton("Close", modifier = Modifier.weight(1f), onClick = onDismiss)
            GlowButton(
                text = "Share card",
                icon = Icons.Filled.Share,
                enabled = preview != null,
                modifier = Modifier.weight(1.3f),
            ) {
                val bmp = preview ?: return@GlowButton
                scope.launch {
                    withContext(Dispatchers.IO) {
                        WrappedCardRenderer.shareCard(context, bmp, stats.periodLabel)
                    }
                }
            }
        }
    }
}
