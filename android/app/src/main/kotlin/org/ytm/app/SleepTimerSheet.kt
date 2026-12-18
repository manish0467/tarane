package org.ytm.app

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.ytm.app.core.Dimens
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassChip
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LocalGlass
import java.util.Locale

@Composable
internal fun sleepTimerLabel(until: Long, songs: Int, fading: Boolean): String {
    if (songs > 0) return when {
        fading -> "Fading out"
        songs == 1 -> "End of this song"
        else -> "$songs songs left"
    }
    var seconds by remember(until) { mutableLongStateOf(secondsUntil(until)) }
    LaunchedEffect(until) {
        while (seconds > 0) {
            delay(250)
            seconds = secondsUntil(until)
        }
    }
    return if (fading) "Fading · ${clockLabel(seconds)}" else clockLabel(seconds)
}

private fun secondsUntil(until: Long) = ((until - SystemClock.elapsedRealtime() + 999) / 1000).coerceAtLeast(0)

private fun clockLabel(seconds: Long): String = if (seconds >= 3600) {
    String.format(Locale.getDefault(), "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
} else {
    String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SleepTimerSheet(
    until: Long?,
    durationMinutes: Int?,
    remainingSongs: Int,
    fading: Boolean,
    lastMinutes: Int?,
    close: () -> Unit,
    setMinutes: (Int?) -> Unit,
    setSongs: (Int) -> Unit,
    extend: () -> Unit,
) {
    val glass = LocalGlass.current
    var custom by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    var songs by rememberSaveable { mutableIntStateOf(remainingSongs.coerceAtLeast(1)) }
    fun choose(minutes: Int?) { setMinutes(minutes); close() }
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = glass.page,
        contentColor = glass.ink,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding()
            .padding(start = Dimens.gutter, end = Dimens.gutter, bottom = Dimens.gap),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Sleep timer", style = MaterialTheme.typography.headlineSmall)
            if (until != null) {
                Text(sleepTimerLabel(until, remainingSongs, fading), color = glass.glow,
                    style = MaterialTheme.typography.titleMedium)
            }
            listOf(listOf(5, 10, 15), listOf(30, 45, 60)).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { minutes ->
                        GlassChip("$minutes min", selected = minutes == durationMinutes, modifier = Modifier.weight(1f), fillWidth = true) { choose(minutes) }
                    }
                }
            }
            lastMinutes?.let { minutes ->
                GlassButton("Last timer · $minutes min", modifier = Modifier.fillMaxWidth()) { choose(minutes) }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton(if (songs == 1) "End of this song" else "After $songs songs", modifier = Modifier.weight(1f)) {
                    setSongs(songs)
                    close()
                }
                GlassIconButton(Icons.Filled.Remove, "Fewer songs", enabled = songs > 1) { songs-- }
                GlassIconButton(Icons.Filled.Add, "More songs", enabled = songs < 99) { songs++ }
            }
            if (custom) {
                val minutes = input.toIntOrNull()?.takeIf { it in 1..1440 }
                OutlinedTextField(input, { input = it.filter { char -> char in '0'..'9' }.take(4) },
                    label = { Text("Minutes") }, supportingText = { Text("1–1440 minutes") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth())
                GlowButton("Set timer", Icons.Filled.Bedtime, Modifier.fillMaxWidth(), enabled = minutes != null) {
                    minutes?.let { choose(it) }
                }
            } else {
                GlassButton("Custom time", modifier = Modifier.fillMaxWidth()) { custom = true }
            }
            if (until != null) {
                GlassButton("10 more minutes", modifier = Modifier.fillMaxWidth()) { extend(); close() }
                TextButton(onClick = { choose(null) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Cancel timer", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
