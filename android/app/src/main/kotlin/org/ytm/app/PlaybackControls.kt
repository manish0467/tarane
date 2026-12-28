package org.ytm.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.ytm.app.core.AudioEffectPreset
import org.ytm.app.core.AudioOutputProfile
import org.ytm.app.core.AutoEqLibrary
import org.ytm.app.core.EqShareCode
import org.ytm.app.core.GlassChip
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.GlassSlider
import org.ytm.app.core.GlassSwitchRow
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LoadState
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.StyledCard
import org.ytm.app.core.TaraneSheet
import org.ytm.app.core.load
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.material3.TextButton
import kotlin.math.roundToInt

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
    val glass = LocalGlass.current
    val values by model.settings.values.collectAsStateWithLifecycle()
    val bands by model.equalizerBands.collectAsStateWithLifecycle()
    val activeOutput by model.activeAudioOutput.collectAsStateWithLifecycle()
    var editingOutput by remember(activeOutput) { mutableStateOf(activeOutput) }
    var error by remember { mutableStateOf<String?>(null) }

    fun save(change: suspend () -> Unit) {
        scope.launch {
            error = (load(change) as? LoadState.Failed)?.message
        }
    }

    val sheetTitle = when (controls) {
        AudioControls.SPEED -> "Sound effects & speed"
        AudioControls.EQUALIZER -> "Equalizer"
        AudioControls.KARAOKE -> "Karaoke vocal reducer"
    }
    val sheetSubtitle = when (controls) {
        AudioControls.SPEED -> "Slowed + Reverb, Nightcore, pitch, tempo & bass boost"
        AudioControls.EQUALIZER -> "10-band studio EQ · ${activeOutput.label}"
        AudioControls.KARAOKE -> "Attenuate centered lead vocals in real time"
    }
    val sheetIcon = when (controls) {
        AudioControls.SPEED -> Icons.Filled.Tune
        AudioControls.EQUALIZER -> Icons.Filled.Equalizer
        AudioControls.KARAOKE -> Icons.Filled.Mic
    }

    TaraneSheet(
        title = sheetTitle,
        subtitle = sheetSubtitle,
        icon = sheetIcon,
        trailing = if (controls == AudioControls.SPEED) {
            {
                GlassIconButton(Icons.Filled.RestartAlt, "Reset effects", size = 38.dp) {
                    save { model.settings.applyAudioPreset(AudioEffectPreset.NORMAL) }
                }
            }
        } else null,
        onDismiss = close,
    ) {
        val preferences = values
        if (controls == AudioControls.KARAOKE) {
            val level by org.ytm.app.playback.Karaoke.level.collectAsStateWithLifecycle()
            StyledCard(Modifier.fillMaxWidth()) {
                Text(
                    "Turns the lead voice down so you can sing along. Works best on studio recordings while keeping bass and drums intact.",
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.inkDim,
                )
                GlassSlider(
                    label = "Vocal reduction",
                    value = level * 100f,
                    valueRange = 0f..100f,
                    steps = 9,
                    valueLabel = { "%.0f%%".format(it) },
                    onValueChangeLive = { org.ytm.app.playback.Karaoke.set(it / 100f) },
                    onValueChangeFinished = { org.ytm.app.playback.Karaoke.set(it / 100f) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Off" to 0f, "Half" to 0.5f, "Full" to 1f).forEach { (label, value) ->
                        GlassChip(label, selected = kotlin.math.abs(level - value) < 0.05f) {
                            org.ytm.app.playback.Karaoke.set(value)
                        }
                    }
                }
            }
        } else if (preferences != null && controls == AudioControls.SPEED) {
            val state by model.state.collectAsStateWithLifecycle()
            val playlistKey = state.current?.mediaMetadata?.extras?.getString("playlistKey")
            val trackId = state.current?.mediaId?.substringBefore('/')
            val hasSongOverride = trackId != null && trackId in preferences.songSpeeds
            val hasPlaylistOverride = playlistKey != null && playlistKey in preferences.playlistSpeeds
            val (curSpeed, curPitch) = preferences.effectiveSpeedPitch(playlistKey, trackId)

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Quick presets", style = MaterialTheme.typography.labelLarge, color = glass.inkDim)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AudioEffectPreset.entries.forEach { preset ->
                        val selected = kotlin.math.abs(curSpeed - preset.speed) < 0.03f &&
                            kotlin.math.abs(curPitch - preset.pitch) < 0.03f &&
                            kotlin.math.abs(preferences.reverbLevel - preset.reverb) < 0.05f &&
                            kotlin.math.abs(preferences.bassBoostLevel - preset.bassBoost) < 0.05f
                        GlassChip(preset.label, selected = selected) {
                            save {
                                model.settings.applyAudioPreset(preset)
                                if (hasPlaylistOverride && playlistKey != null) {
                                    model.settings.playlistSpeedPitch(playlistKey, preset.speed, preset.pitch)
                                }
                            }
                        }
                    }
                }
            }

            StyledCard(Modifier.fillMaxWidth()) {
                GlassSlider(
                    label = "Speed",
                    value = curSpeed,
                    valueRange = 0.5f..2f,
                    steps = 14,
                    valueLabel = { "%.2f×".format(it) },
                ) { value ->
                    save {
                        if (hasPlaylistOverride && playlistKey != null) {
                            model.settings.playlistSpeedPitch(playlistKey, value, curPitch)
                        } else {
                            model.settings.speed(value)
                        }
                    }
                }
                GlassSlider(
                    label = "Pitch",
                    value = curPitch,
                    valueRange = 0.5f..2f,
                    steps = 14,
                    valueLabel = { "%.2f×".format(it) },
                ) { value ->
                    save {
                        if (hasPlaylistOverride && playlistKey != null) {
                            model.settings.playlistSpeedPitch(playlistKey, curSpeed, value)
                        } else {
                            model.settings.pitch(value)
                        }
                    }
                }
                GlassSlider(
                    label = "Stereo reverb",
                    value = preferences.reverbLevel * 100f,
                    valueRange = 0f..100f,
                    steps = 19,
                    valueLabel = { "%.0f%%".format(it) },
                ) { value ->
                    save { model.settings.reverbLevel(value / 100f) }
                }
                GlassSlider(
                    label = "Warm bass boost",
                    value = preferences.bassBoostLevel * 100f,
                    valueRange = 0f..100f,
                    steps = 19,
                    valueLabel = { "%.0f%%".format(it) },
                ) { value ->
                    save { model.settings.bassBoostLevel(value / 100f) }
                }
                GlassSlider(
                    label = "Stereo width",
                    value = preferences.stereoWidth * 100f,
                    valueRange = 50f..180f,
                    steps = 12,
                    valueLabel = { "%.0f%%".format(it) },
                ) { value ->
                    save { model.settings.stereoWidth(value / 100f) }
                }
                GlassSlider(
                    label = "Headphone crossfeed",
                    value = preferences.crossfeed * 100f,
                    valueRange = 0f..100f,
                    steps = 19,
                    valueLabel = { "%.0f%%".format(it) },
                ) { value ->
                    save { model.settings.crossfeed(value / 100f) }
                }
            }

            StyledCard(Modifier.fillMaxWidth()) {
                GlassSwitchRow(
                    title = "Night mode",
                    subtitle = "Soft dynamic compressor for quiet late-night listening",
                    checked = preferences.nightMode,
                ) { save { model.settings.nightMode(it) } }
                GlassSwitchRow(
                    title = "8D spatial panning",
                    subtitle = "Slow circular stereo sweep (best with headphones)",
                    checked = preferences.spatial8d,
                ) { save { model.settings.spatial8d(it) } }
                GlassSwitchRow(
                    title = "Auto-skip silence",
                    subtitle = "Trim quiet gaps in podcasts & spoken audio",
                    checked = preferences.skipSilence,
                ) { save { model.settings.skipSilence(it) } }
                if (trackId != null) {
                    GlassSwitchRow(
                        title = "Remember for this song",
                        subtitle = if (hasSongOverride) "Using custom speed & pitch for this song" else "Override global speed & pitch for this track",
                        checked = hasSongOverride,
                    ) { on ->
                        save {
                            if (on) model.settings.songSpeedPitch(trackId, curSpeed, curPitch)
                            else model.settings.songSpeedPitch(trackId, null, null)
                        }
                    }
                }
                if (playlistKey != null) {
                    GlassSwitchRow(
                        title = "Remember for this playlist",
                        subtitle = if (hasPlaylistOverride) "Using custom speed & pitch here" else "Using global speed & pitch",
                        checked = hasPlaylistOverride,
                    ) { on ->
                        save {
                            if (on) model.settings.playlistSpeedPitch(playlistKey, curSpeed, curPitch)
                            else model.settings.playlistSpeedPitch(playlistKey, null, null)
                        }
                    }
                }
            }
        } else if (preferences != null) {
            if (bands.isEmpty()) {
                Text("Equalizer unavailable on this device.", color = glass.inkDim)
            } else {
                StyledCard(Modifier.fillMaxWidth()) {
                    GlassSwitchRow(
                        title = "Equalizer enabled",
                        checked = preferences.equalizer,
                    ) { save { model.settings.equalizer(it) } }
                    GlassSwitchRow(
                        title = "Separate curve per output",
                        subtitle = if (preferences.eqPerDevice) "Active route: ${activeOutput.label}"
                        else "Same curve for speaker, wired, and Bluetooth",
                        checked = preferences.eqPerDevice,
                    ) { enabled -> save { model.settings.eqPerDevice(enabled, activeOutput) } }
                }

                val targetProfile = if (preferences.eqPerDevice) editingOutput else null
                val shownLevels = if (targetProfile != null) preferences.deviceBandLevels[targetProfile].orEmpty() else preferences.bandLevels
                if (preferences.eqPerDevice) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AudioOutputProfile.entries.forEach { profile ->
                            val label = if (profile == activeOutput) "${profile.label} · Active" else profile.label
                            GlassChip(label, selected = editingOutput == profile) { editingOutput = profile }
                        }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EqPreset.entries.forEach { preset ->
                        GlassChip(preset.title, selected = preferences.equalizer && preset.matches(shownLevels)) {
                            save {
                                if (!preferences.equalizer) model.settings.equalizer(true)
                                bands.forEach { band ->
                                    val gain = (preset.gainDb(band.frequencyHz) * 100).roundToInt()
                                    model.settings.bandLevel(band.frequencyHz, gain.coerceIn(band.minLevel, band.maxLevel), targetProfile)
                                }
                            }
                        }
                    }
                }
                StyledCard(Modifier.fillMaxWidth()) {
                    bands.forEach { band ->
                        key(band.frequencyHz, targetProfile) {
                            GlassSlider(
                                label = if (band.frequencyHz >= 1000) "${band.frequencyHz / 1000} kHz" else "${band.frequencyHz} Hz",
                                value = (shownLevels[band.frequencyHz] ?: 0) / 100f,
                                valueRange = band.minLevel / 100f..band.maxLevel / 100f,
                                valueLabel = { "%+.1f dB".format(it) },
                                enabled = preferences.equalizer,
                            ) { gain ->
                                save { model.settings.bandLevel(band.frequencyHz, (gain * 100).roundToInt(), targetProfile) }
                            }
                        }
                    }
                }

                // AutoEq headphone / IEM profile picker (100% offline)
                var autoEqQuery by remember { mutableStateOf("") }
                val autoEqMatches = remember(autoEqQuery) { AutoEqLibrary.search(autoEqQuery).take(8) }
                StyledCard(Modifier.fillMaxWidth()) {
                    Text("Find your headphones (AutoEq)", style = MaterialTheme.typography.titleSmall, color = glass.ink)
                    OutlinedTextField(
                        value = autoEqQuery,
                        onValueChange = { autoEqQuery = it },
                        placeholder = { Text("Sony XM5, AirPods Pro 2, Chu II…") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        autoEqMatches.forEach { profile ->
                            GlassChip("${profile.brand} ${profile.name}", selected = false) {
                                save {
                                    if (!preferences.equalizer) model.settings.equalizer(true)
                                    bands.forEach { band ->
                                        val level = profile.gainHundredths(band.frequencyHz)
                                            .coerceIn(band.minLevel, band.maxLevel)
                                        model.settings.bandLevel(band.frequencyHz, level, targetProfile)
                                    }
                                }
                            }
                        }
                    }
                }

                // Shareable EQ code copy / import
                @Suppress("DEPRECATION")
                val clipboard = LocalClipboardManager.current
                var codeMessage by remember { mutableStateOf<String?>(null) }
                StyledCard(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = {
                            val code = EqShareCode.encode(shownLevels, targetProfile?.label)
                            clipboard.setText(AnnotatedString(code))
                            codeMessage = "EQ code copied to clipboard"
                        }) { Text("Copy EQ code") }
                        TextButton(onClick = {
                            val text = clipboard.getText()?.text.orEmpty()
                            val decoded = EqShareCode.decode(text)
                            if (decoded == null) {
                                codeMessage = "No valid EQ code in clipboard"
                            } else {
                                save {
                                    if (!preferences.equalizer) model.settings.equalizer(true)
                                    decoded.second.forEach { (hz, level) ->
                                        val band = bands.firstOrNull { it.frequencyHz == hz }
                                        val clamped = if (band != null) level.coerceIn(band.minLevel, band.maxLevel) else level
                                        model.settings.bandLevel(hz, clamped, targetProfile)
                                    }
                                }
                                codeMessage = "Imported EQ${decoded.first?.let { ": $it" }.orEmpty()}"
                            }
                        }) { Text("Import EQ code") }
                    }
                    codeMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = glass.inkDim) }
                }
            }
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        GlowButton("Done", modifier = Modifier.fillMaxWidth(), onClick = close)
    }
}
