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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import uniffi.ytm_ffi.Link
import uniffi.ytm_ffi.Thumb
import uniffi.ytm_ffi.Track

/**
 * One listen, kept only on this phone: a song counts once it has played for half its
 * length or four minutes, the rule scrobbling uses. Smart Offline and Replay read these.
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
) {
    fun track() = Track(
        videoId, title, listOf(Link(artist, artistId)), album?.let { Link(it, albumId) },
        (durationMs / 1000).toUInt().takeIf { durationMs > 0 }, cover?.let { listOf(Thumb(it, 0u, 0u)) }.orEmpty(),
        null, null, false, false, false, null,
    )
}

@Dao
internal interface PlayDao {
    @Insert
    suspend fun insert(row: PlayRow)

    @Query("SELECT * FROM plays WHERE playedAt >= :since ORDER BY playedAt DESC")
    suspend fun since(since: Long): List<PlayRow>

    @Query("SELECT * FROM plays WHERE playedAt >= :since ORDER BY playedAt DESC")
    fun observeSince(since: Long): Flow<List<PlayRow>>

    @Query("DELETE FROM plays")
    suspend fun clear()
}

@Database(entities = [PlayRow::class], version = 1, exportSchema = false)
internal abstract class PlayDatabase : RoomDatabase() {
    abstract fun plays(): PlayDao
}

/** The listening history kept on this phone (never sent anywhere). */
class PlayLog internal constructor(app: Application) {
    private val dao = Room.databaseBuilder(app, PlayDatabase::class.java, "plays.db").build().plays()

    suspend fun record(row: PlayRow) = withContext(Dispatchers.IO) { dao.insert(row) }

    suspend fun since(since: Long): List<PlayRow> = withContext(Dispatchers.IO) { dao.since(since) }

    fun observeSince(since: Long): Flow<List<PlayRow>> = dao.observeSince(since)

    suspend fun clear() = withContext(Dispatchers.IO) { dao.clear() }
}
