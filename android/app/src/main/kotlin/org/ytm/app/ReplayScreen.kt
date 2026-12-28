package org.ytm.app

import org.ytm.app.core.aiMessage
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import org.ytm.app.core.LoadState
import org.ytm.app.core.load
import uniffi.ytm_ffi.AiReplayKind
import uniffi.ytm_ffi.AiReplayTotals
import uniffi.ytm_ffi.AiTextResult
import uniffi.ytm_ffi.aiReplayText
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ytm.app.core.Artwork
import org.ytm.app.core.Dimens
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.LocalOpenTarget
import org.ytm.app.core.MessageRow
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.PillSegmentedControl
import org.ytm.app.core.PlayRow
import org.ytm.app.core.ScreenHeading
import org.ytm.app.core.SectionHeader
import org.ytm.app.core.Shapes
import org.ytm.app.core.chromePadding
import org.ytm.app.core.glassFill
import uniffi.ytm_ffi.Target
import java.util.Calendar

private enum class Period(val title: String, val days: Int) { WEEK("Week", 7), MONTH("Month", 30), YEAR("Year", 365), ALL("All time", 36_500) }

private data class TopSong(val play: PlayRow, val count: Int, val listenedMs: Long)
private data class TopArtist(val name: String, val id: String?, val cover: String?, val count: Int, val listenedMs: Long)

/** Replay: what you've listened to on this phone, from its play log (after BitChord's Replay page). */
@Composable
internal fun ReplayScreen(music: MusicRepository, model: PlayerModel, close: () -> Unit) {
    val glass = LocalGlass.current
    val openTarget = LocalOpenTarget.current
    var period by rememberSaveable { mutableIntStateOf(1) }
    val window = Period.entries[period]
    val since = remember(window) { System.currentTimeMillis() - window.days * 86_400_000L }
    val plays by remember(since) { music.plays.observeSince(since) }.collectAsStateWithLifecycle(initialValue = null)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by music.settings.values.collectAsStateWithLifecycle()
    var consent by remember { mutableStateOf<AiReplayKind?>(null) }
    var written by remember { mutableStateOf<String?>(null) }
    var writing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var wrappedOpen by remember { mutableStateOf(false) }

    fun write(kind: AiReplayKind) {
        if (writing) return
        val rows = plays.orEmpty()
        val byArtist = rows.groupBy { it.artist.ifBlank { "Unknown" } }
        val totals = AiReplayTotals(
            month = java.time.YearMonth.now().toString(),
            minutes = (rows.sumOf { it.listenedMs } / 60_000L).toULong(),
            plays = rows.size.toUInt(),
            songs = rows.map { it.videoId }.toSet().size.toUInt(),
            artists = byArtist.size.toUInt(),
            topArtists = byArtist.entries.sortedByDescending { entry -> entry.value.sumOf { it.listenedMs } }
                .take(15).map { it.key },
        )
        writing = true
        message = null
        scope.launch {
            try {
                when (val result = load { music.client().aiReplayWrite(totals, kind) }) {
                    is LoadState.Ready -> when (val answer = result.value) {
                        is AiTextResult.Text -> written = answer.text
                        is AiTextResult.Failed -> message = answer.status.aiMessage()
                    }
                    is LoadState.Failed -> message = result.message
                    LoadState.Loading -> Unit
                }
            } finally {
                writing = false
            }
        }
    }

    LazyColumn(contentPadding = chromePadding()) {
        item { GlassIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.padding(start = Dimens.gap, top = 4.dp), onClick = close) }
        item { ScreenHeading("Replay", "Your listening on this phone") }
        item {
            PillSegmentedControl(Period.entries.map { it.title }, period, Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter)) { period = it }
        }
        val list = plays ?: return@LazyColumn
        if (list.isEmpty()) {
            item { MessageRow("Nothing yet for this ${window.title.lowercase()}. A song counts once you've heard half of it or four minutes.") }
            return@LazyColumn
        }
        val minutes = list.sumOf { it.listenedMs } / 60_000
        val wrappedStats = WrappedStats.compute(window.title, list)
        val songs = list.groupBy { it.videoId }.map { (_, p) -> TopSong(p.first(), p.size, p.sumOf { it.listenedMs }) }
            .sortedWith(compareByDescending<TopSong> { it.count }.thenByDescending { it.listenedMs })
        val artists = list.groupBy { it.artist.ifBlank { "Unknown" } }.map { (name, p) ->
            TopArtist(name, p.firstNotNullOfOrNull { it.artistId }, p.firstNotNullOfOrNull { it.cover }, p.size, p.sumOf { it.listenedMs })
        }.sortedByDescending { it.listenedMs }
        item {
            Row(Modifier.padding(Dimens.gutter), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("$minutes", "minutes", Modifier.weight(1f))
                Stat("${list.size}", "plays", Modifier.weight(1f))
                Stat("${songs.size}", "songs", Modifier.weight(1f))
                Stat("${artists.size}", "artists", Modifier.weight(1f))
            }
        }
        item {
            Row(
                Modifier
                    .padding(horizontal = Dimens.gutter, vertical = 4.dp)
                    .fillMaxWidth()
                    .glassFill(Shapes.card)
                    .clickable { wrappedOpen = true }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                androidx.compose.material3.Icon(
                    Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = glass.glow,
                    modifier = Modifier.size(28.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        wrappedStats.personaTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = glass.ink,
                    )
                    Text(
                        wrappedStats.personaTagline + if (wrappedStats.streakDays > 1) " · ${wrappedStats.streakDays}-day streak" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.inkDim,
                    )
                }
                androidx.compose.material3.Icon(
                    Icons.Filled.Share,
                    contentDescription = "Share Wrapped card",
                    tint = glass.inkDim,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        if (window == Period.WEEK || window == Period.MONTH) item { DayBars(list) }
        if (settings?.aiReplay == true) item {
            Row(Modifier.padding(horizontal = Dimens.gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = !writing, onClick = { consent = AiReplayKind.MONTH }) { Text(aiReplayText("write")) }
                TextButton(enabled = !writing, onClick = { consent = AiReplayKind.CAPTION }) { Text(aiReplayText("caption")) }
            }
        }
        written?.let { text -> item {
            Column(Modifier.padding(horizontal = Dimens.gutter).fillMaxWidth().glassFill(Shapes.card).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text, style = MaterialTheme.typography.bodyMedium, color = glass.ink)
                TextButton(onClick = {
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_TEXT, text)
                    context.startActivity(android.content.Intent.createChooser(send, aiReplayText("share")))
                }) { Text(aiReplayText("share")) }
            }
        } }
        message?.let { item { MessageRow(it) } }
        item {
            Row(
                Modifier.padding(horizontal = Dimens.gutter, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlowButton("Play top songs", Icons.Filled.PlayArrow) { model.play(songs.take(50).map { it.play.track() }, 0) }
                org.ytm.app.core.GlassButton("Share Wrapped", Icons.Filled.Share) { wrappedOpen = true }
            }
        }
        item { SectionHeader("Top songs") }
        items(songs.take(20).withIndex().toList(), key = { "s-" + it.value.play.videoId }) { (i, song) ->
            Row(
                Modifier.fillMaxWidth().clickable { model.tap(songs.take(50).map { it.play.track() }, i) }
                    .padding(horizontal = Dimens.gutter, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
            ) {
                Text("${i + 1}", Modifier.width(24.dp), style = MaterialTheme.typography.titleSmall, color = if (i < 3) glass.glow else glass.inkFaint)
                Artwork(song.play.track().thumbs, Modifier.size(48.dp))
                Column(Modifier.weight(1f)) {
                    Text(song.play.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, color = glass.ink)
                    Text(song.play.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                }
                Text("${song.count}×", style = MaterialTheme.typography.labelLarge, color = glass.inkDim)
            }
        }
        item { SectionHeader("Top artists") }
        items(artists.take(10).withIndex().toList(), key = { "a-" + it.value.name }) { (i, artist) ->
            Row(
                Modifier.fillMaxWidth().then(if (artist.id != null) Modifier.clickable { openTarget(Target.Artist(artist.id)) } else Modifier)
                    .padding(horizontal = Dimens.gutter, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
            ) {
                Text("${i + 1}", Modifier.width(24.dp), style = MaterialTheme.typography.titleSmall, color = if (i < 3) glass.glow else glass.inkFaint)
                Artwork(listOfNotNull(artist.cover?.let { uniffi.ytm_ffi.Thumb(it, 0u, 0u) }), Modifier.size(48.dp), round = true)
                Column(Modifier.weight(1f)) {
                    Text(artist.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, color = glass.ink)
                    Text("${artist.listenedMs / 60_000} min · ${artist.count} plays", style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                }
            }
        }
    }

    if (wrappedOpen) {
        val currentList = plays.orEmpty()
        if (currentList.isNotEmpty()) {
            val stats = remember(currentList, window) { WrappedStats.compute(window.title, currentList) }
            WrappedStorySheet(stats = stats, onDismiss = { wrappedOpen = false })
        }
    }

    consent?.let { kind ->
        AlertDialog(
            onDismissRequest = { consent = null },
            title = { Text(aiReplayText(if (kind == AiReplayKind.MONTH) "write" else "caption")) },
            text = { Text(aiReplayText("consent") + "\n\n" + aiReplayText("disclosure")) },
            confirmButton = {
                TextButton(onClick = { consent = null; write(kind) }) { Text(aiReplayText("accept")) }
            },
            dismissButton = { TextButton(onClick = { consent = null }) { Text(aiReplayText("decline")) } },
        )
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier) {
    val glass = LocalGlass.current
    Column(modifier.glassFill(Shapes.card).padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineSmall, color = glass.ink, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = glass.inkDim)
    }
}

/** Minutes listened on each of the last seven days, as bars. */
@Composable
private fun DayBars(plays: List<PlayRow>) {
    val glass = LocalGlass.current
    val days = remember(plays) {
        val start = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
            .timeInMillis - 6 * 86_400_000L
        (0 until 7).map { d ->
            val from = start + d * 86_400_000L
            val minutes = plays.filter { it.playedAt in from until from + 86_400_000L }.sumOf { it.listenedMs } / 60_000f
            val label = Calendar.getInstance().apply { timeInMillis = from }.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.SHORT, java.util.Locale.getDefault()).orEmpty()
            label to minutes
        }
    }
    val most = days.maxOf { it.second }.coerceAtLeast(1f)
    Column(Modifier.padding(horizontal = Dimens.gutter).fillMaxWidth().glassFill(Shapes.card).padding(16.dp)) {
        Text("Last 7 days", style = MaterialTheme.typography.labelLarge, color = glass.inkDim)
        Row(Modifier.fillMaxWidth().height(110.dp).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom) {
            days.forEach { (label, minutes) ->
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                    Box(Modifier.fillMaxWidth().fillMaxHeight((minutes / most).coerceIn(0.03f, 0.82f))
                        .clip(RoundedCornerShape(6.dp)).background(glass.glow.copy(alpha = if (minutes > 0f) 0.9f else 0.2f)))
                    Text(label.take(2), style = MaterialTheme.typography.labelSmall, color = glass.inkFaint, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}
