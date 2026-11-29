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
import kotlin.math.ln

/** Equalizer shapes, as gain in dB for a band's centre frequency. */
internal enum class EqPreset(val title: String, val gainDb: (Int) -> Float) {
    FLAT("Flat", { 0f }),
    BASS("Bass boost", { hz -> if (hz < 150) 6f else if (hz < 600) 2f else 0f }),
    VOCAL("Vocal", { hz -> if (hz in 600..4_000) 4f else if (hz < 150) -2f else 0f }),
    TREBLE("Treble", { hz -> if (hz > 6_000) 6f else if (hz > 2_500) 3f else 0f }),
    // A gentle "smile": lows and highs up, mids left alone, for listening quietly.
    LOUDNESS("Loudness", { hz -> val octave = ln(hz / 1_000f) / ln(2f); (octave * octave * 0.6f).coerceAtMost(6f) }),
}

internal enum class AudioControls { SPEED, EQUALIZER }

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
        title = { Text(if (controls == AudioControls.SPEED) "Speed and pitch" else "Equalizer") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val preferences = values
                if (preferences != null && controls == AudioControls.SPEED) {
                    AudioSlider("Speed", preferences.speed, 0.5f..2f, 14, "%.2f×") { save { model.settings.speed(it) } }
                    AudioSlider("Pitch", preferences.pitch, 0.5f..2f, 14, "%.2f×") { save { model.settings.pitch(it) } }
                } else if (preferences != null) {
                    if (bands.isEmpty()) Text("Equalizer unavailable for this audio session.")
                    else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Enabled", Modifier.weight(1f))
                            Switch(preferences.equalizer, { save { model.settings.equalizer(it) } },
                                modifier = Modifier.semantics { contentDescription = "Equalizer enabled" })
                        }
                        // One tap sets every band to a shape; the sliders stay free to adjust after.
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            EqPreset.entries.forEach { preset ->
                                GlassChip(preset.title, selected = false) {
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
                                AudioSlider("${band.frequencyHz} Hz",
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
