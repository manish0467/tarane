package org.ytm.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import kotlinx.coroutines.launch
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlassIconButton
import org.ytm.app.core.GlassSlider
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.MusicRepository
import org.ytm.app.core.Shapes
import org.ytm.app.core.StyledCard
import org.ytm.app.core.TaraneSheet
import org.ytm.app.core.glassFill
import org.ytm.app.core.isLocalTrackId
import org.ytm.app.playback.LanCastDevice
import org.ytm.app.playback.LanCastManager
import uniffi.ytm_ffi.StreamSource

/**
 * Bottom sheet for discovering and casting audio to local Wi-Fi DLNA / UPnP speakers.
 */
@Composable
internal fun LanCastSheet(
    music: MusicRepository,
    model: PlayerModel,
    currentSong: MediaItem?,
    onDismiss: () -> Unit,
) {
    val glass = LocalGlass.current
    val cast by LanCastManager.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var busyDeviceId by remember { mutableStateOf<String?>(null) }
    var statusNote by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        LanCastManager.discover()
    }

    TaraneSheet(
        title = "Cast to Wi-Fi speaker",
        subtitle = if (cast.connected != null) "Connected to ${cast.connected?.name}" else "Discover DLNA / UPnP speakers on your network",
        icon = if (cast.connected != null) Icons.Filled.CastConnected else Icons.Filled.Cast,
        trailing = {
            if (cast.scanning) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = glass.glow)
            } else {
                GlassIconButton(Icons.Filled.Refresh, "Rescan speakers", size = 38.dp) {
                    scope.launch { LanCastManager.discover() }
                }
            }
        },
        onDismiss = onDismiss,
    ) {
        cast.connected?.let { active ->
            StyledCard(Modifier.fillMaxWidth(), strong = true, accent = glass.glow) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(active.name, style = MaterialTheme.typography.titleMedium, color = glass.ink)
                        cast.castingTitle?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = glass.inkDim, maxLines = 1)
                        }
                    }
                    IconButton(onClick = { scope.launch { LanCastManager.togglePlayPause() } }) {
                        Icon(
                            if (cast.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            if (cast.playing) "Pause speaker" else "Play speaker",
                            tint = glass.ink,
                        )
                    }
                }
                if (active.renderingControlUrl != null) {
                    GlassSlider(
                        label = "Speaker volume",
                        value = cast.volume.toFloat(),
                        valueRange = 0f..100f,
                        valueLabel = { "${it.toInt()}%" },
                        onValueChangeFinished = { v -> scope.launch { LanCastManager.setVolume(v.toInt()) } },
                    )
                }
                GlassButton(
                    text = "Stop casting",
                    modifier = Modifier.fillMaxWidth(),
                ) { scope.launch { LanCastManager.disconnect() } }
            }
        }

        val err = statusNote ?: cast.error
        if (err != null) {
            Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        if (cast.devices.isEmpty() && !cast.scanning) {
            StyledCard(Modifier.fillMaxWidth()) {
                Text(
                    "No DLNA / UPnP speakers found on this Wi-Fi network. Make sure your phone and speaker are on the same network.",
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.inkDim,
                )
            }
        } else {
            cast.devices.forEach { device ->
                SpeakerRow(
                    device = device,
                    connected = cast.connected?.id == device.id,
                    busy = busyDeviceId == device.id,
                    onClick = {
                        val song = currentSong
                        val id = song?.mediaId
                        if (song == null || id.isNullOrBlank()) {
                            statusNote = "Play a song first to cast it."
                            return@SpeakerRow
                        }
                        if (isLocalTrackId(id)) {
                            statusNote = "Local files cannot be cast to Wi-Fi speakers yet."
                            return@SpeakerRow
                        }
                        scope.launch {
                            busyDeviceId = device.id
                            statusNote = null
                            try {
                                val info = music.resolve(id, music.streamQuality())
                                val url = when (val src = info.source) {
                                    is StreamSource.Progressive -> src.url
                                    is StreamSource.Hls -> src.manifestUrl
                                }
                                val result = LanCastManager.castTrack(
                                    device = device,
                                    streamUrl = url,
                                    title = song.mediaMetadata.title?.toString().orEmpty().ifBlank { "Tarane" },
                                    artist = song.mediaMetadata.artist?.toString().orEmpty(),
                                    artworkUrl = song.mediaMetadata.artworkUri?.toString(),
                                    mimeType = info.mime,
                                )
                                if (result.isSuccess && model.state.value.playing) {
                                    model.toggle()
                                }
                            } catch (e: Exception) {
                                statusNote = e.message ?: "Could not resolve audio stream."
                            } finally {
                                busyDeviceId = null
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SpeakerRow(
    device: LanCastDevice,
    connected: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
) {
    val glass = LocalGlass.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassFill(Shapes.card, strong = connected)
            .clickable(enabled = !busy, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            Icons.Filled.Speaker,
            contentDescription = null,
            tint = if (connected) glass.glow else glass.inkDim,
        )
        Column(Modifier.weight(1f)) {
            Text(device.name, style = MaterialTheme.typography.titleSmall, color = glass.ink)
            device.manufacturer?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
            }
        }
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = glass.glow)
        } else if (connected) {
            Text("Connected", style = MaterialTheme.typography.labelSmall, color = glass.glow)
        }
    }
}
