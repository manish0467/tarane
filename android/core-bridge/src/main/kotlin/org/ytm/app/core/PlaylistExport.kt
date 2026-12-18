package org.ytm.app.core

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.ytm_ffi.Track

enum class PlaylistExport(val extension: String) { CSV("csv"), JSON("json") }

@Composable
fun rememberPlaylistExporter(music: MusicRepository, title: String, tracks: suspend () -> List<Track>): (PlaylistExport) -> Unit {
    val context = LocalContext.current
    val feedback = LocalFeedback.current
    val scope = rememberCoroutineScope()
    var revision by rememberSaveable { mutableLongStateOf(-1L) }
    fun write(uri: Uri?, format: PlaylistExport) {
        if (uri == null) return
        val requested = revision
        scope.launch {
            val result = load {
                check(requested == music.accountRevision.value) { "The account changed. Try again." }
                val songs = tracks()
                withContext(Dispatchers.IO) {
                    val data = playlistDocument(title, songs, format)
                    check(requested == music.accountRevision.value) { "The account changed. Try again." }
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(data) }
                }
            }
            val message = (result as? LoadState.Failed)?.message ?: "Playlist exported"
            feedback.show(message)
        }
    }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { write(it, PlaylistExport.CSV) }
    val json = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { write(it, PlaylistExport.JSON) }
    return { format ->
        revision = music.accountRevision.value
        val name = title.map { if (it in "/\\:*?\"<>|" || it.isISOControl()) '_' else it }.joinToString("").take(100).ifBlank { "Tarane playlist" }
        val filename = "$name.${format.extension}"
        if (format == PlaylistExport.CSV) csv.launch(filename) else json.launch(filename)
    }
}

@Composable
fun PlaylistExportItems(export: (PlaylistExport) -> Unit, close: () -> Unit) {
    PlaylistExport.entries.forEach { format ->
        DropdownMenuItem(text = { Text("Export as ${format.name}") }, onClick = { close(); export(format) })
    }
}

internal fun playlistDocument(title: String, songs: List<Track>, format: PlaylistExport): String {
    fun cell(value: String): String {
        val dangerous = value.firstOrNull() in listOf('\t', '\r', '\n') ||
            value.trimStart().firstOrNull() in listOf('=', '+', '-', '@')
        return "\"" + (if (dangerous) "'" else "") + value.replace("\"", "\"\"") + "\""
    }
    if (format == PlaylistExport.CSV) return buildString {
        append("Position,Title,Artists,Album,Duration (seconds),Video ID,URL\r\n")
        songs.forEachIndexed { index, song ->
            append(listOf((index + 1).toString(), song.title, song.artists.joinToString { it.name },
                song.album?.name.orEmpty(), song.duration?.toString().orEmpty(), song.id, Links.song(song.id))
                .joinToString(",", transform = ::cell))
            append("\r\n")
        }
    }
    val tracks = JSONArray()
    songs.forEachIndexed { index, song ->
        tracks.put(JSONObject().put("position", index + 1).put("title", song.title)
            .put("artists", JSONArray(song.artists.map { it.name })).put("album", song.album?.name)
            .put("durationSeconds", song.duration?.toLong()).put("videoId", song.id).put("url", Links.song(song.id)))
    }
    return JSONObject().put("version", 1).put("title", title).put("tracks", tracks).toString(2)
}
