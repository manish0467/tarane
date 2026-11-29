package org.ytm.app.core

import android.app.Application
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.room.Room
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uniffi.ytm_ffi.Track
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class DownloadRepository internal constructor(private val app: Application, private val settings: PlaybackSettings) {
    private val dao = Room.databaseBuilder(app, DownloadDatabase::class.java, "downloads.db").build().downloads()
    private val state = Mutex()
    internal val worker = Mutex()
    private val storage = File(app.filesDir, "downloads")
    val rows = dao.observe()

    internal suspend fun recover() {
        if (dao.next() != null) schedule()
    }

    suspend fun enqueue(tracks: List<Track>) {
        val shared = Build.VERSION.SDK_INT >= 29 && settings.read().sharedDownloads
        val rows = tracks.filter { VIDEO_ID.matches(it.id) }.distinctBy { it.id }.map { DownloadRow.from(it, shared) }
        if (rows.isEmpty()) return
        state.withLock { dao.insert(rows) }
        schedule()
    }

    suspend fun retry(id: String) {
        state.withLock {
            val row = dao.find(id) ?: return
            if (row.status != DownloadStatus.FAILED) return
            dao.update(row.copy(status = DownloadStatus.QUEUED, error = null))
        }
        schedule()
    }

    suspend fun remove(id: String, attempt: String? = null, activeOnly: Boolean = false) = withContext(Dispatchers.IO) {
        state.withLock {
            val row = dao.find(id) ?: return@withLock
            if (attempt != null && attempt != row.attempt) return@withLock
            if (activeOnly && row.status !in listOf(DownloadStatus.QUEUED, DownloadStatus.RUNNING)) return@withLock
            row.uri?.let { raw ->
                val uri = Uri.parse(raw)
                if (uri.scheme == "content") app.contentResolver.delete(uri, null, null)
            }
            val file = file(row)
            if (file.exists() && !file.delete()) throw IOException("Could not delete download")
            dao.delete(row)
        }
    }

    suspend fun local(id: String): DownloadRow? = withContext(Dispatchers.IO) {
        val row = dao.find(id)?.takeIf { it.status == DownloadStatus.DONE } ?: return@withContext null
        val uri = row.uri?.let(Uri::parse) ?: return@withContext null
        val readable = when (uri.scheme) {
            "file" -> uri.path?.let { File(it).isFile } == true
            "content" -> try {
                app.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
            } catch (_: IOException) { false } catch (_: SecurityException) { false }
            else -> false
        }
        row.takeIf { readable }
    }

    private fun schedule() {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
            .build()
        // An enqueue during the last iteration still leaves another durable worker.
        WorkManager.getInstance(app).enqueueUniqueWork("downloads", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    internal suspend fun claim(): DownloadRow? = state.withLock {
        dao.next()?.copy(status = DownloadStatus.RUNNING)?.also { dao.update(it) }
    }

    internal suspend fun active(row: DownloadRow): Boolean =
        dao.find(row.videoId)?.let { it.attempt == row.attempt && it.status == DownloadStatus.RUNNING } == true

    internal suspend fun update(row: DownloadRow, change: (DownloadRow) -> DownloadRow) = state.withLock {
        val current = dao.find(row.videoId) ?: return@withLock
        if (current.attempt == row.attempt && current.status == DownloadStatus.RUNNING) dao.update(change(current))
    }

    internal suspend fun cleanCancelled(row: DownloadRow) {
        if (dao.find(row.videoId)?.attempt != row.attempt) file(row).delete()
    }

    internal fun file(row: DownloadRow) = File(storage, "${row.attempt}.m4a")

    internal fun prepareStorage() {
        if (!storage.isDirectory && !storage.mkdirs()) throw IOException("Could not create download directory")
        // A process kill can leave a Rust staging file behind.
        storage.listFiles()?.filter { it.extension == "part" }?.forEach { it.delete() }
    }

    internal suspend fun finish(row: DownloadRow, loudness: Float?) {
        if (!row.shared) {
            update(row) { it.copy(status = DownloadStatus.DONE, uri = Uri.fromFile(file(row)).toString(), loudness = loudness) }
            return
        }
        check(Build.VERSION.SDK_INT >= 29)
        val resolver = app.contentResolver
        val uri = state.withLock {
            val current = dao.find(row.videoId)?.takeIf { it.attempt == row.attempt } ?: return
            current.uri?.let(Uri::parse) ?: run {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, publicName(row))
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/YTM/")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val inserted = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("Could not create MediaStore entry")
                dao.update(current.copy(uri = inserted.toString(), loudness = loudness))
                inserted
            }
        }
        // If publication completed before a process kill, leave the visible file intact.
        val pending = resolver.query(uri, arrayOf(MediaStore.Audio.Media.IS_PENDING), null, null, null)?.use {
            if (it.moveToFirst()) it.getInt(0) != 0 else null
        }
        if (pending == null) {
            update(row) { it.copy(uri = null) }
            throw IOException("MediaStore entry is missing. Retry to recreate it.")
        }
        if (pending) {
            val out = resolver.openOutputStream(uri, "wt") ?: throw IOException("Could not write to MediaStore")
            out.use { output ->
                file(row).inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
        }
        state.withLock {
            val current = dao.find(row.videoId)?.takeIf { it.attempt == row.attempt } ?: return
            if (pending) {
                val values = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                if (resolver.update(uri, values, null, null) != 1) throw IOException("Could not publish download")
            }
            dao.update(current.copy(status = DownloadStatus.DONE, loudness = loudness))
            file(row).delete()
        }
    }

    private fun publicName(row: DownloadRow): String {
        val display = (row.track().artists.map { it.name } + row.title).joinToString(" - ")
            .map { if (it.isISOControl() || it in "<>:\"/\\|?*") '_' else it }
            .joinToString("").take(75).trim(' ', '.').ifBlank { row.videoId }
        return "$display [${row.videoId}].m4a"
    }

    private companion object {
        val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")
    }
}
