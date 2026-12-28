package org.ytm.app.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class TrackBookmark(
    val id: String,
    val videoId: String,
    val positionMs: Long,
    val label: String,
    val createdAt: Long,
)

/**
 * Persists per-track timestamped bookmarks (for long mixes, guitar solos, and podcasts)
 * and per-track synced lyrics timing offsets (-5.0s..+5.0s in 100ms steps).
 */
class TrackExtrasStore(context: Context) {
    private val prefs = context.getSharedPreferences("tarane_track_extras", Context.MODE_PRIVATE)

    private val bookmarksMutable = MutableStateFlow(loadBookmarks())
    val bookmarks: StateFlow<Map<String, List<TrackBookmark>>> = bookmarksMutable.asStateFlow()

    private val offsetsMutable = MutableStateFlow(loadOffsets())
    val lyricsOffsets: StateFlow<Map<String, Long>> = offsetsMutable.asStateFlow()

    fun bookmarksFor(videoId: String): List<TrackBookmark> =
        bookmarksMutable.value[videoId].orEmpty()

    fun addBookmark(videoId: String, positionMs: Long, label: String): TrackBookmark {
        val clean = label.trim().ifBlank { "Bookmark" }
        val entry = TrackBookmark(
            id = UUID.randomUUID().toString().take(10),
            videoId = videoId,
            positionMs = positionMs.coerceAtLeast(0L),
            label = clean,
            createdAt = System.currentTimeMillis(),
        )
        val current = bookmarksMutable.value.toMutableMap()
        val list = (current[videoId].orEmpty() + entry).sortedBy { it.positionMs }.take(50)
        current[videoId] = list
        bookmarksMutable.value = current
        saveBookmarks(current)
        return entry
    }

    fun removeBookmark(videoId: String, bookmarkId: String) {
        val current = bookmarksMutable.value.toMutableMap()
        val next = current[videoId].orEmpty().filterNot { it.id == bookmarkId }
        if (next.isEmpty()) current.remove(videoId) else current[videoId] = next
        bookmarksMutable.value = current
        saveBookmarks(current)
    }

    fun lyricsOffsetMs(videoId: String): Long = offsetsMutable.value[videoId] ?: 0L

    fun nudgeLyricsOffset(videoId: String, deltaMs: Long): Long {
        val next = (lyricsOffsetMs(videoId) + deltaMs).coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
        setLyricsOffsetMs(videoId, next)
        return next
    }

    fun setLyricsOffsetMs(videoId: String, offsetMs: Long) {
        val clamped = offsetMs.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
        val current = offsetsMutable.value.toMutableMap()
        if (clamped == 0L) current.remove(videoId) else current[videoId] = clamped
        offsetsMutable.value = current
        saveOffsets(current)
    }

    /** Exports all bookmarks and lyrics timing offsets as a portable JSON object. */
    fun exportJson(): JSONObject = encodeTrackExtrasJson(bookmarksMutable.value, offsetsMutable.value)

    /** Merges bookmarks and lyrics timing offsets from a backup JSON object. Returns (bookmarksAdded, offsetsApplied). */
    fun importJson(root: JSONObject): Pair<Int, Int> {
        val (incomingBookmarks, incomingOffsets) = parseTrackExtrasJson(root)
        var addedBookmarks = 0
        if (incomingBookmarks.isNotEmpty()) {
            val merged = bookmarksMutable.value.toMutableMap()
            incomingBookmarks.forEach { (vid, list) ->
                val existing = merged[vid].orEmpty()
                val seenKeys = existing.mapTo(HashSet()) { it.id to it.positionMs }
                val fresh = list.filter { (it.id to it.positionMs) !in seenKeys }
                if (fresh.isNotEmpty()) {
                    addedBookmarks += fresh.size
                    merged[vid] = (existing + fresh).sortedBy { it.positionMs }.take(50)
                }
            }
            bookmarksMutable.value = merged
            saveBookmarks(merged)
        }
        var appliedOffsets = 0
        if (incomingOffsets.isNotEmpty()) {
            val merged = offsetsMutable.value.toMutableMap()
            incomingOffsets.forEach { (vid, ms) ->
                if (ms != 0L) {
                    merged[vid] = ms.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
                    appliedOffsets++
                }
            }
            offsetsMutable.value = merged
            saveOffsets(merged)
        }
        return addedBookmarks to appliedOffsets
    }

    private fun loadBookmarks(): Map<String, List<TrackBookmark>> {
        val raw = prefs.getString(KEY_BOOKMARKS, null) ?: return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val vid = keys.next()
                    val arr = root.optJSONArray(vid) ?: continue
                    val list = buildList {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            add(
                                TrackBookmark(
                                    id = o.optString("id").ifBlank { "$i" },
                                    videoId = vid,
                                    positionMs = o.optLong("pos", 0L).coerceAtLeast(0L),
                                    label = o.optString("label", "Bookmark"),
                                    createdAt = o.optLong("at", 0L),
                                ),
                            )
                        }
                    }.sortedBy { it.positionMs }
                    if (list.isNotEmpty()) put(vid, list)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun saveBookmarks(map: Map<String, List<TrackBookmark>>) {
        val root = JSONObject()
        map.entries.take(200).forEach { (vid, list) ->
            val arr = JSONArray()
            list.forEach { b ->
                arr.put(
                    JSONObject()
                        .put("id", b.id)
                        .put("pos", b.positionMs)
                        .put("label", b.label)
                        .put("at", b.createdAt),
                )
            }
            root.put(vid, arr)
        }
        prefs.edit().putString(KEY_BOOKMARKS, root.toString()).apply()
    }

    private fun loadOffsets(): Map<String, Long> {
        val raw = prefs.getString(KEY_OFFSETS, null) ?: return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val vid = keys.next()
                    val v = root.optLong(vid, 0L).coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
                    if (v != 0L) put(vid, v)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun saveOffsets(map: Map<String, Long>) {
        val root = JSONObject()
        map.entries.take(500).forEach { (k, v) -> root.put(k, v) }
        prefs.edit().putString(KEY_OFFSETS, root.toString()).apply()
    }

    companion object {
        const val MAX_OFFSET_MS = 5_000L
        private const val KEY_BOOKMARKS = "bookmarks_json"
        private const val KEY_OFFSETS = "lyrics_offsets_json"
    }
}

fun encodeTrackExtrasJson(
    bookmarks: Map<String, List<TrackBookmark>>,
    offsets: Map<String, Long>,
): JSONObject {
    val bmRoot = JSONObject()
    bookmarks.entries.take(200).forEach { (vid, list) ->
        val arr = JSONArray()
        list.forEach { b ->
            arr.put(
                JSONObject()
                    .put("id", b.id)
                    .put("pos", b.positionMs)
                    .put("label", b.label)
                    .put("at", b.createdAt),
            )
        }
        bmRoot.put(vid, arr)
    }
    val offRoot = JSONObject()
    offsets.entries.take(500).forEach { (vid, ms) ->
        if (ms != 0L) offRoot.put(vid, ms.coerceIn(-TrackExtrasStore.MAX_OFFSET_MS, TrackExtrasStore.MAX_OFFSET_MS))
    }
    return JSONObject()
        .put("bookmarks", bmRoot)
        .put("lyricsOffsets", offRoot)
}

fun parseTrackExtrasJson(root: JSONObject): Pair<Map<String, List<TrackBookmark>>, Map<String, Long>> {
    val bookmarks = LinkedHashMap<String, List<TrackBookmark>>()
    root.optJSONObject("bookmarks")?.let { bmRoot ->
        val keys = bmRoot.keys()
        while (keys.hasNext()) {
            val vid = keys.next()
            val arr = bmRoot.optJSONArray(vid) ?: continue
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        TrackBookmark(
                            id = o.optString("id").ifBlank { "$i" },
                            videoId = vid,
                            positionMs = o.optLong("pos", 0L).coerceAtLeast(0L),
                            label = o.optString("label", "Bookmark").take(80),
                            createdAt = o.optLong("at", 0L),
                        ),
                    )
                }
            }.sortedBy { it.positionMs }
            if (list.isNotEmpty()) bookmarks[vid] = list
        }
    }
    val offsets = LinkedHashMap<String, Long>()
    root.optJSONObject("lyricsOffsets")?.let { offRoot ->
        val keys = offRoot.keys()
        while (keys.hasNext()) {
            val vid = keys.next()
            val v = offRoot.optLong(vid, 0L).coerceIn(-TrackExtrasStore.MAX_OFFSET_MS, TrackExtrasStore.MAX_OFFSET_MS)
            if (v != 0L) offsets[vid] = v
        }
    }
    return bookmarks to offsets
}
