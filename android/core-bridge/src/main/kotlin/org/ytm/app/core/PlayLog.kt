package org.ytm.app.core

import android.app.Application
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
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

@Dao
internal interface PlayDao {
    @Insert
    suspend fun insert(row: PlayRow)

    @Query("SELECT * FROM plays WHERE playedAt >= :since ORDER BY playedAt DESC")
    suspend fun since(since: Long): List<PlayRow>

    @Query("SELECT * FROM plays WHERE playedAt >= :since ORDER BY playedAt DESC")
    fun observeSince(since: Long): Flow<List<PlayRow>>

    @Query("SELECT * FROM plays ORDER BY playedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<PlayRow>>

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

    @Query("DELETE FROM jams")
    suspend fun clearJams()

    @Query("DELETE FROM jam_members")
    suspend fun clearMembers()
}

@Database(entities = [PlayRow::class, JamRow::class, JamMemberRow::class], version = 2, exportSchema = false)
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

/** The listening history kept on this phone (never sent anywhere), Jams included. */
class PlayLog internal constructor(app: Application) {
    private val dao = Room.databaseBuilder(app, PlayDatabase::class.java, "plays.db").addMigrations(TO_2).build().plays()

    suspend fun record(row: PlayRow) = withContext(Dispatchers.IO) { dao.insert(row) }

    suspend fun since(since: Long): List<PlayRow> = withContext(Dispatchers.IO) { dao.since(since) }

    fun observeSince(since: Long): Flow<List<PlayRow>> = dao.observeSince(since)

    /** The latest [limit] plays, newest first; a new play shows the moment it's logged. */
    fun observeRecent(limit: Int = 500): Flow<List<PlayRow>> = dao.observeRecent(limit)

    fun observeJamPlays(): Flow<List<PlayRow>> = dao.observeJamPlays()

    fun observeJams(): Flow<List<JamRow>> = dao.observeJams()

    fun observeJamMembers(): Flow<List<JamMemberRow>> = dao.observeMembers()

    suspend fun jamStarted(row: JamRow) = withContext(Dispatchers.IO) { dao.insertJam(row) }

    suspend fun memberJoined(row: JamMemberRow) = withContext(Dispatchers.IO) { dao.insertMember(row) }

    suspend fun memberLeft(jamId: String, memberId: String, at: Long) = withContext(Dispatchers.IO) { dao.memberLeft(jamId, memberId, at) }

    suspend fun jamEnded(jamId: String, at: Long) = withContext(Dispatchers.IO) {
        dao.everyoneLeft(jamId, at)
        dao.endJam(jamId, at)
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        dao.clear()
        dao.clearMembers()
        dao.clearJams()
    }
}
