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

class DownloadRepository internal constructor(
    private val app: Application,
    private val settings: PlaybackSettings,
    private val songs: () -> SongCache,
) {
    private val dao = Room.databaseBuilder(app, DownloadDatabase::class.java, "downloads.db").addMigrations(DOWNLOADS_1_2, DOWNLOADS_2_3).build().downloads()
    private val state = Mutex()
    internal val worker = Mutex()
    private val storage = File(app.filesDir, "downloads")
    val rows = dao.observe()

    internal suspend fun recover() {
        try { sweep() } catch (e: Exception) { android.util.Log.w("Downloads", "Couldn't clear leftovers: ${e.javaClass.simpleName}") }
        if (dao.next() != null) schedule()
    }

    /**
     * Deletes what downloads left behind with nothing to show for it: a file or cover whose song
     * is no longer in Downloads, or a shared copy in Music/Tarane this app made and lost track of
     * (the app killed mid-way). Rows are written before their files, under [state]: holding it,
     * a file with no row is a leftover, never one on its way.
     */
    private suspend fun sweep() = withContext(Dispatchers.IO) {
        state.withLock {
            val rows = dao.all()
            val attempts = rows.mapTo(HashSet()) { it.attempt }
            val songs = rows.mapTo(HashSet()) { safeFileId(it.videoId) }
            // Every file a download makes starts with its attempt: 1a2b….m4a, ….m4a.part, ….copy.
            storage.listFiles()?.filter { it.isFile && it.name.substringBefore('.') !in attempts }?.forEach { it.delete() }
            File(app.filesDir, "covers").listFiles()?.filter { it.isFile && it.name.substringBefore('.') !in songs }?.forEach { it.delete() }
            if (Build.VERSION.SDK_INT >= 29) {
                val kept = rows.mapNotNull { row -> row.uri?.let(Uri::parse)?.takeIf { it.scheme == "content" }?.lastPathSegment?.toLongOrNull() }.toSet()
                sharedCopies().filter { it.first !in kept }.forEach { (_, uri) ->
                    try { app.contentResolver.delete(uri, null, null) } catch (_: SecurityException) { }
                }
            }
        }
    }

    /** The songs in Music/Tarane this app put there (another app's, or the user's own, aren't), unfinished ones too. */
    @androidx.annotation.RequiresApi(29)
    private fun sharedCopies(): List<Pair<Long, Uri>> {
        val audio = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val where = "${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val args = arrayOf(app.packageName, "${Environment.DIRECTORY_MUSIC}/Tarane/%")
        val cursor = if (Build.VERSION.SDK_INT >= 30) {
            app.contentResolver.query(audio, arrayOf(MediaStore.MediaColumns._ID), android.os.Bundle().apply {
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, where)
                putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            }, null)
        } else {
            @Suppress("DEPRECATION")
            app.contentResolver.query(MediaStore.setIncludePending(audio), arrayOf(MediaStore.MediaColumns._ID), where, args, null)
        }
        return cursor?.use { c ->
            buildList { while (c.moveToNext()) c.getLong(0).let { add(it to android.content.ContentUris.withAppendedId(audio, it)) } }
        }.orEmpty()
    }

    /**
     * What [enqueue] did with the songs it was given: [added] are on their way now (new, or
     * queued again after failing or being paused), [downloading] were on their way already,
     * and [downloaded] are on the phone.
     */
    data class Queued(val added: Int, val downloading: Int, val downloaded: Int)

    suspend fun enqueue(tracks: List<Track>): Queued {
        val shared = settings.read().sharedDownloads
        val rows = tracks.filter { VIDEO_ID.matches(it.id) }.distinctBy { it.id }.map { DownloadRow.from(it, shared) }
        if (rows.isEmpty()) return Queued(0, 0, 0)
        var added = 0
        var downloading = 0
        var downloaded = 0
        state.withLock {
            val existing = dao.all().associateBy { it.videoId }
            dao.insert(rows)
            // Downloading a song Smart Offline already keeps makes it yours: it stays.
            dao.keep(rows.map { it.videoId })
            for (row in rows) {
                val old = existing[row.videoId]
                when (old?.status) {
                    null -> added++
                    DownloadStatus.DONE -> downloaded++
                    DownloadStatus.QUEUED, DownloadStatus.RUNNING -> downloading++
                    // Downloading a playlist again picks up the songs that failed or were paused.
                    DownloadStatus.FAILED, DownloadStatus.PAUSED -> {
                        dao.update(old.copy(status = DownloadStatus.QUEUED, error = null, completed = 0, total = null))
                        added++
                    }
                }
            }
        }
        // Songs you've played to the end are on the phone already: copied now, even offline.
        val cached = songs().wholeSongs()
        rows.filter { it.videoId in cached }.forEach { queued ->
            val row = state.withLock {
                dao.find(queued.videoId)?.takeIf { it.status == DownloadStatus.QUEUED }
                    ?.copy(status = DownloadStatus.RUNNING)?.also { dao.update(it) }
            } ?: return@forEach
            if (!fromCache(row)) update(row) { it.copy(status = DownloadStatus.QUEUED) }
        }
        schedule()
        return Queued(added, downloading, downloaded)
    }

    /**
     * Downloads [row] (claimed, running) by copying it from the song cache, with no network,
     * when the cache holds it whole. False when it doesn't, or the copy failed: then it's
     * downloaded as usual. Shared downloads aren't: the Music folder gets a tagged .m4a.
     */
    internal suspend fun fromCache(row: DownloadRow): Boolean = withContext(Dispatchers.IO) {
        if (row.shared) return@withContext false
        val cache = songs()
        if (row.videoId !in cache.wholeSongs()) return@withContext false
        prepareStorage()
        val copy = File(storage, "${row.attempt}.copy")
        val copied = try { cache.copyWhole(row.videoId, copy) }
            catch (e: kotlinx.coroutines.CancellationException) { copy.delete(); throw e }
            catch (_: Exception) { null }
        val file = copied?.let { file(row, it.extension) }
        if (copied == null || file == null || !copy.renameTo(file)) {
            copy.delete()
            return@withContext false
        }
        val size = file.length()
        update(row) {
            it.copy(status = DownloadStatus.DONE, uri = Uri.fromFile(file).toString(), loudness = copied.loudnessDb,
                completed = size, total = size, error = null)
        }
        if (dao.find(row.videoId)?.let { it.attempt == row.attempt && it.status == DownloadStatus.DONE } != true) {
            file.delete()
            return@withContext true
        }
        cache.forget(row.videoId)
        saveCover(row.videoId)
        true
    }

    /**
     * Keeps the cover of a finished download as a file next to it, so it shows offline whatever
     * the image cache lets go. Without a connection it waits for [saveMissingCovers].
     */
    internal suspend fun saveCover(id: String) = withContext(Dispatchers.IO) {
        val row = dao.find(id)?.takeIf { it.status == DownloadStatus.DONE } ?: return@withContext
        val url = row.cover?.takeIf { it.startsWith("https://") } ?: return@withContext
        val file = coverFile(id)
        val part = File(file.path + ".copy")
        try {
            val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            try {
                if (connection.responseCode != 200) return@withContext
                file.parentFile?.mkdirs()
                connection.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
            } finally { connection.disconnect() }
            if (!part.renameTo(file)) return@withContext
            state.withLock {
                dao.find(id)?.takeIf { it.attempt == row.attempt }?.let { dao.update(it.copy(cover = Uri.fromFile(file).toString())) }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { }
        finally { part.delete() }
    }

    /** Saves the covers of downloads that don't have theirs on the phone yet. */
    internal suspend fun saveMissingCovers() {
        withContext(Dispatchers.IO) { dao.all() }
            .filter { it.status == DownloadStatus.DONE && it.cover?.startsWith("https://") == true }
            .forEach { saveCover(it.videoId) }
    }

    private fun coverFile(id: String) = File(app.filesDir, "covers/${safeFileId(id)}.jpg")

    /** Smart Offline's downloads: queue [tracks] as its own, leaving yours untouched. */
    suspend fun enqueueSmart(tracks: List<Track>) {
        val shared = settings.read().sharedDownloads
        val rows = tracks.filter { VIDEO_ID.matches(it.id) }.distinctBy { it.id }.map { DownloadRow.from(it, shared, smart = true) }
        if (rows.isEmpty()) return
        state.withLock { dao.insert(rows) }
        schedule()
    }

    /** Bytes the finished downloads take (as recorded when each one finished). */
    suspend fun usedBytes(): Long = withContext(Dispatchers.IO) {
        dao.all().filter { it.status == DownloadStatus.DONE }.sumOf { it.total ?: it.completed }
    }

    /** Free space where downloads are kept. */
    fun freeBytes(): Long = runCatching { android.os.StatFs(app.filesDir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)

    /** A typical song's size here, from the downloads so far (about 4 MB before there are any). */
    suspend fun averageSongBytes(): Long = withContext(Dispatchers.IO) {
        val done = dao.all().filter { it.status == DownloadStatus.DONE && (it.total ?: 0) > 0 }
        if (done.isEmpty()) TYPICAL_SONG else done.sumOf { it.total ?: 0 } / done.size
    }

    /**
     * Why another song can't be downloaded now, or null when there's room: the limit in
     * Settings, or the safety net that always leaves [RESERVE] free on the phone.
     */
    internal suspend fun noRoom(): String? {
        val limit = settings.read().storageLimitMb * MB
        val next = averageSongBytes()
        return when {
            freeBytes() - next < RESERVE -> "Phone storage is almost full; downloads keep 500 MB free"
            usedBytes() + next > limit -> "Download limit reached (%.1f GB). Raise it in Settings › Downloads".format(settings.current.storageLimitMb / 1024.0)
            else -> null
        }
    }

    /** Puts every download that stopped (for room, or otherwise) back in the queue. */
    suspend fun retryAll() {
        state.withLock {
            dao.all().filter { it.status == DownloadStatus.FAILED }
                .forEach { dao.update(it.copy(status = DownloadStatus.QUEUED, error = null)) }
        }
        schedule()
    }

    /** Removes Smart Offline downloads that are no longer in [keep]. Returns how many went. */
    suspend fun pruneSmart(keep: Set<String>): Int {
        val gone = withContext(Dispatchers.IO) { dao.smart() }.filter { it.videoId !in keep }
        gone.forEach { remove(it.videoId) }
        return gone.size
    }

    /** Holds downloads back: one on its way stops (what it fetched so far is dropped) and waits. */
    suspend fun pause(ids: Collection<String>) {
        state.withLock {
            ids.forEach { id ->
                dao.find(id)?.takeIf { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.RUNNING }
                    ?.let { dao.update(it.copy(status = DownloadStatus.PAUSED, error = null)) }
            }
        }
    }

    /**
     * Asks YouTube Music whether each download is still there, and marks the ones it no longer
     * has (removed, or their licence ended). Only a clear "unavailable" marks a song; any other
     * failure leaves it as it was.
     */
    internal suspend fun checkAvailable(client: uniffi.ytm_ffi.YtmClient) {
        for (row in withContext(Dispatchers.IO) { dao.all() }.filter { it.status == DownloadStatus.DONE }) {
            val gone = try {
                client.resolveStream(row.videoId, uniffi.ytm_ffi.StreamQuality.STANDARD)
                false
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: uniffi.ytm_ffi.YtmException.Unavailable) { true }
            catch (_: Exception) { continue }
            if (gone != row.unavailable) state.withLock {
                dao.find(row.videoId)?.takeIf { it.attempt == row.attempt }?.let { dao.update(it.copy(unavailable = gone)) }
            }
            // Gently: one song at a time, a moment apart.
            kotlinx.coroutines.delay(1_500)
        }
    }

    /** Puts paused downloads back in the queue. */
    suspend fun resume(ids: Collection<String>) {
        state.withLock {
            ids.forEach { id ->
                dao.find(id)?.takeIf { it.status == DownloadStatus.PAUSED }
                    ?.let { dao.update(it.copy(status = DownloadStatus.QUEUED, completed = 0, total = null)) }
            }
        }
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
                // Android can decline without saying so (0 deleted): the copy is only gone if it's gone.
                if (uri.scheme == "content" && app.contentResolver.delete(uri, null, null) == 0 && sharedCopyExists(uri)) {
                    throw IOException("Could not delete the copy in Music/Tarane")
                }
            }
            for (file in files(row)) if (file.exists() && !file.delete()) throw IOException("Could not delete download")
            coverFile(row.videoId).delete()
            if (row.shared && Build.VERSION.SDK_INT < 29) {
                val public = legacyFile(row)
                if (public.exists() && !public.delete()) throw IOException("Could not delete shared download")
                legacyPart(public).delete()
            }
            dao.delete(row)
        }
    }

    private fun sharedCopyExists(uri: Uri): Boolean = try {
        app.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() } == true
    } catch (_: Exception) { false }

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
        dao.nextQueued()?.copy(status = DownloadStatus.RUNNING)?.also { dao.update(it) }
    }

    /** Puts back in line what a stopped worker left running; only while no worker runs. */
    internal suspend fun requeueStale() = state.withLock { dao.requeueRunning() }

    /** Songs still to download: waiting or on their way. */
    internal suspend fun pending(): Int = dao.pending()

    internal suspend fun active(row: DownloadRow): Boolean =
        dao.find(row.videoId)?.let { it.attempt == row.attempt && it.status == DownloadStatus.RUNNING } == true

    internal suspend fun update(row: DownloadRow, change: (DownloadRow) -> DownloadRow) = state.withLock {
        val current = dao.find(row.videoId) ?: return@withLock
        if (current.attempt == row.attempt && current.status == DownloadStatus.RUNNING) dao.update(change(current))
    }

    internal suspend fun cleanCancelled(row: DownloadRow) {
        if (dao.find(row.videoId)?.attempt != row.attempt) {
            files(row).forEach { it.delete() }
            if (row.shared && Build.VERSION.SDK_INT < 29) {
                legacyFile(row).delete()
                legacyPart(legacyFile(row)).delete()
            }
        }
    }

    internal fun file(row: DownloadRow, extension: String = "m4a") = File(storage, "${row.attempt}.$extension")

    /** Every file a download can leave: the .m4a, a .webm copied from the song cache, or a copy cut short. */
    private fun files(row: DownloadRow) = listOf("m4a", "webm", "copy").map { file(row, it) }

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
        if (Build.VERSION.SDK_INT < 29) {
            finishLegacy(row, loudness)
            return
        }
        val resolver = app.contentResolver
        val uri = state.withLock {
            val current = dao.find(row.videoId)?.takeIf { it.attempt == row.attempt } ?: return
            current.uri?.let(Uri::parse) ?: run {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, publicName(row))
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Tarane/")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                    put(MediaStore.Audio.Media.IS_MUSIC, 1)
                    put(MediaStore.Audio.Media.TITLE, row.title)
                    put(MediaStore.Audio.Media.ARTIST, row.track().artists.joinToString { it.name })
                    row.track().artists.firstOrNull()?.name?.let { put(MediaStore.Audio.Media.ALBUM_ARTIST, it) }
                    put(MediaStore.Audio.Media.ALBUM, row.album)
                    row.duration?.takeIf { it > 0 }?.let { put(MediaStore.Audio.Media.DURATION, it * 1000L) }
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
            out.use { output -> copyAudio(file(row), output) }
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

    @Suppress("DEPRECATION")
    private fun legacyFile(row: DownloadRow): File {
        val directory = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Tarane")
        return File(directory, publicName(row).removeSuffix(".m4a") + " ${row.attempt.take(8)}.m4a")
    }

    private fun legacyPart(file: File) = File(file.path + ".part")

    @Suppress("DEPRECATION")
    private suspend fun finishLegacy(row: DownloadRow, loudness: Float?) {
        val public = legacyFile(row)
        if (!public.isFile) {
            val directory = checkNotNull(public.parentFile)
            if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Could not create shared music directory")
            val partial = legacyPart(public)
            try {
                partial.outputStream().use { output -> copyAudio(file(row), output) }
                currentCoroutineContext().ensureActive()
                if (!partial.renameTo(public)) throw IOException("Could not move the shared download into place")
            } finally { partial.delete() }
        }
        state.withLock {
            val current = dao.find(row.videoId)?.takeIf { it.attempt == row.attempt } ?: return
            val resolver = app.contentResolver
            val audio = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val uri = resolver.query(audio, arrayOf(MediaStore.Audio.Media._ID), "${MediaStore.Audio.Media.DATA} = ?",
                arrayOf(public.absolutePath), null)?.use {
                if (it.moveToFirst()) android.content.ContentUris.withAppendedId(audio, it.getLong(0)) else null
            } ?: resolver.insert(audio, ContentValues().apply {
                put(MediaStore.Audio.Media.DATA, public.absolutePath)
                put(MediaStore.Audio.Media.DISPLAY_NAME, public.name)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                put(MediaStore.Audio.Media.TITLE, row.title)
                put(MediaStore.Audio.Media.ARTIST, row.track().artists.joinToString { it.name })
                put(MediaStore.Audio.Media.ALBUM, row.album)
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
            }) ?: throw IOException("Could not add download to MediaStore")
            dao.update(current.copy(status = DownloadStatus.DONE, uri = uri.toString(), loudness = loudness))
            file(row).delete()
        }
    }

    private suspend fun copyAudio(source: File, output: java.io.OutputStream) {
        source.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
            }
        }
    }

    private fun publicName(row: DownloadRow): String {
        val safeId = safeFileId(row.videoId)
        val display = (row.track().artists.map { it.name } + row.title).joinToString(" - ")
            .map { if (it.isISOControl() || it in "<>:\"/\\|?*") '_' else it }
            .joinToString("").take(75).trim(' ', '.').ifBlank { safeId }
        return "$display [$safeId].m4a"
    }

    private fun safeFileId(id: String): String = id.replace(':', '_')

    private companion object {
        val VIDEO_ID = Regex("(?:[A-Za-z0-9_-]{11}|sp:t:[A-Za-z0-9_-]{4,})")
    }
}

private const val MB = 1024L * 1024L
/** What the safety net always leaves free on the phone. */
internal const val RESERVE = 500L * MB
private const val TYPICAL_SONG = 4L * MB
