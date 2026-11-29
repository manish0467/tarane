package org.ytm.app.core

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import uniffi.ytm_ffi.Link
import uniffi.ytm_ffi.Thumb
import uniffi.ytm_ffi.Track
import java.util.UUID

enum class DownloadStatus { QUEUED, RUNNING, DONE, FAILED }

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
        fun from(track: Track, shared: Boolean) = DownloadRow(
            track.id, track.title, JSONArray(track.artists.map { it.name }).toString(),
            track.album?.name, track.thumbs.maxByOrNull { it.width }?.url, track.duration?.toLong(),
            track.trackNr?.toInt(), track.explicit, shared,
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

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(rows: List<DownloadRow>)

    @Update
    suspend fun update(row: DownloadRow)

    @Delete
    suspend fun delete(row: DownloadRow)
}

@Database(entities = [DownloadRow::class], version = 1, exportSchema = false)
internal abstract class DownloadDatabase : RoomDatabase() {
    abstract fun downloads(): DownloadDao
}
