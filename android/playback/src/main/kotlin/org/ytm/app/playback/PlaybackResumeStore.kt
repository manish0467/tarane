@file:OptIn(UnstableApi::class)

package org.ytm.app.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import org.json.JSONArray
import org.json.JSONObject
import uniffi.ytm_ffi.Link
import uniffi.ytm_ffi.Thumb
import uniffi.ytm_ffi.Track
import java.io.File

internal const val MAX_SAVED_QUEUE_ITEMS = 100

internal data class SavedQueueItem(
    val id: String,
    val title: String,
    val artistNames: List<String>,
    val artistIds: List<String?>,
    val albumName: String?,
    val albumId: String?,
    val artworkUrl: String?,
    val durationSec: Long?,
    val trackNr: Int?,
    val plays: Long?,
    val musicVideo: Boolean,
    val video: Boolean,
    val explicit: Boolean,
    val standsFor: String?,
    val playlist: String?,
    val playlistKey: String?,
    val playlistIndex: Int,
    val radio: Boolean,
)

internal data class SavedPlaybackState(
    val items: List<SavedQueueItem>,
    val index: Int,
    val positionMs: Long,
    val repeatMode: Int,
)

/**
 * Slices [items] to at most [maxItems] centered around [index], returning the window and
 * the remapped current index inside that window.
 */
internal fun windowQueue(
    items: List<SavedQueueItem>,
    index: Int,
    maxItems: Int = MAX_SAVED_QUEUE_ITEMS,
): Pair<List<SavedQueueItem>, Int> {
    if (items.isEmpty()) return emptyList<SavedQueueItem>() to 0
    val safeIndex = index.coerceIn(0, items.lastIndex)
    if (items.size <= maxItems) return items to safeIndex
    val half = maxItems / 2
    val start = (safeIndex - half).coerceIn(0, items.size - maxItems)
    val end = start + maxItems
    return items.subList(start, end) to (safeIndex - start)
}

internal fun MediaItem.toSavedQueueItem(): SavedQueueItem {
    val track = jamTrack()
    val extras = mediaMetadata.extras
    return SavedQueueItem(
        id = track.id,
        title = track.title,
        artistNames = track.artists.map { it.name },
        artistIds = track.artists.map { it.id },
        albumName = track.album?.name,
        albumId = track.album?.id,
        artworkUrl = track.thumbs.firstOrNull()?.url,
        durationSec = track.duration?.toLong(),
        trackNr = track.trackNr?.toInt(),
        plays = track.plays?.toLong(),
        musicVideo = track.musicVideo,
        video = track.video,
        explicit = track.explicit,
        standsFor = track.standsFor,
        playlist = extras?.getString("playlist"),
        playlistKey = extras?.getString("playlistKey"),
        playlistIndex = extras?.getInt("playlistIndex", 0) ?: 0,
        radio = extras?.getBoolean("radio", false) ?: false,
    )
}

internal fun SavedQueueItem.toMediaItem(): MediaItem {
    val artists = artistNames.mapIndexed { i, name -> Link(name, artistIds.getOrNull(i)) }
    val track = Track(
        id = id,
        title = title,
        artists = artists,
        album = albumName?.let { Link(it, albumId) },
        duration = durationSec?.takeIf { it >= 0L }?.toUInt(),
        thumbs = listOfNotNull(artworkUrl?.let { Thumb(it, 0u, 0u) }),
        trackNr = trackNr?.takeIf { it >= 0 }?.toUShort(),
        plays = plays?.takeIf { it >= 0L }?.toULong(),
        musicVideo = musicVideo,
        video = video,
        explicit = explicit,
        standsFor = standsFor,
    )
    return track.asMediaItem(
        playlist = playlist,
        radio = radio,
        playlistKey = playlistKey,
        playlistIndex = playlistIndex,
    )
}

internal fun encodePlaybackState(state: SavedPlaybackState): String {
    val (window, mappedIndex) = windowQueue(state.items, state.index)
    val rows = JSONArray()
    for (item in window) {
        val names = JSONArray()
        item.artistNames.forEach { names.put(it) }
        val ids = JSONArray()
        item.artistIds.forEach { ids.put(it ?: JSONObject.NULL) }
        rows.put(
            JSONObject()
                .put("id", item.id)
                .put("title", item.title)
                .put("artistNames", names)
                .put("artistIds", ids)
                .put("albumName", item.albumName ?: JSONObject.NULL)
                .put("albumId", item.albumId ?: JSONObject.NULL)
                .put("artworkUrl", item.artworkUrl ?: JSONObject.NULL)
                .put("durationSec", item.durationSec ?: JSONObject.NULL)
                .put("trackNr", item.trackNr ?: JSONObject.NULL)
                .put("plays", item.plays ?: JSONObject.NULL)
                .put("musicVideo", item.musicVideo)
                .put("video", item.video)
                .put("explicit", item.explicit)
                .put("standsFor", item.standsFor ?: JSONObject.NULL)
                .put("playlist", item.playlist ?: JSONObject.NULL)
                .put("playlistKey", item.playlistKey ?: JSONObject.NULL)
                .put("playlistIndex", item.playlistIndex)
                .put("radio", item.radio),
        )
    }
    return JSONObject()
        .put("version", 1)
        .put("index", mappedIndex)
        .put("positionMs", state.positionMs.coerceAtLeast(0L))
        .put("repeatMode", state.repeatMode)
        .put("items", rows)
        .toString()
}

private fun JSONObject.optNullableString(key: String): String? =
    if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

private fun JSONObject.optNullableLong(key: String): Long? =
    if (isNull(key) || !has(key)) null else optLong(key)

private fun JSONObject.optNullableInt(key: String): Int? =
    if (isNull(key) || !has(key)) null else optInt(key)

internal fun decodePlaybackState(raw: String): SavedPlaybackState? = runCatching {
    val root = JSONObject(raw)
    val rows = root.optJSONArray("items") ?: return null
    if (rows.length() == 0) return null
    val items = ArrayList<SavedQueueItem>(rows.length())
    for (i in 0 until rows.length()) {
        val row = rows.getJSONObject(i)
        val id = row.optString("id").takeIf { it.isNotBlank() } ?: continue
        val title = row.optString("title").ifBlank { id }
        val namesArr = row.optJSONArray("artistNames") ?: JSONArray()
        val idsArr = row.optJSONArray("artistIds") ?: JSONArray()
        val artistNames = List(namesArr.length()) { idx -> namesArr.optString(idx) }
        val artistIds = List(idsArr.length()) { idx ->
            if (idsArr.isNull(idx)) null else idsArr.optString(idx).takeIf { it.isNotEmpty() }
        }
        items += SavedQueueItem(
            id = id,
            title = title,
            artistNames = artistNames,
            artistIds = artistIds,
            albumName = row.optNullableString("albumName"),
            albumId = row.optNullableString("albumId"),
            artworkUrl = row.optNullableString("artworkUrl"),
            durationSec = row.optNullableLong("durationSec"),
            trackNr = row.optNullableInt("trackNr"),
            plays = row.optNullableLong("plays"),
            musicVideo = row.optBoolean("musicVideo", false),
            video = row.optBoolean("video", false),
            explicit = row.optBoolean("explicit", false),
            standsFor = row.optNullableString("standsFor"),
            playlist = row.optNullableString("playlist"),
            playlistKey = row.optNullableString("playlistKey"),
            playlistIndex = row.optInt("playlistIndex", 0),
            radio = row.optBoolean("radio", false),
        )
    }
    if (items.isEmpty()) return null
    val index = root.optInt("index", 0).coerceIn(0, items.lastIndex)
    val positionMs = root.optLong("positionMs", 0L).coerceAtLeast(0L)
    val repeat = when (val mode = root.optInt("repeatMode", Player.REPEAT_MODE_OFF)) {
        Player.REPEAT_MODE_ONE, Player.REPEAT_MODE_ALL -> mode
        else -> Player.REPEAT_MODE_OFF
    }
    SavedPlaybackState(items = items, index = index, positionMs = positionMs, repeatMode = repeat)
}.getOrNull()

internal class PlaybackResumeStore(private val file: File) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "playback_resume.json"))

    private val lock = Any()
    private var lastEncoded: String? = null

    fun capture(player: Player): SavedPlaybackState? {
        val count = player.mediaItemCount
        if (count <= 0) return null
        val index = player.currentMediaItemIndex.takeIf { it != C.INDEX_UNSET }?.coerceIn(0, count - 1) ?: 0
        val items = List(count) { player.getMediaItemAt(it).toSavedQueueItem() }
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val rawPos = player.currentPosition.coerceAtLeast(0L)
        val positionMs = when {
            player.playbackState == Player.STATE_ENDED -> 0L
            duration > 0L && rawPos >= duration - 3_000L -> 0L
            else -> rawPos
        }
        return SavedPlaybackState(
            items = items,
            index = index,
            positionMs = positionMs,
            repeatMode = player.repeatMode,
        )
    }

    fun load(): SavedPlaybackState? = synchronized(lock) {
        if (!file.isFile) return null
        val raw = runCatching { file.readText() }.getOrNull() ?: return null
        lastEncoded = raw
        decodePlaybackState(raw)
    }

    fun save(state: SavedPlaybackState?): Unit = synchronized(lock) {
        if (state == null || state.items.isEmpty()) {
            lastEncoded = null
            runCatching { file.delete() }
            return
        }
        val encoded = encodePlaybackState(state)
        if (encoded == lastEncoded && file.isFile) return
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(parent ?: file.absoluteFile.parentFile, "${file.name}.tmp")
        runCatching {
            tmp.writeText(encoded)
            if (file.exists()) file.delete()
            if (tmp.renameTo(file)) {
                lastEncoded = encoded
            } else {
                tmp.delete()
            }
        }.onFailure {
            runCatching { tmp.delete() }
        }
    }
}
