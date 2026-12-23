package org.ytm.app.core

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import uniffi.ytm_ffi.Track
import kotlin.math.abs

data class PlaylistBookmark(val videoId: String, val index: Int, val title: String) {
    fun find(songs: List<Track>): Int? = songs.indices.asSequence()
        .filter { songs[it].id == videoId }
        .minByOrNull { abs(it.toLong() - index) }
}

class PlaylistResume internal constructor(context: Context) {
    private val prefs = context.getSharedPreferences("playlist_resume", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(read())
    val bookmarks = mutable.asStateFlow()

    private fun read(): Map<String, PlaylistBookmark> = runCatching {
        val rows = JSONArray(prefs.getString("bookmarks", "[]"))
        buildMap {
            repeat(rows.length()) { i ->
                val row = rows.getJSONObject(i)
                put(row.getString("key"), PlaylistBookmark(row.getString("id"), row.getInt("index"), row.getString("title")))
            }
        }
    }.getOrDefault(emptyMap())

    fun record(key: String, bookmark: PlaylistBookmark) {
        val old = mutable.value
        if (old[key] == bookmark) return
        val next = ((old - key) + (key to bookmark)).entries.toList().takeLast(200).associate { it.toPair() }
        val rows = JSONArray()
        next.forEach { (key, value) ->
            rows.put(JSONObject().put("key", key).put("id", value.videoId)
                .put("index", value.index).put("title", value.title))
        }
        prefs.edit().putString("bookmarks", rows.toString()).apply()
        mutable.value = next
    }
}

@Composable
fun PlaylistResumeButton(
    music: MusicRepository,
    key: String,
    songs: List<Track>,
    continuation: String? = null,
    loadMore: (suspend () -> List<Track>)? = null,
) {
    val all by music.playlistResume.bookmarks.collectAsStateWithLifecycle()
    val bookmark = all[key] ?: return
    val index = remember(bookmark, songs, continuation) {
        if (continuation != null && bookmark.index >= songs.size) null else bookmark.find(songs)
    }
    val visible = songs.visibleSongIndices(LocalHideExplicit.current)
    if (index == null && loadMore == null || index != null && (index !in visible || index == visible.firstOrNull())) return
    var busy by remember(key) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val feedback = LocalFeedback.current
    val actions = LocalSongActions.current
    val hideExplicit = LocalHideExplicit.current
    GlassButton(if (busy) "Finding your place…" else "Resume playlist", Icons.Filled.PlayArrow,
        Modifier.padding(top = 8.dp), enabled = !busy) {
        if (index != null) {
            actions.playPlaylist(songs, index, key, continuation, ordered = true)
        } else scope.launch {
            busy = true
            try {
                when (val result = load { loadMore?.invoke() ?: songs }) {
                    is LoadState.Ready -> {
                        val list = result.value
                        val at = bookmark.find(list)?.takeIf { it in list.visibleSongIndices(hideExplicit) }
                        if (at != null) actions.playPlaylist(list, at, key, null, ordered = true)
                        else feedback.show("That song is no longer in the playlist.")
                    }
                    is LoadState.Failed -> feedback.show(result.message)
                    LoadState.Loading -> Unit
                }
            } finally {
                busy = false
            }
        }
    }
}
