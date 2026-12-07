package org.ytm.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.ytm.app.core.LoadState
import org.ytm.app.core.load
import kotlin.math.roundToInt
import androidx.compose.foundation.horizontalScroll
import org.ytm.app.core.GlassChip
import androidx.compose.material3.MaterialTheme

/** The desktop app's equalizer presets, as gain in dB for each band (31 Hz to 16 kHz). */
internal enum class EqPreset(val title: String, private val gains: List<Float>) {
    FLAT("Flat", List(10) { 0f }),
    BASS("Bass boost", listOf(6f, 5f, 4f, 2f, 0.5f, 0f, 0f, 0f, 0f, 0f)),
    TREBLE("Treble boost", listOf(0f, 0f, 0f, 0f, 0f, 0.5f, 2f, 4f, 5f, 6f)),
    VOCAL("Vocal", listOf(-2f, -2f, -1f, 0f, 2f, 3f, 3f, 2f, 0f, -1f)),
    ROCK("Rock", listOf(4f, 3f, 2f, 0f, -1f, -1f, 1f, 2f, 3f, 4f)),
    POP("Pop", listOf(-1f, 1f, 2f, 3f, 2f, 0f, -1f, -1f, 1f, 1f)),
    ELECTRONIC("Electronic", listOf(5f, 4f, 1f, 0f, -2f, 0f, 1f, 2f, 4f, 5f)),
    ACOUSTIC("Acoustic", listOf(3f, 3f, 2f, 1f, 1f, 1f, 2f, 3f, 2f, 2f)),
    CLASSICAL("Classical", listOf(3f, 2f, 1f, 0f, 0f, 0f, -1f, 1f, 2f, 3f)),
    // Ears lose bass and treble first as it gets quieter: this puts them back.
    LATE_NIGHT("Late night", listOf(5f, 4f, 2f, 0f, 0f, 0f, 0f, 1f, 3f, 4f));

    fun gainDb(hz: Int): Float = BANDS.indexOf(hz).let { if (it < 0) 0f else gains[it] }

    /** Whether the sliders are this preset, in hundredths of a dB by band. */
    fun matches(levels: Map<Int, Int>): Boolean = BANDS.withIndex().all { (i, hz) -> (levels[hz] ?: 0) == (gains[i] * 100).roundToInt() }

    private companion object {
        val BANDS = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    }
}

internal enum class AudioControls { SPEED, EQUALIZER, KARAOKE }

@Composable
internal fun PlaybackControls(model: PlayerModel, controls: AudioControls, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val values by model.settings.values.collectAsStateWithLifecycle()
    val bands by model.equalizerBands.collectAsStateWithLifecycle()
    var error by remember { mutableStateOf<String?>(null) }

    fun save(change: suspend () -> Unit) {
        scope.launch {
            error = (load(change) as? LoadState.Failed)?.message
        }
    }

    AlertDialog(
        onDismissRequest = close,
        title = { Text(when (controls) { AudioControls.SPEED -> "Speed and pitch"; AudioControls.EQUALIZER -> "Equalizer"; AudioControls.KARAOKE -> "Karaoke" }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val preferences = values
                if (controls == AudioControls.KARAOKE) {
                    val level by org.ytm.app.playback.Karaoke.level.collectAsStateWithLifecycle()
                    Text("Turns the lead voice down so you can sing it yourself. Works best on studio recordings; " +
                        "live songs and some mixes keep more of the voice. Bass and drums stay.",
                        style = MaterialTheme.typography.bodyMedium)
                    AudioSlider("Voice taken out", level * 100f, 0f..100f, 9, "%.0f%%") { org.ytm.app.playback.Karaoke.set(it / 100f) }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Off" to 0f, "Half" to 0.5f, "Full" to 1f).forEach { (label, value) ->
                            GlassChip(label, selected = level == value) { org.ytm.app.playback.Karaoke.set(value) }
                        }
                    }
                } else if (preferences != null && controls == AudioControls.SPEED) {
                    AudioSlider("Speed", preferences.speed, 0.5f..2f, 14, "%.2f×") { save { model.settings.speed(it) } }
                    AudioSlider("Pitch", preferences.pitch, 0.5f..2f, 14, "%.2f×") { save { model.settings.pitch(it) } }
                } else if (preferences != null) {
                    if (bands.isEmpty()) Text("Equalizer unavailable.")
                    else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Enabled", Modifier.weight(1f))
                            Switch(preferences.equalizer, { save { model.settings.equalizer(it) } },
                                modifier = Modifier.semantics { contentDescription = "Equalizer enabled" })
                        }
                        // One tap sets every band to a shape; the sliders stay free to adjust after.
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            EqPreset.entries.forEach { preset ->
                                GlassChip(preset.title, selected = preferences.equalizer && preset.matches(preferences.bandLevels)) {
                                    save {
                                        if (!preferences.equalizer) model.settings.equalizer(true)
                                        bands.forEach { band ->
                                            val gain = (preset.gainDb(band.frequencyHz) * 100).roundToInt()
                                            model.settings.bandLevel(band.frequencyHz, gain.coerceIn(band.minLevel, band.maxLevel))
                                        }
                                    }
                                }
                            }
                        }
                        bands.forEach { band ->
                            key(band.frequencyHz) {
                                AudioSlider(if (band.frequencyHz >= 1000) "${band.frequencyHz / 1000} kHz" else "${band.frequencyHz} Hz",
                                    (preferences.bandLevels[band.frequencyHz] ?: 0) / 100f,
                                    band.minLevel / 100f..band.maxLevel / 100f, 0, "%+.1f dB",
                                    enabled = preferences.equalizer) { gain ->
                                    save { model.settings.bandLevel(band.frequencyHz, (gain * 100).roundToInt()) }
                                }
                            }
                        }
                    }
                }
                error?.let { Text(it) }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Done") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    format: String,
    enabled: Boolean = true,
    change: (Float) -> Unit,
) {
    var preview by remember(value, range) { mutableFloatStateOf(value.coerceIn(range)) }
    val slider = remember(range, steps) { SliderState(preview, steps, range) }
    SideEffect { slider.value = preview }
    Text("$label · ${format.format(preview)}")
    Slider(
        state = slider,
        onValueChange = { preview = it },
        onValueChangeFinished = { change(preview) },
        enabled = enabled,
        modifier = Modifier.semantics { contentDescription = label },
    )
}
