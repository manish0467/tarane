package org.ytm.app.core

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Nightlight
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

@Immutable
data class CoverPalette(
    val name: String,
    val start: Color,
    val end: Color,
    val glow: Color,
)

val CoverPalettes: List<CoverPalette> = listOf(
    CoverPalette("Ember", Color(0xFF3A121B), Color(0xFF14070B), Color(0xFFE05A74)),
    CoverPalette("Aurora", Color(0xFF0E2F3A), Color(0xFF07131A), Color(0xFF36C2CF)),
    CoverPalette("Sunset", Color(0xFF472512), Color(0xFF180C06), Color(0xFFF0984B)),
    CoverPalette("Velvet", Color(0xFF2D1642), Color(0xFF11081A), Color(0xFFA86CF5)),
    CoverPalette("Forest", Color(0xFF123222), Color(0xFF07140E), Color(0xFF45C486)),
    CoverPalette("Cobalt", Color(0xFF122347), Color(0xFF070D1D), Color(0xFF5D8FF5)),
    CoverPalette("Rose", Color(0xFF451930), Color(0xFF190812), Color(0xFFEB6AA8)),
    CoverPalette("Slate", Color(0xFF262A32), Color(0xFF0F1115), Color(0xFF9BA4B5)),
)

data class CoverIconOption(
    val key: String,
    val label: String,
    val icon: ImageVector,
)

val CoverIcons: List<CoverIconOption> = listOf(
    CoverIconOption("note", "Music", Icons.Filled.MusicNote),
    CoverIconOption("headphones", "Headphones", Icons.Filled.Headphones),
    CoverIconOption("heart", "Favorite", Icons.Filled.Favorite),
    CoverIconOption("album", "Vinyl", Icons.Filled.Album),
    CoverIconOption("sparkle", "Vibe", Icons.Filled.AutoAwesome),
    CoverIconOption("fire", "Energy", Icons.Filled.Whatshot),
    CoverIconOption("night", "Night", Icons.Filled.Nightlight),
    CoverIconOption("bolt", "Focus", Icons.Filled.Bolt),
    CoverIconOption("podcast", "Podcast", Icons.Filled.Podcasts),
    CoverIconOption("star", "Star", Icons.Filled.Star),
)

@Immutable
data class CustomPlaylistCover(
    val paletteIndex: Int = 0,
    val iconKey: String = "note",
    val title: String = "",
    val subtitle: String = "",
) {
    fun palette(): CoverPalette = CoverPalettes[paletteIndex.coerceIn(0, CoverPalettes.lastIndex)]
    fun iconOption(): CoverIconOption = CoverIcons.firstOrNull { it.key == iconKey } ?: CoverIcons.first()
}

/** Local store for custom playlist and saved-session covers. */
class PlaylistCoverStore(context: Context) {
    private val prefs = context.getSharedPreferences("tarane_playlist_covers", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(readAll())
    val covers: StateFlow<Map<String, CustomPlaylistCover>> = state.asStateFlow()

    fun get(playlistKey: String): CustomPlaylistCover? = state.value[playlistKey]

    fun set(playlistKey: String, cover: CustomPlaylistCover) {
        val next = state.value + (playlistKey to cover)
        state.value = next
        writeAll(next)
    }

    fun clear(playlistKey: String) {
        if (playlistKey !in state.value) return
        val next = state.value - playlistKey
        state.value = next
        writeAll(next)
    }

    /** Merges custom covers from a backup map into local storage. Returns how many covers were restored. */
    fun importAll(incoming: Map<String, CustomPlaylistCover>): Int {
        if (incoming.isEmpty()) return 0
        val next = state.value + incoming
        state.value = next
        writeAll(next)
        return incoming.size
    }

    private fun readAll(): Map<String, CustomPlaylistCover> {
        val raw = prefs.getString("covers_json", null) ?: return emptyMap()
        return parsePlaylistCoversJson(raw)
    }

    private fun writeAll(map: Map<String, CustomPlaylistCover>) {
        prefs.edit().putString("covers_json", encodePlaylistCoversJson(map)).apply()
    }
}

fun encodePlaylistCoversJson(map: Map<String, CustomPlaylistCover>): String {
    val root = JSONObject()
    map.forEach { (key, cover) ->
        root.put(
            key,
            JSONObject()
                .put("p", cover.paletteIndex)
                .put("i", cover.iconKey)
                .put("t", cover.title)
                .put("s", cover.subtitle),
        )
    }
    return root.toString()
}

fun parsePlaylistCoversJson(raw: String): Map<String, CustomPlaylistCover> = try {
    val root = JSONObject(raw)
    val out = LinkedHashMap<String, CustomPlaylistCover>()
    val keys = root.keys()
    while (keys.hasNext()) {
        val k = keys.next()
        val obj = root.optJSONObject(k) ?: continue
        out[k] = CustomPlaylistCover(
            paletteIndex = obj.optInt("p", 0).coerceIn(0, CoverPalettes.lastIndex),
            iconKey = obj.optString("i", "note"),
            title = obj.optString("t", "").take(48),
            subtitle = obj.optString("s", "").take(48),
        )
    }
    out
} catch (_: Exception) {
    emptyMap()
}

@Composable
fun CustomPlaylistCoverArt(
    cover: CustomPlaylistCover,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val palette = cover.palette()
    val iconOption = cover.iconOption()
    Box(
        modifier = modifier
            .clip(Shapes.card)
            .background(Brush.linearGradient(listOf(palette.start, palette.end)))
            .drawBehind {
                drawRect(
                    Brush.radialGradient(
                        listOf(palette.glow.copy(alpha = 0.42f), Color.Transparent),
                        center = Offset(size.width * 0.25f, size.height * 0.2f),
                        radius = size.maxDimension * 0.85f,
                    ),
                )
            }
            .padding(if (compact) 8.dp else 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = iconOption.icon,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.92f),
                modifier = Modifier.size(if (compact) 28.dp else 56.dp),
            )
            if (!compact && cover.title.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                Text(
                    text = cover.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!compact && cover.subtitle.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = cover.subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
