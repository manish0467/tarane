package org.ytm.app.core

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import uniffi.ytm_ffi.Card
import uniffi.ytm_ffi.Target
import uniffi.ytm_ffi.Thumb
import uniffi.ytm_ffi.Track

val LocalHomeLayout = staticCompositionLocalOf<HomeLayout?> { null }

class HomeLayout internal constructor(context: Context) {
    private val prefs = context.getSharedPreferences("home_layout", Context.MODE_PRIVATE)
    private val mutablePins = MutableStateFlow(readPins())
    val pins = mutablePins.asStateFlow()
    private val mutableHidden = MutableStateFlow(prefs.getStringSet("hidden", emptySet()).orEmpty().toSet())
    val hidden = mutableHidden.asStateFlow()

    fun hide(section: String) {
        mutableHidden.value += section
        prefs.edit().putStringSet("hidden", mutableHidden.value).apply()
    }

    fun restore(section: String) {
        mutableHidden.value -= section
        prefs.edit().putStringSet("hidden", mutableHidden.value).apply()
    }

    fun toggle(card: Card) {
        val key = pinKey(card.target) ?: return
        val old = mutablePins.value
        val without = old.filterNot { pinKey(it.target) == key }
        val next = if (old.size != without.size) without else (listOf(card) + old).take(24)
        if (without.size == old.size && "Jump back in" in hidden.value) restore("Jump back in")
        val rows = JSONArray()
        next.forEach { entry ->
            val track = (entry.target as? Target.Song)?.track
            rows.put(JSONObject().put("key", pinKey(entry.target)).put("title", entry.title)
                .put("subtitle", entry.subtitle).put("cover", Covers.url(entry.thumbs, Covers.LARGE))
                .put("album", track?.album?.name).put("albumId", track?.album?.id)
                .put("duration", track?.duration?.toLong()).put("video", track?.video).put("explicit", track?.explicit)
                .put("artists", track?.artists?.let { JSONArray(it.map { artist -> JSONArray().put(artist.name).put(artist.id) }) }))
        }
        prefs.edit().putString("pins", rows.toString()).apply()
        mutablePins.value = next
    }

    private fun readPins(): List<Card> = runCatching {
        val rows = JSONArray(prefs.getString("pins", "[]"))
        (0 until rows.length()).mapNotNull { index ->
            val row = rows.getJSONObject(index)
            val key = row.getString("key")
            val id = key.substringAfter(':')
            val title = row.getString("title")
            val subtitle = row.optString("subtitle")
            val cover = row.text("cover")
            val target = when (key.substringBefore(':')) {
                "playlist" -> Target.Playlist(id)
                "song" -> {
                    val artists = row.optJSONArray("artists") ?: JSONArray()
                    val links = List(artists.length()) { i ->
                        val pair = artists.getJSONArray(i)
                        pair.getString(0) to if (pair.isNull(1)) null else pair.getString(1)
                    }
                    Target.Song(SessionSong(id, title, links, row.text("album"), row.text("albumId"),
                        row.optInt("duration").takeIf { it > 0 }, cover, row.optBoolean("explicit"), row.optBoolean("video")).track())
                }
                else -> return@mapNotNull null
            }
            Card(title, subtitle, listOfNotNull(cover?.let { Thumb(it, 0u, 0u) }), target, false, emptyList())
        }
    }.getOrDefault(emptyList())
}

private fun JSONObject.text(key: String) = optString(key).takeIf { has(key) && !isNull(key) && it.isNotBlank() }

fun pinKey(target: Target): String? = when (target) {
    is Target.Playlist -> "playlist:${target.id}"
    is Target.Song -> "song:${target.track.id}"
    else -> null
}

fun Track.homeCard() = Card(title, artists.joinToString { it.name }, thumbs, Target.Song(this), false, emptyList())

@Composable
fun HomePinItem(card: Card, close: () -> Unit) {
    val layout = LocalHomeLayout.current ?: return
    val key = pinKey(card.target) ?: return
    val pins by layout.pins.collectAsStateWithLifecycle()
    val pinned = pins.any { pinKey(it.target) == key }
    DropdownMenuItem(text = { Text(if (pinned) "Unpin from Home" else "Pin to Home") }, onClick = {
        layout.toggle(card)
        close()
    })
}

@Composable
fun HomePinSheetRow(card: Card, close: () -> Unit) {
    val layout = LocalHomeLayout.current ?: return
    val key = pinKey(card.target) ?: return
    val pins by layout.pins.collectAsStateWithLifecycle()
    val pinned = pins.any { pinKey(it.target) == key }
    ActionSheetRow(
        icon = if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
        label = if (pinned) "Unpin from Home" else "Pin to Home",
        onClick = {
            layout.toggle(card)
            close()
        },
    )
}
