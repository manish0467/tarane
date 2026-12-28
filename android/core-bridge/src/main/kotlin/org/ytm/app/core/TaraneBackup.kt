package org.ytm.app.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Summary of items included in an export or applied during a restore.
 */
data class BackupSummary(
    val preferencesIncluded: Boolean = false,
    val playsCount: Int = 0,
    val bookmarksCount: Int = 0,
    val lyricsOffsetsCount: Int = 0,
    val customCoversCount: Int = 0,
    val sessionsCount: Int = 0,
) {
    fun describe(verb: String): String {
        val parts = buildList {
            if (preferencesIncluded) add("settings & EQ/DSP")
            if (playsCount > 0) add("$playsCount play${if (playsCount == 1) "" else "s"}")
            if (bookmarksCount > 0) add("$bookmarksCount bookmark${if (bookmarksCount == 1) "" else "s"}")
            if (lyricsOffsetsCount > 0) add("$lyricsOffsetsCount lyrics nudge${if (lyricsOffsetsCount == 1) "" else "s"}")
            if (customCoversCount > 0) add("$customCoversCount custom cover${if (customCoversCount == 1) "" else "s"}")
            if (sessionsCount > 0) add("$sessionsCount saved session${if (sessionsCount == 1) "" else "s"}")
        }
        return if (parts.isEmpty()) "$verb backup (no changes needed)."
        else "$verb ${parts.joinToString(", ")}."
    }
}

/**
 * One-tap portable Backup & Restore for Tarane (ZIP or plain JSON).
 *
 * Includes:
 * - Playback & appearance preferences, 10-band EQ curves (global & per-device), DSP presets, per-playlist speeds
 * - Play history & Jam stats (which also power Smart Auto-Playlists)
 * - Per-track A–B timestamped bookmarks & synced lyrics timing nudges
 * - Custom playlist & session covers
 * - Saved listening sessions
 *
 * Never exports OAuth tokens, cookies, Discord tokens, or AI API keys.
 */
object TaraneBackup {
    const val FORMAT_VERSION = 2
    const val ZIP_ENTRY_NAME = "tarane-backup.json"
    const val MAX_UNCOMPRESSED_BYTES = 16 * 1024 * 1024 // 16 MB safety guard against zip bombs

    suspend fun exportJson(music: MusicRepository): Pair<String, BackupSummary> = withContext(Dispatchers.IO) {
        val settingsRoot = JSONObject(music.settings.exportPreferences())
        val playSnapshot = music.plays.snapshot()
        val trackExtras = music.trackExtras.exportJson()
        val coversMap = music.playlistCovers.covers.value
        val coversObj = JSONObject(encodePlaylistCoversJson(coversMap))
        val savedSessions = runCatching { music.sessions.all() }.getOrDefault(emptyList())

        val root = JSONObject()
            .put("app", "Tarane")
            .put("version", FORMAT_VERSION)
            .put("exportedAt", System.currentTimeMillis())
            .put("preferences", settingsRoot.optJSONObject("preferences") ?: JSONObject())
            .put("playHistory", encodePlaySnapshotJson(playSnapshot))
            .put("trackExtras", trackExtras)
            .put("playlistCovers", coversObj)
            .put("savedSessions", encodeSavedSessionsJson(savedSessions))

        val bookmarkTotal = music.trackExtras.bookmarks.value.values.sumOf { it.size }
        val offsetTotal = music.trackExtras.lyricsOffsets.value.size
        val summary = BackupSummary(
            preferencesIncluded = true,
            playsCount = playSnapshot.plays.size,
            bookmarksCount = bookmarkTotal,
            lyricsOffsetsCount = offsetTotal,
            customCoversCount = coversMap.size,
            sessionsCount = savedSessions.count { !it.deleted },
        )
        root.toString(2) to summary
    }

    suspend fun exportZip(music: MusicRepository): Pair<ByteArray, BackupSummary> = withContext(Dispatchers.IO) {
        val (json, summary) = exportJson(music)
        zipBackupJson(json) to summary
    }

    /**
     * Restores from either a `.zip` backup archive, a full v2 `.json` backup, or a legacy v1
     * `tarane-settings.json` preferences-only file. Merges play history, bookmarks, covers, and
     * saved sessions without wiping existing local records.
     */
    suspend fun restore(music: MusicRepository, rawBytes: ByteArray): BackupSummary = withContext(Dispatchers.IO) {
        val jsonText = unzipOrReadBackupJson(rawBytes)
        val root = JSONObject(jsonText)
        val version = root.optInt("version", 0)
        require(version == 1 || version == FORMAT_VERSION) {
            "This Tarane backup version ($version) isn't supported."
        }

        // 1. Preferences, EQ curves, DSP presets, and per-playlist speed/pitch overrides
        val prefsObj = root.optJSONObject("preferences")
        var prefsApplied = false
        if (prefsObj != null) {
            val wrapped = JSONObject().put("version", 1).put("preferences", prefsObj).toString()
            music.settings.importPreferences(wrapped)
            prefsApplied = true
        }

        if (version == 1) {
            return@withContext BackupSummary(preferencesIncluded = prefsApplied)
        }

        // 2. Play history & Jam stats (powers Smart Auto-Playlists & Replay)
        var addedPlays = 0
        root.optJSONObject("playHistory")?.let { historyObj ->
            val incoming = decodePlaySnapshotJson(historyObj)
            val local = music.plays.snapshot()
            val merged = mergeSnapshots(local, incoming)
            val changes = changesFor(local, merged)
            if (!changes.isEmpty) {
                music.plays.apply(changes)
                addedPlays = changes.plays.size
            }
        }

        // 3. Per-track A–B bookmarks and synced lyrics timing nudges
        var addedBookmarks = 0
        var appliedOffsets = 0
        root.optJSONObject("trackExtras")?.let { extrasObj ->
            val (bm, off) = music.trackExtras.importJson(extrasObj)
            addedBookmarks = bm
            appliedOffsets = off
        }

        // 4. Custom playlist & session covers
        var restoredCovers = 0
        root.optJSONObject("playlistCovers")?.let { coversObj ->
            val parsed = parsePlaylistCoversJson(coversObj.toString())
            restoredCovers = music.playlistCovers.importAll(parsed)
        }

        // 5. Saved listening sessions
        var restoredSessions = 0
        root.optJSONArray("savedSessions")?.let { sessionsArr ->
            val incoming = decodeSavedSessionsJson(sessionsArr)
            if (incoming.isNotEmpty()) {
                val existingIds = runCatching { music.sessions.all().mapTo(HashSet()) { it.id } }.getOrDefault(emptySet())
                music.sessions.takeIn(incoming)
                restoredSessions = incoming.count { !it.deleted && it.id !in existingIds }
            }
        }

        BackupSummary(
            preferencesIncluded = prefsApplied,
            playsCount = addedPlays,
            bookmarksCount = addedBookmarks,
            lyricsOffsetsCount = appliedOffsets,
            customCoversCount = restoredCovers,
            sessionsCount = restoredSessions,
        )
    }
}

internal fun zipBackupJson(json: String): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        zip.putNextEntry(ZipEntry(TaraneBackup.ZIP_ENTRY_NAME))
        zip.write(json.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }
    return out.toByteArray()
}

internal fun unzipOrReadBackupJson(rawBytes: ByteArray): String {
    require(rawBytes.isNotEmpty()) { "This backup file is empty." }
    val isZip = rawBytes.size >= 4 &&
        rawBytes[0] == 0x50.toByte() &&
        rawBytes[1] == 0x4B.toByte() &&
        rawBytes[2] == 0x03.toByte() &&
        rawBytes[3] == 0x04.toByte()
    if (!isZip) {
        require(rawBytes.size <= TaraneBackup.MAX_UNCOMPRESSED_BYTES) { "This backup file is too large." }
        return rawBytes.decodeToString()
    }
    ZipInputStream(ByteArrayInputStream(rawBytes)).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            if (!entry.isDirectory && entry.name.endsWith(".json", ignoreCase = true)) {
                val buf = ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = zip.read(chunk)
                    if (read <= 0) break
                    total += read
                    require(total <= TaraneBackup.MAX_UNCOMPRESSED_BYTES) { "This backup archive is too large." }
                    buf.write(chunk, 0, read)
                }
                return buf.toByteArray().decodeToString()
            }
        }
    }
    throw IllegalArgumentException("No JSON backup found inside this ZIP archive.")
}

internal fun encodePlaySnapshotJson(snapshot: PlaySnapshot): JSONObject {
    val playsArr = JSONArray()
    snapshot.plays.forEach { p ->
        playsArr.put(
            JSONObject()
                .put("v", p.videoId)
                .put("t", p.title)
                .put("a", p.artist)
                .put("aid", p.artistId ?: JSONObject.NULL)
                .put("al", p.album ?: JSONObject.NULL)
                .put("alid", p.albumId ?: JSONObject.NULL)
                .put("c", p.cover ?: JSONObject.NULL)
                .put("d", p.durationMs)
                .put("at", p.playedAt)
                .put("ms", p.listenedMs)
                .put("j", p.jamId ?: JSONObject.NULL)
                .put("by", p.addedBy ?: JSONObject.NULL),
        )
    }
    val jamsArr = JSONArray()
    snapshot.jams.forEach { j ->
        jamsArr.put(
            JSONObject()
                .put("id", j.id)
                .put("code", j.code)
                .put("host", j.host)
                .put("s", j.startedAt)
                .put("e", j.endedAt ?: JSONObject.NULL),
        )
    }
    val membersArr = JSONArray()
    snapshot.members.forEach { m ->
        membersArr.put(
            JSONObject()
                .put("j", m.jamId)
                .put("m", m.memberId)
                .put("n", m.name)
                .put("y", m.you)
                .put("in", m.joinedAt)
                .put("out", m.leftAt ?: JSONObject.NULL),
        )
    }
    val reactionsArr = JSONArray()
    snapshot.reactions.forEach { r ->
        reactionsArr.put(
            JSONObject()
                .put("j", r.jamId)
                .put("v", r.videoId ?: JSONObject.NULL)
                .put("e", r.emoji)
                .put("n", r.name)
                .put("y", r.you)
                .put("at", r.at),
        )
    }
    val votesArr = JSONArray()
    snapshot.votes.forEach { v ->
        votesArr.put(
            JSONObject()
                .put("j", v.jamId)
                .put("v", v.videoId)
                .put("u", v.up)
                .put("d", v.down),
        )
    }
    return JSONObject()
        .put("clearedAt", snapshot.clearedAt)
        .put("plays", playsArr)
        .put("jams", jamsArr)
        .put("members", membersArr)
        .put("reactions", reactionsArr)
        .put("votes", votesArr)
}

internal fun decodePlaySnapshotJson(root: JSONObject): PlaySnapshot {
    fun JSONObject.optNullableString(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

    fun JSONObject.optNullableLong(key: String): Long? =
        if (isNull(key)) null else optLong(key)

    val plays = buildList {
        val arr = root.optJSONArray("plays") ?: return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val vid = o.optString("v").takeIf { it.isNotBlank() } ?: continue
            add(
                PlayRow(
                    id = 0,
                    videoId = vid,
                    title = o.optString("t"),
                    artist = o.optString("a"),
                    artistId = o.optNullableString("aid"),
                    album = o.optNullableString("al"),
                    albumId = o.optNullableString("alid"),
                    cover = o.optNullableString("c"),
                    durationMs = o.optLong("d", 0L).coerceAtLeast(0L),
                    playedAt = o.optLong("at", 0L).coerceAtLeast(0L),
                    listenedMs = o.optLong("ms", 0L).coerceAtLeast(0L),
                    jamId = o.optNullableString("j"),
                    addedBy = o.optNullableString("by"),
                ),
            )
        }
    }
    val jams = buildList {
        val arr = root.optJSONArray("jams") ?: return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
            add(
                JamRow(
                    id = id,
                    code = o.optString("code"),
                    host = o.optBoolean("host", false),
                    startedAt = o.optLong("s", 0L),
                    endedAt = o.optNullableLong("e"),
                ),
            )
        }
    }
    val members = buildList {
        val arr = root.optJSONArray("members") ?: return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val jamId = o.optString("j").takeIf { it.isNotBlank() } ?: continue
            val memberId = o.optString("m").takeIf { it.isNotBlank() } ?: continue
            add(
                JamMemberRow(
                    id = 0,
                    jamId = jamId,
                    memberId = memberId,
                    name = o.optString("n"),
                    you = o.optBoolean("y", false),
                    joinedAt = o.optLong("in", 0L),
                    leftAt = o.optNullableLong("out"),
                ),
            )
        }
    }
    val reactions = buildList {
        val arr = root.optJSONArray("reactions") ?: return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val jamId = o.optString("j").takeIf { it.isNotBlank() } ?: continue
            add(
                JamReactionRow(
                    id = 0,
                    jamId = jamId,
                    videoId = o.optNullableString("v"),
                    emoji = o.optString("e"),
                    name = o.optString("n"),
                    you = o.optBoolean("y", false),
                    at = o.optLong("at", 0L),
                ),
            )
        }
    }
    val votes = buildList {
        val arr = root.optJSONArray("votes") ?: return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val jamId = o.optString("j").takeIf { it.isNotBlank() } ?: continue
            val videoId = o.optString("v").takeIf { it.isNotBlank() } ?: continue
            add(JamVoteRow(jamId = jamId, videoId = videoId, up = o.optInt("u", 0), down = o.optInt("d", 0)))
        }
    }
    return PlaySnapshot(
        clearedAt = root.optLong("clearedAt", 0L).coerceAtLeast(0L),
        plays = plays,
        jams = jams,
        members = members,
        reactions = reactions,
        votes = votes,
    )
}

internal fun encodeSavedSessionsJson(sessions: List<SavedSession>): JSONArray {
    val list = JSONArray()
    for (s in sessions) {
        val o = JSONObject().put("id", s.id).put("created", s.createdAt).put("updated", s.updatedAt)
        if (s.deleted) {
            o.put("deleted", true)
        } else {
            o.put("name", s.name)
            if (s.removedPositions.isNotEmpty()) o.put("removed", JSONArray(s.removedPositions.sorted()))
            o.put("songs", JSONArray().apply {
                for (song in s.songs) {
                    put(JSONObject().apply {
                        put("v", song.id)
                        put("t", song.title)
                        put("a", JSONArray().apply {
                            song.artists.forEach { (name, id) -> put(JSONArray().put(name).put(id ?: JSONObject.NULL)) }
                        })
                        song.album?.let { put("al", it) }
                        song.albumId?.let { put("ali", it) }
                        song.durationS?.let { put("d", it) }
                        song.cover?.let { put("c", it) }
                        if (song.explicit) put("e", true)
                        if (song.video) put("vid", true)
                        song.standsFor?.let { put("s", it) }
                    })
                }
            })
        }
        list.put(o)
    }
    return list
}

internal fun decodeSavedSessionsJson(arr: JSONArray): List<SavedSession> = buildList {
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
        val created = o.optLong("created", 0L)
        val updated = o.optLong("updated", created)
        if (o.optBoolean("deleted", false)) {
            add(SavedSession(id, "", created, updated, deleted = true))
            continue
        }
        val removed = buildSet {
            val r = o.optJSONArray("removed") ?: return@buildSet
            for (j in 0 until r.length()) add(r.optInt(j))
        }
        val songs = buildList {
            val sArr = o.optJSONArray("songs") ?: return@buildList
            for (j in 0 until sArr.length()) {
                val s = sArr.optJSONObject(j) ?: continue
                val vid = s.optString("v").takeIf { it.isNotBlank() } ?: continue
                val artists = buildList {
                    val aArr = s.optJSONArray("a") ?: return@buildList
                    for (k in 0 until aArr.length()) {
                        val pair = aArr.optJSONArray(k) ?: continue
                        val name = pair.optString(0)
                        val cid = if (pair.isNull(1)) null else pair.optString(1).takeIf { it.isNotEmpty() }
                        add(name to cid)
                    }
                }
                add(
                    SessionSong(
                        id = vid,
                        title = s.optString("t"),
                        artists = artists,
                        album = if (s.isNull("al")) null else s.optString("al").takeIf { it.isNotEmpty() },
                        albumId = if (s.isNull("ali")) null else s.optString("ali").takeIf { it.isNotEmpty() },
                        durationS = if (s.has("d") && !s.isNull("d")) s.optInt("d") else null,
                        cover = if (s.isNull("c")) null else s.optString("c").takeIf { it.isNotEmpty() },
                        explicit = s.optBoolean("e", false),
                        video = s.optBoolean("vid", false),
                        standsFor = if (s.isNull("s")) null else s.optString("s").takeIf { it.isNotEmpty() },
                    ),
                )
            }
        }
        add(
            SavedSession(
                id = id,
                name = o.optString("name", "Listening session"),
                createdAt = created,
                updatedAt = updated,
                songs = songs,
                deleted = false,
                removedPositions = removed,
            ),
        )
    }
}
