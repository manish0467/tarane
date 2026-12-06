package org.ytm.app.core

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import uniffi.ytm_ffi.Link
import uniffi.ytm_ffi.Thumb
import uniffi.ytm_ffi.Track
import java.util.UUID

/** PAUSED: held back by you until resumed; the worker passes it over. */
enum class DownloadStatus { QUEUED, RUNNING, DONE, FAILED, PAUSED }

@Entity(tableName = "downloads")
data class DownloadRow(
    @PrimaryKey val videoId: String,
    val title: String,
    val artistsJson: String,
    val album: String?,
    val cover: String?,
    val duration: Long?,
    val trackNumber: Int?,
    val explicit: Boolean,
    val shared: Boolean,
    val attempt: String = UUID.randomUUID().toString(),
    val queuedAt: Long = System.currentTimeMillis(),
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val completed: Long = 0,
    val total: Long? = null,
    val uri: String? = null,
    val loudness: Float? = null,
    val error: String? = null,
    /** Kept by Smart Offline, which may remove it again; false once you download it yourself. */
    val smart: Boolean = false,
    /** YouTube Music no longer has the song (removed, or its licence ended), as of the last check. */
    val unavailable: Boolean = false,
) {
    fun track(): Track {
        val names = JSONArray(artistsJson)
        return Track(
            videoId, title, List(names.length()) { Link(names.getString(it), null) },
            album?.let { Link(it, null) }, duration?.toUInt(),
            cover?.let { listOf(Thumb(it, 0u, 0u)) }.orEmpty(), trackNumber?.toUShort(),
            null, false, false, explicit, null,
        )
    }

    companion object {
        fun from(track: Track, shared: Boolean, smart: Boolean = false) = DownloadRow(
            track.id, track.title, JSONArray(track.artists.map { it.name }).toString(),
            track.album?.name, Covers.url(track.thumbs, Covers.LARGE), track.duration?.toLong(),
            track.trackNr?.toInt(), track.explicit, shared, smart = smart,
        )
    }
}

@Dao
internal interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY queuedAt, rowid")
    fun observe(): Flow<List<DownloadRow>>

    @Query("SELECT * FROM downloads WHERE videoId = :id")
    suspend fun find(id: String): DownloadRow?

    @Query("SELECT * FROM downloads WHERE status IN ('QUEUED', 'RUNNING') ORDER BY queuedAt, rowid LIMIT 1")
    suspend fun next(): DownloadRow?

    /** The next download nobody is on yet (the worker's lanes each take one). */
    @Query("SELECT * FROM downloads WHERE status = 'QUEUED' ORDER BY queuedAt, rowid LIMIT 1")
    suspend fun nextQueued(): DownloadRow?

    /** Downloads left running when the app was stopped go back in line. */
    @Query("UPDATE downloads SET status = 'QUEUED' WHERE status = 'RUNNING'")
    suspend fun requeueRunning()

    @Query("SELECT COUNT(*) FROM downloads WHERE status IN ('QUEUED', 'RUNNING')")
    suspend fun pending(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(rows: List<DownloadRow>)

    @Update
    suspend fun update(row: DownloadRow)

    @Delete
    suspend fun delete(row: DownloadRow)

    @Query("UPDATE downloads SET smart = 0 WHERE videoId IN (:ids)")
    suspend fun keep(ids: List<String>)

    @Query("SELECT * FROM downloads")
    suspend fun all(): List<DownloadRow>

    @Query("SELECT * FROM downloads WHERE smart = 1")
    suspend fun smart(): List<DownloadRow>
}

/** Version 2 adds the Smart Offline mark; every existing download was the user's own. */
internal val DOWNLOADS_1_2 = object : androidx.room.migration.Migration(1, 2) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE downloads ADD COLUMN smart INTEGER NOT NULL DEFAULT 0")
    }
}

/** Version 3 adds the mark for songs YouTube Music no longer has. */
internal val DOWNLOADS_2_3 = object : androidx.room.migration.Migration(2, 3) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE downloads ADD COLUMN unavailable INTEGER NOT NULL DEFAULT 0")
    }
}

@Database(entities = [DownloadRow::class], version = 3, exportSchema = false)
internal abstract class DownloadDatabase : RoomDatabase() {
    abstract fun downloads(): DownloadDao
}
