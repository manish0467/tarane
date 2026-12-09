package org.ytm.app.core

import android.app.Application
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.ytm_ffi.Link
import uniffi.ytm_ffi.Thumb
import uniffi.ytm_ffi.Track
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** A song in a saved session: what it takes to show and play it, nothing more. */
data class SessionSong(
    val id: String,
    val title: String,
    /** Name and channel id of each artist. */
    val artists: List<Pair<String, String?>> = emptyList(),
    val album: String? = null,
    val albumId: String? = null,
    val durationS: Int? = null,
    val cover: String? = null,
    val explicit: Boolean = false,
    val video: Boolean = false,
    val standsFor: String? = null,
)

/**
 * A listening session kept as a playlist: the songs as they played, from the one that started it.
 * A deleted one stays as a tombstone ([deleted], no songs) so the deletion reaches other phones.
 */
data class SavedSession(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val songs: List<SessionSong> = emptyList(),
    val deleted: Boolean = false,
    val removedPositions: Set<Int> = emptySet(),
)

fun SessionSong.track() = Track(
    id, title, artists.map { (name, id) -> Link(name, id) }, album?.let { Link(it, albumId) }, durationS?.toUInt(),
    listOfNotNull(cover?.let { Thumb(it, 0u, 0u) }), null, null, false, video, explicit, standsFor,
)

fun Track.sessionSong() = SessionSong(
    id, title, artists.map { it.name to it.id }, album?.name, album?.id, duration?.toInt(),
    Covers.url(thumbs, Covers.HUGE) ?: thumbs.lastOrNull()?.url, explicit, video, standsFor,
)

/** Original positions distinguish repeated songs and remain stable as earlier rows are removed. */
private fun SavedSession.positions(): Sequence<Int> =
    generateSequence(0) { it + 1 }.filterNot { it in removedPositions }.take(songs.size)

internal fun SavedSession.withoutSongs(indices: Set<Int>): SavedSession = copy(
    songs = songs.filterIndexed { index, _ -> index !in indices },
    removedPositions = removedPositions + positions().filterIndexed { index, _ -> index in indices }.toSet(),
)

/** Merge removals across devices while keeping the latest session name. */
fun mergeSessions(a: List<SavedSession>, b: List<SavedSession>): List<SavedSession> =
    (a + b).groupBy { it.id }.values
        .map { copies ->
            val latest = copies.maxWith(compareBy<SavedSession> { it.deleted }.thenBy { it.updatedAt }.thenBy { it.name })
            val removed = copies.flatMapTo(mutableSetOf()) { it.removedPositions }
            when {
                latest.deleted -> latest.copy(removedPositions = emptySet())
                removed == latest.removedPositions -> latest
                else -> latest.copy(
                    songs = latest.positions().zip(latest.songs.asSequence())
                        .filterNot { (position, _) -> position in removed }.map { it.second }.toList(),
                    removedPositions = removed,
                )
            }
        }
        .sortedWith(compareByDescending<SavedSession> { it.createdAt }.thenBy { it.id })

private const val SESSIONS_VERSION = 2

/** The file format, on the phone and in Drive: gzipped JSON with short keys, every session in one file. */
internal fun encodeSessions(sessions: List<SavedSession>): ByteArray {
    val list = JSONArray()
    for (s in sessions) {
        val o = JSONObject().put("id", s.id).put("created", s.createdAt).put("updated", s.updatedAt)
        if (s.deleted) o.put("deleted", true)
        else {
            o.put("name", s.name)
            if (s.removedPositions.isNotEmpty()) o.put("removed", JSONArray(s.removedPositions.sorted()))
            o.put("songs", JSONArray().apply {
                for (song in s.songs) put(JSONObject().apply {
                    put("v", song.id)
                    put("t", song.title)
                    put("a", JSONArray().apply { song.artists.forEach { (name, id) -> put(JSONArray().put(name).put(id ?: JSONObject.NULL)) } })
                    song.album?.let { put("al", it) }
                    song.albumId?.let { put("ali", it) }
                    song.durationS?.let { put("d", it) }
                    song.cover?.let { put("c", it) }
                    if (song.explicit) put("e", true)
                    if (song.video) put("vid", true)
                    song.standsFor?.let { put("s", it) }
                })
            })
        }
        list.put(o)
    }
    // Older builds can read untouched sessions, but must not rewrite a file with removal markers.
    val version = if (sessions.any { it.removedPositions.isNotEmpty() }) SESSIONS_VERSION else 1
    val json = JSONObject().put("version", version).put("sessions", list).toString()
    return ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(json.toByteArray()) } }.toByteArray()
}

internal fun decodeSessions(bytes: ByteArray): List<SavedSession> {
    val root = JSONObject(GZIPInputStream(bytes.inputStream()).use { it.readBytes() }.decodeToString())
    if (root.optInt("version", 1) > SESSIONS_VERSION) throw DriveSync.NewerFile()
    fun JSONObject.str(key: String) = if (isNull(key) || !has(key)) null else optString(key)
    val list = root.optJSONArray("sessions") ?: return emptyList()
    return (0 until list.length()).map { i ->
        val o = list.getJSONObject(i)
        val songs = o.optJSONArray("songs")
        val removed = o.optJSONArray("removed")
        SavedSession(
            id = o.getString("id"), name = o.optString("name"), createdAt = o.getLong("created"), updatedAt = o.getLong("updated"),
            deleted = o.optBoolean("deleted"),
            removedPositions = if (removed == null) emptySet() else (0 until removed.length()).mapTo(mutableSetOf()) { removed.getInt(it) },
            songs = if (songs == null) emptyList() else (0 until songs.length()).map { j ->
                val s = songs.getJSONObject(j)
                val artists = s.optJSONArray("a")
                SessionSong(
                    id = s.getString("v"), title = s.optString("t"),
                    artists = if (artists == null) emptyList() else (0 until artists.length()).map { k ->
                        val pair = artists.getJSONArray(k)
                        pair.optString(0) to (if (pair.isNull(1)) null else pair.optString(1))
                    },
                    album = s.str("al"), albumId = s.str("ali"), durationS = if (s.has("d")) s.getInt("d") else null,
                    cover = s.str("c"), explicit = s.optBoolean("e"), video = s.optBoolean("vid"), standsFor = s.str("s"),
                )
            },
        )
    }
}

/**
 * Listening sessions saved as playlists (the queue's "Save this session"). Kept on the phone, so
 * they're there offline, and in the user's Google Drive when it's connected ([DriveSync]), so
 * every phone they connect has them. Drive is only asked whether its copy changed (one small
 * request) and downloaded when it did; it's written only after a change here.
 */
class SavedSessions internal constructor(app: Application) {
    private val file = File(app.filesDir, "saved_sessions.json.gz")
    private val prefs = app.getSharedPreferences("saved_sessions", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val all = MutableStateFlow<List<SavedSession>?>(null)

    /** The saved sessions, newest first. */
    val sessions: Flow<List<SavedSession>> = flow {
        all()
        emitAll(all.filterNotNull().map { list -> list.filterNot { it.deleted } })
    }

    /** Called after each change made on this phone, for Drive to be written. */
    @Volatile internal var changed: () -> Unit = {}

    /** Changes made on this phone, counted; Drive has them all when [synced] is this count. */
    internal val changes get() = prefs.getLong(CHANGES, 0)
    private val synced get() = prefs.getLong(SYNCED, -1)
    /** Changes here that Drive doesn't have yet. */
    internal val dirty get() = changes != synced
    /** Drive's version of its copy when this phone last read or wrote it; 0 for none. */
    internal val driveVersion get() = prefs.getLong(DRIVE_VERSION, 0)

    suspend fun all(): List<SavedSession> = lock.withLock { read() }

    suspend fun find(id: String): SavedSession? = all().firstOrNull { it.id == id && !it.deleted }

    /** Saves [songs] as a new session called [name]. */
    suspend fun save(name: String, songs: List<SessionSong>): SavedSession {
        val now = System.currentTimeMillis()
        val session = SavedSession(UUID.randomUUID().toString(), name.trim().ifEmpty { "Listening session" }, now, now, songs)
        change { it + session }
        return session
    }

    suspend fun rename(id: String, name: String) {
        val clean = name.trim().takeIf { it.isNotEmpty() } ?: return
        change { list -> list.map { if (it.id == id && !it.deleted) it.copy(name = clean, updatedAt = System.currentTimeMillis()) else it } }
    }

    suspend fun removeSongs(expected: SavedSession, indices: Set<Int>) {
        change { list ->
            val session = list.firstOrNull { it.id == expected.id && !it.deleted }
            if (session == null || session.songs != expected.songs || session.removedPositions != expected.removedPositions) {
                throw java.io.IOException("This session changed. Select the songs again.")
            }
            list.map {
                if (it.id == expected.id) it.withoutSongs(indices).copy(
                    updatedAt = maxOf(System.currentTimeMillis(), it.updatedAt + 1),
                ) else it
            }
        }
    }

    suspend fun delete(id: String) {
        change { list -> list.map { if (it.id == id) it.copy(songs = emptyList(), deleted = true, updatedAt = System.currentTimeMillis()) else it } }
    }

    /** Drive's copy merged in (not a change of this phone's). */
    internal suspend fun takeIn(drive: List<SavedSession>): List<SavedSession> = lock.withLock {
        val merged = mergeSessions(read(), drive)
        write(merged)
        merged
    }

    /** Drive has this phone's sessions as they were at change [at], in its copy of [version]. */
    internal fun synced(at: Long, version: Long) {
        prefs.edit().putLong(SYNCED, at).putLong(DRIVE_VERSION, version).apply()
    }

    /** Disconnected from Drive: whatever is connected next gets everything. */
    internal fun forgetDrive() {
        prefs.edit().remove(SYNCED).remove(DRIVE_VERSION).apply()
    }

    private suspend fun change(edit: (List<SavedSession>) -> List<SavedSession>) {
        lock.withLock {
            write(mergeSessions(edit(read()), emptyList()))
            prefs.edit().putLong(CHANGES, changes + 1).apply()
        }
        changed()
    }

    private suspend fun read(): List<SavedSession> = all.value ?: withContext(Dispatchers.IO) {
        try { if (file.isFile) decodeSessions(file.readBytes()) else emptyList() }
        catch (e: DriveSync.NewerFile) { throw e }
        catch (_: Exception) { emptyList() }
    }.also { all.value = it }

    private suspend fun write(list: List<SavedSession>) {
        withContext(Dispatchers.IO) {
            // Written beside it, then moved into place: a write cut short leaves the old file whole.
            val next = File(file.path + ".new")
            next.writeBytes(encodeSessions(list))
            if (!next.renameTo(file)) throw java.io.IOException("Couldn't save the session")
        }
        all.value = list
    }

    private companion object {
        const val CHANGES = "changes"
        const val SYNCED = "synced"
        const val DRIVE_VERSION = "drive_version"
    }
}
