package org.ytm.app.core

import android.app.Application
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import uniffi.ytm_ffi.Link
import uniffi.ytm_ffi.Thumb
import uniffi.ytm_ffi.Track

/**
 * One listen, kept only on this phone: a song counts once it has played for half its
 * length or four minutes, the rule scrobbling uses. Smart Offline, Replay and History read these.
 */
@Entity(tableName = "plays", indices = [Index("videoId"), Index("playedAt")])
data class PlayRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val videoId: String,
    val title: String,
    val artist: String,
    val artistId: String?,
    val album: String?,
    val albumId: String?,
    val cover: String?,
    val durationMs: Long,
    /** When the listen started (epoch ms). */
    val playedAt: Long,
    /** How much of it was actually heard. */
    val listenedMs: Long,
    /** The Jam ([JamRow.id]) it was heard in, or null when it played on its own. */
    val jamId: String? = null,
    /** In a Jam, who put it in the queue (null for the host's own queue). */
    val addedBy: String? = null,
) {
    fun track() = Track(
        videoId, title, listOf(Link(artist, artistId)), album?.let { Link(it, albumId) },
        (durationMs / 1000).toUInt().takeIf { durationMs > 0 }, cover?.let { listOf(Thumb(it, 0u, 0u)) }.orEmpty(),
        null, null, false, false, false, null,
    )
}

/** One Jam this phone was in, as host or guest. */
@Entity(tableName = "jams", indices = [Index("startedAt")])
data class JamRow(
    @PrimaryKey val id: String,
    val code: String,
    /** Whether this phone hosted it. */
    val host: Boolean,
    val startedAt: Long,
    /** When this phone left it; null while it's on, or when the app was stopped in it (see [JamStats.end]). */
    val endedAt: Long?,
)

/** A stretch of time someone (this phone included, [you]) was in a Jam. Rejoining opens a new stretch. */
@Entity(tableName = "jam_members", indices = [Index("jamId")])
data class JamMemberRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val jamId: String,
    val memberId: String,
    val name: String,
    val you: Boolean,
    val joinedAt: Long,
    val leftAt: Long?,
)

/** A reaction sent in a Jam (by this phone when [you]), and the song it was sent during. */
@Entity(tableName = "jam_reactions", indices = [Index("jamId")])
data class JamReactionRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val jamId: String,
    val videoId: String?,
    val emoji: String,
    val name: String,
    val you: Boolean,
    val at: Long,
)

/** A song's latest votes in a Jam: how many up and down from those in the room. */
@Entity(tableName = "jam_votes", primaryKeys = ["jamId", "videoId"])
data class JamVoteRow(val jamId: String, val videoId: String, val up: Int, val down: Int)

/** Lightweight aggregate totals for listening activity without loading every [PlayRow] into RAM. */
data class PlaySummary(
    val plays: Int = 0,
    val totalMs: Long = 0L,
)

@Dao
internal interface PlayDao {
    @Insert
    suspend fun insert(row: PlayRow)

    @Query("SELECT * FROM plays WHERE playedAt >= :since ORDER BY playedAt DESC")
    suspend fun since(since: Long): List<PlayRow>

    @Query("SELECT * FROM plays WHERE playedAt >= :since ORDER BY playedAt DESC")
    fun observeSince(since: Long): Flow<List<PlayRow>>

    @Query("SELECT * FROM plays WHERE playedAt >= :from AND playedAt < :until ORDER BY playedAt")
    suspend fun between(from: Long, until: Long): List<PlayRow>

    @Query("SELECT * FROM plays ORDER BY playedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<PlayRow>>

    @Query("SELECT COUNT(*) AS plays, COALESCE(SUM(listenedMs), 0) AS totalMs FROM plays")
    fun observeSummary(): Flow<PlaySummary>

    @Query(
        """
        SELECT p.* FROM plays p
        INNER JOIN (
            SELECT videoId, COUNT(*) AS cnt, SUM(listenedMs) AS totalMs, MAX(playedAt) AS lastAt
            FROM plays
            GROUP BY videoId
            ORDER BY cnt DESC, totalMs DESC, lastAt DESC
            LIMIT :limit
        ) g ON p.videoId = g.videoId AND p.playedAt = g.lastAt
        GROUP BY p.videoId
        ORDER BY g.cnt DESC, g.totalMs DESC, g.lastAt DESC
        """,
    )
    fun observeMostPlayed(limit: Int): Flow<List<PlayRow>>

    @Query(
        """
        SELECT p.* FROM plays p
        INNER JOIN (
            SELECT videoId, COUNT(*) AS cnt, MAX(playedAt) AS lastAt
            FROM plays
            GROUP BY videoId
            HAVING cnt >= 2 AND lastAt < :cutoffMs
            ORDER BY cnt DESC, lastAt ASC
            LIMIT :limit
        ) g ON p.videoId = g.videoId AND p.playedAt = g.lastAt
        GROUP BY p.videoId
        ORDER BY g.cnt DESC, g.lastAt ASC
        """,
    )
    fun observeForgottenFavorites(cutoffMs: Long, limit: Int): Flow<List<PlayRow>>

    @Query(
        """
        SELECT p.* FROM plays p
        INNER JOIN (
            SELECT videoId, COUNT(*) AS cnt, MAX(playedAt) AS lastAt
            FROM plays
            GROUP BY videoId
            HAVING cnt >= 2
            ORDER BY cnt DESC, lastAt ASC
            LIMIT :limit
        ) g ON p.videoId = g.videoId AND p.playedAt = g.lastAt
        GROUP BY p.videoId
        ORDER BY g.cnt DESC, g.lastAt ASC
        """,
    )
    fun observeFrequentTracks(limit: Int): Flow<List<PlayRow>>

    @Query(
        """
        SELECT p.* FROM plays p
        INNER JOIN (
            SELECT videoId, MIN(playedAt) AS firstAt, MAX(playedAt) AS lastAt
            FROM plays
            GROUP BY videoId
            ORDER BY firstAt DESC
            LIMIT :limit
        ) g ON p.videoId = g.videoId AND p.playedAt = g.lastAt
        GROUP BY p.videoId
        ORDER BY g.firstAt DESC
        """,
    )
    fun observeRecentlyAdded(limit: Int): Flow<List<PlayRow>>

    @Query(
        """
        SELECT p.* FROM plays p
        INNER JOIN (
            SELECT videoId, MAX(playedAt) AS lastAt
            FROM plays
            GROUP BY videoId
            ORDER BY lastAt DESC
            LIMIT :limit
        ) g ON p.videoId = g.videoId AND p.playedAt = g.lastAt
        GROUP BY p.videoId
        ORDER BY g.lastAt DESC
        """,
    )
    fun observeLatestPerVideo(limit: Int): Flow<List<PlayRow>>

    @Query("SELECT * FROM plays WHERE jamId IS NOT NULL ORDER BY playedAt DESC")
    fun observeJamPlays(): Flow<List<PlayRow>>

    @Query("DELETE FROM plays")
    suspend fun clear()

    @Insert
    suspend fun insertJam(row: JamRow)

    @Query("UPDATE jams SET endedAt = :at WHERE id = :id AND endedAt IS NULL")
    suspend fun endJam(id: String, at: Long)

    @Insert
    suspend fun insertMember(row: JamMemberRow)

    @Query("UPDATE jam_members SET leftAt = :at WHERE jamId = :jamId AND memberId = :memberId AND leftAt IS NULL")
    suspend fun memberLeft(jamId: String, memberId: String, at: Long)

    @Query("UPDATE jam_members SET leftAt = :at WHERE jamId = :jamId AND leftAt IS NULL")
    suspend fun everyoneLeft(jamId: String, at: Long)

    @Query("SELECT * FROM jams ORDER BY startedAt DESC")
    fun observeJams(): Flow<List<JamRow>>

    @Query("SELECT * FROM jam_members ORDER BY joinedAt")
    fun observeMembers(): Flow<List<JamMemberRow>>

    @Insert
    suspend fun insertReaction(row: JamReactionRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putVotes(row: JamVoteRow)

    @Query("SELECT * FROM jam_reactions ORDER BY at")
    fun observeReactions(): Flow<List<JamReactionRow>>

    @Query("SELECT * FROM jam_votes")
    fun observeVotes(): Flow<List<JamVoteRow>>

    @Query("DELETE FROM jam_reactions")
    suspend fun clearReactions()

    @Query("DELETE FROM jam_votes")
    suspend fun clearVotes()

    @Query("DELETE FROM jams")
    suspend fun clearJams()

    // For syncing with other phones (PlaySync, DriveSync).
    @Query("SELECT * FROM plays")
    suspend fun allPlays(): List<PlayRow>

    @Query("SELECT * FROM jams")
    suspend fun allJams(): List<JamRow>

    @Query("SELECT * FROM jam_members")
    suspend fun allMembers(): List<JamMemberRow>

    @Query("SELECT * FROM jam_reactions")
    suspend fun allReactions(): List<JamReactionRow>

    @Query("SELECT * FROM jam_votes")
    suspend fun allVotes(): List<JamVoteRow>

    @Insert
    suspend fun insertPlays(rows: List<PlayRow>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertJams(rows: List<JamRow>)

    @Insert
    suspend fun insertMembers(rows: List<JamMemberRow>)

    @Insert
    suspend fun insertReactions(rows: List<JamReactionRow>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAllVotes(rows: List<JamVoteRow>)

    @Query("UPDATE jam_members SET leftAt = :at WHERE jamId = :jamId AND memberId = :memberId AND joinedAt = :joinedAt AND leftAt IS NULL")
    suspend fun memberLeftAt(jamId: String, memberId: String, joinedAt: Long, at: Long)

    @Query("DELETE FROM plays WHERE playedAt < :before")
    suspend fun clearPlaysBefore(before: Long)

    @Query("DELETE FROM jams WHERE startedAt < :before")
    suspend fun clearJamsBefore(before: Long)

    @Query("DELETE FROM jam_members WHERE joinedAt < :before OR jamId NOT IN (SELECT id FROM jams)")
    suspend fun clearMembersBefore(before: Long)

    @Query("DELETE FROM jam_reactions WHERE at < :before OR jamId NOT IN (SELECT id FROM jams)")
    suspend fun clearReactionsBefore(before: Long)

    @Query("DELETE FROM jam_votes WHERE jamId NOT IN (SELECT id FROM jams)")
    suspend fun clearOrphanVotes()

    @Query("DELETE FROM jam_members")
    suspend fun clearMembers()
}

@Database(entities = [PlayRow::class, JamRow::class, JamMemberRow::class, JamReactionRow::class, JamVoteRow::class], version = 3, exportSchema = false)
internal abstract class PlayDatabase : RoomDatabase() {
    abstract fun plays(): PlayDao
}

/** Version 2: plays remember their Jam, and Jams and who was in them are kept. */
private val TO_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE plays ADD COLUMN jamId TEXT")
        db.execSQL("ALTER TABLE plays ADD COLUMN addedBy TEXT")
        db.execSQL("CREATE TABLE IF NOT EXISTS jams (id TEXT NOT NULL, code TEXT NOT NULL, host INTEGER NOT NULL, " +
            "startedAt INTEGER NOT NULL, endedAt INTEGER, PRIMARY KEY(id))")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_jams_startedAt ON jams (startedAt)")
        db.execSQL("CREATE TABLE IF NOT EXISTS jam_members (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, jamId TEXT NOT NULL, " +
            "memberId TEXT NOT NULL, name TEXT NOT NULL, you INTEGER NOT NULL, joinedAt INTEGER NOT NULL, leftAt INTEGER)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_jam_members_jamId ON jam_members (jamId)")
    }
}

/** Version 3: Jam reactions, and the votes songs got. */
private val TO_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS jam_reactions (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, jamId TEXT NOT NULL, " +
            "videoId TEXT, emoji TEXT NOT NULL, name TEXT NOT NULL, you INTEGER NOT NULL, at INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_jam_reactions_jamId ON jam_reactions (jamId)")
        db.execSQL("CREATE TABLE IF NOT EXISTS jam_votes (jamId TEXT NOT NULL, videoId TEXT NOT NULL, up INTEGER NOT NULL, " +
            "down INTEGER NOT NULL, PRIMARY KEY(jamId, videoId))")
    }
}

/**
 * The listening history kept on this phone, Jams included. It leaves the phone only in Android's
 * backup, and to the user's own Google Drive when they connect it (DriveSync).
 */
class PlayLog internal constructor(app: Application) {
    private val dao = Room.databaseBuilder(app, PlayDatabase::class.java, "plays.db").addMigrations(TO_2, TO_3).build().plays()
    private val prefs = app.getSharedPreferences("play_log", android.content.Context.MODE_PRIVATE)

    /** When this phone's history was last cleared (here, or by a synced phone); 0 if never. */
    val clearedAt get() = prefs.getLong(CLEARED_AT, 0L)

    /** Everything, for syncing. */
    suspend fun snapshot(): PlaySnapshot = withContext(Dispatchers.IO) {
        PlaySnapshot(clearedAt, dao.allPlays(), dao.allJams(), dao.allMembers(), dao.allReactions(), dao.allVotes())
    }

    /** Takes in what synced phones had that this one didn't (see [changesFor]). */
    suspend fun apply(changes: PlayChanges) = withContext(Dispatchers.IO) {
        changes.clearBefore?.let { before ->
            dao.clearPlaysBefore(before)
            dao.clearJamsBefore(before)
            dao.clearMembersBefore(before)
            dao.clearReactionsBefore(before)
            dao.clearOrphanVotes()
            prefs.edit().putLong(CLEARED_AT, before).apply()
        }
        if (changes.plays.isNotEmpty()) dao.insertPlays(changes.plays)
        if (changes.jams.isNotEmpty()) dao.insertJams(changes.jams)
        changes.jamEnds.forEach { (id, at) -> dao.endJam(id, at) }
        if (changes.members.isNotEmpty()) dao.insertMembers(changes.members)
        changes.memberLeaves.forEach { dao.memberLeftAt(it.jamId, it.memberId, it.joinedAt, it.leftAt ?: return@forEach) }
        if (changes.reactions.isNotEmpty()) dao.insertReactions(changes.reactions)
        if (changes.votes.isNotEmpty()) dao.putAllVotes(changes.votes)
    }

    suspend fun record(row: PlayRow) = withContext(Dispatchers.IO) { dao.insert(row) }

    suspend fun since(since: Long): List<PlayRow> = withContext(Dispatchers.IO) { dao.since(since) }

    fun observeSince(since: Long): Flow<List<PlayRow>> = dao.observeSince(since)

    /** Plays that started from [from] up to [until] (epoch ms), oldest first. */
    suspend fun between(from: Long, until: Long): List<PlayRow> = withContext(Dispatchers.IO) { dao.between(from, until) }

    /** The latest [limit] plays, newest first; a new play shows the moment it's logged. */
    fun observeRecent(limit: Int = 500): Flow<List<PlayRow>> = dao.observeRecent(limit)

    /** Lightweight total play count and listened duration computed directly in SQLite. */
    fun observeSummary(): Flow<PlaySummary> = dao.observeSummary()

    /** Latest unique play row per song, newest first — bounded for O(1) RAM. */
    fun observeLatestPerVideo(limit: Int = 500): Flow<List<PlayRow>> = dao.observeLatestPerVideo(limit)

    /** SQLite-backed Smart Playlist query returning at most [limit] tracks without loading full history. */
    fun observeSmartPlaylist(
        kind: SmartPlaylistKind,
        offlineTracks: Flow<List<Track>>,
        limit: Int = 50,
    ): Flow<List<Track>> = when (kind) {
        SmartPlaylistKind.OFFLINE_READY -> offlineTracks.map { tracks -> tracks.distinctBy { it.id }.take(limit) }
        SmartPlaylistKind.MOST_PLAYED -> dao.observeMostPlayed(limit).map { rows -> rows.map { it.track() } }
        SmartPlaylistKind.FORGOTTEN_FAVORITES -> {
            val cutoff = System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L
            combine(dao.observeForgottenFavorites(cutoff, limit), dao.observeFrequentTracks(limit)) { stale, frequent ->
                (if (stale.isNotEmpty()) stale else frequent).map { it.track() }
            }
        }
        SmartPlaylistKind.RECENTLY_ADDED -> dao.observeRecentlyAdded(limit).map { rows -> rows.map { it.track() } }
    }

    fun observeJamPlays(): Flow<List<PlayRow>> = dao.observeJamPlays()

    fun observeJams(): Flow<List<JamRow>> = dao.observeJams()

    fun observeJamMembers(): Flow<List<JamMemberRow>> = dao.observeMembers()

    suspend fun jamStarted(row: JamRow) = withContext(Dispatchers.IO) { dao.insertJam(row) }

    suspend fun memberJoined(row: JamMemberRow) = withContext(Dispatchers.IO) { dao.insertMember(row) }

    suspend fun memberLeft(jamId: String, memberId: String, at: Long) = withContext(Dispatchers.IO) { dao.memberLeft(jamId, memberId, at) }

    suspend fun reacted(row: JamReactionRow) = withContext(Dispatchers.IO) { dao.insertReaction(row) }

    suspend fun voted(row: JamVoteRow) = withContext(Dispatchers.IO) { dao.putVotes(row) }

    fun observeJamReactions(): Flow<List<JamReactionRow>> = dao.observeReactions()

    fun observeJamVotes(): Flow<List<JamVoteRow>> = dao.observeVotes()

    suspend fun jamEnded(jamId: String, at: Long) = withContext(Dispatchers.IO) {
        dao.everyoneLeft(jamId, at)
        dao.endJam(jamId, at)
    }

    /** Clears the history, here and, at the next sync, on synced phones too. */
    suspend fun clear() = withContext(Dispatchers.IO) {
        prefs.edit().putLong(CLEARED_AT, System.currentTimeMillis()).apply()
        dao.clear()
        dao.clearMembers()
        dao.clearReactions()
        dao.clearVotes()
        dao.clearJams()
    }
}

private const val CLEARED_AT = "cleared_at"
