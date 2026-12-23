package org.ytm.app.core

import android.app.Application
import android.content.Context
import androidx.room.*
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import uniffi.ytm_ffi.DuplicatePolicy
import uniffi.ytm_ffi.PlaylistRemoval
import uniffi.ytm_ffi.Track
import uniffi.ytm_ffi.YtmException

/** What a change made offline does once it's sent. */
enum class EditKind { LIKE, UNLIKE, ADD, REMOVE }

/** A like or playlist change made without a connection, waiting to be sent to YouTube Music. */
@Entity(tableName = "edits")
data class PendingEdit(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: EditKind,
    val videoId: String,
    val playlistId: String? = null,
    val setId: String? = null,
    val madeAt: Long = System.currentTimeMillis(),
)

@Dao
internal interface EditDao {
    @Query("SELECT * FROM edits ORDER BY id")
    suspend fun all(): List<PendingEdit>

    @Query("SELECT COUNT(*) FROM edits")
    fun count(): Flow<Int>

    @Query("SELECT * FROM edits WHERE videoId = :videoId AND kind IN ('LIKE', 'UNLIKE') ORDER BY id DESC LIMIT 1")
    suspend fun lastRating(videoId: String): PendingEdit?

    @Query("DELETE FROM edits WHERE videoId = :videoId AND kind IN ('LIKE', 'UNLIKE')")
    suspend fun forgetRating(videoId: String)

    @Query("DELETE FROM edits")
    suspend fun clear()

    @Insert
    suspend fun insert(edit: PendingEdit)

    @Delete
    suspend fun delete(edit: PendingEdit)
}

@Database(entities = [PendingEdit::class], version = 1, exportSchema = false)
internal abstract class EditDatabase : RoomDatabase() {
    abstract fun edits(): EditDao
}

/**
 * Likes and playlist changes made with no connection (or when YouTube Music can't be
 * reached): kept on the phone in the order they were made, and sent when there's a
 * connection again. A song liked and unliked offline sends only the last of the two.
 */
class OfflineEdits internal constructor(private val app: Application, private val music: MusicRepository) {
    private val database = Room.databaseBuilder(app, EditDatabase::class.java, "edits.db").build()
    private val dao = database.edits()

    /** How many changes are waiting to be sent. */
    val waiting: Flow<Int> = dao.count()

    /**
     * Runs [send] now when there's a connection; with none (or when it fails for want of one)
     * keeps [edit] to send later. True when it went now, false when it waits.
     */
    suspend fun sendOrKeep(edit: PendingEdit, send: suspend () -> Unit): Boolean = sendOrKeep(listOf(edit), send)

    suspend fun sendOrKeep(edits: List<PendingEdit>, send: suspend () -> Unit): Boolean {
        if (music.isOnline.value) {
            try {
                send()
                return true
            } catch (e: YtmException.Offline) { /* kept below */ }
            catch (e: YtmException.Timeout) { /* kept below */ }
        }
        keep(edits)
        return false
    }

    private suspend fun keep(edits: List<PendingEdit>) = withContext(Dispatchers.IO) {
        database.withTransaction {
            edits.forEach { edit ->
                if (edit.kind == EditKind.LIKE || edit.kind == EditKind.UNLIKE) dao.forgetRating(edit.videoId)
                dao.insert(edit)
            }
        }
        schedule(app)
    }

    /** Drops every change waiting: they belong to the account that was signed in. */
    internal suspend fun clear() = withContext(Dispatchers.IO) { dao.clear() }

    /** A like or unlike made offline and not sent yet: true for liked, false for unliked, null for none. */
    suspend fun pendingLike(videoId: String): Boolean? = withContext(Dispatchers.IO) {
        dao.lastRating(videoId)?.let { it.kind == EditKind.LIKE }
    }

    /** Sends every change waiting, oldest first. False when the connection went again partway. */
    internal suspend fun sendAll(): Boolean {
        val client = music.client()
        var playlists = false
        var likes = false
        for (edit in withContext(Dispatchers.IO) { dao.all() }) {
            try {
                when (edit.kind) {
                    EditKind.LIKE -> {
                        client.like(edit.videoId, true)
                        music.markLiked(edit.videoId, true)
                        likes = true
                    }
                    EditKind.UNLIKE -> {
                        client.like(edit.videoId, false)
                        music.markLiked(edit.videoId, false)
                        likes = true
                    }
                    EditKind.ADD -> {
                        // Already in the playlist (added again elsewhere since): left as it is.
                        client.addToPlaylist(checkNotNull(edit.playlistId), listOf(bare(edit.videoId)), DuplicatePolicy.SKIP)
                        playlists = true
                    }
                    EditKind.REMOVE -> {
                        client.removeFromPlaylist(checkNotNull(edit.playlistId), listOf(PlaylistRemoval(edit.videoId, checkNotNull(edit.setId))))
                        playlists = true
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: YtmException.Offline) { return false }
            catch (e: YtmException.Timeout) { return false }
            catch (e: YtmException.RateLimited) { return false }
            // Refused for good (signed out, the playlist gone, the song gone): dropped, not retried forever.
            catch (e: Exception) { android.util.Log.w("YtmApp", "Dropped an offline ${edit.kind}: ${e.javaClass.simpleName}") }
            withContext(Dispatchers.IO) { dao.delete(edit) }
        }
        if (playlists) music.playlistsChanged()
        if (likes) music.likedSongsChanged()
        return true
    }

    private fun bare(id: String) = Track(id, "", emptyList(), null, null, emptyList(), null, null, false, false, false, null)

    companion object {
        private const val WORK = "offline-edits"

        /** Sends what's waiting as soon as there's a connection. */
        internal fun schedule(context: Context) {
            val request = OneTimeWorkRequestBuilder<OfflineEditWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 30, java.util.concurrent.TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request)
        }
    }
}

/** Sends the likes and playlist changes made offline. */
class OfflineEditWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if ((applicationContext as YtmApplication).music.edits.sendAll()) Result.success() else Result.retry()
}
