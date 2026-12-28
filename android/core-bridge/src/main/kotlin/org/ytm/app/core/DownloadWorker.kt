package org.ytm.app.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock
import uniffi.ytm_ffi.DownloadProgress
import uniffi.ytm_ffi.YtmException

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val music = (context.applicationContext as YtmApplication).music
    private val downloads = music.downloads
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val network = context.getSystemService(ConnectivityManager::class.java)

    /** The songs on their way right now, by attempt, with how far each has got. */
    private val running = MutableStateFlow<Map<String, Pair<DownloadRow, Progress>>>(emptyMap())

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        music.settings.read()
        downloads.worker.withLock {
            // Only one worker runs at a time, so anything marked running was cut short.
            downloads.requeueStale()
            notifications.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
            // A few songs at once: a playlist no longer crawls one song after another.
            val retry = coroutineScope {
                val display = launch { showProgress() }
                val lanes = List(LANES) { async { lane() } }
                val again = lanes.awaitAll().any { it }
                display.cancel()
                again
            }
            if (retry) return@withLock Result.retry()
            // With a connection here, covers that couldn't be saved before.
            if (allowed()) downloads.saveMissingCovers()
            Result.success()
        }
    }

    /** Set by a lane that lost the network: the others take no more songs. */
    @Volatile private var waiting = false

    /** Takes songs off the queue one after another until it's empty. True when the work should be retried later. */
    private suspend fun lane(): Boolean {
        while (!waiting) {
            val row = downloads.claim() ?: return false
            // The storage safety net: stop before the limit or a nearly full phone, and say why.
            val noRoom = downloads.noRoom()
            if (noRoom != null) {
                downloads.update(row) { it.copy(status = DownloadStatus.FAILED, error = noRoom) }
                continue
            }
            // Played to the end before: copied from the song cache, without the network.
            if (downloads.fromCache(row)) continue
            if (!allowed()) {
                waitForNetwork(row)
                waiting = true
                return true
            }
            try {
                running.update { it + (row.attempt to (row to Progress())) }
                foreground()
                transfer(row)
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (downloads.active(row)) {
                    waitForNetwork(row)
                    waiting = true
                    return true
                }
            } catch (e: Exception) {
                if (!allowed() || e is YtmException.Offline || e is YtmException.Timeout) {
                    waitForNetwork(row)
                    waiting = true
                    return true
                }
                downloads.update(row) { it.copy(status = DownloadStatus.FAILED, error = e.readableMessage()) }
            } finally {
                running.update { it - row.attempt }
                withContext(NonCancellable) { downloads.cleanCancelled(row) }
            }
        }
        return true
    }

    private val foregroundLock = kotlinx.coroutines.sync.Mutex()
    @Volatile private var inForeground = false

    private suspend fun foreground() = foregroundLock.withLock {
        if (inForeground) return@withLock
        setForeground(ForegroundInfo(NOTIFICATION, notification(running.value.values.toList(), downloads.pending()),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0))
        inForeground = true
    }

    /** Keeps each song's row up to date smoothly and throttles notification updates to ~1 Hz. */
    private suspend fun showProgress() {
        var lastNotifyMs = 0L
        while (true) {
            delay(400)
            val now = running.value.values.toList()
            if (now.isEmpty()) continue
            for ((row, progress) in now) {
                if (downloads.active(row)) downloads.update(row) { it.copy(completed = progress.done, total = progress.total, error = null) }
            }
            val elapsed = android.os.SystemClock.elapsedRealtime()
            if (inForeground && elapsed - lastNotifyMs >= 1_000L) {
                lastNotifyMs = elapsed
                notifications.notify(NOTIFICATION, notification(now, downloads.pending()))
            }
        }
    }

    private fun allowed(): Boolean {
        val active = network.getNetworkCapabilities(network.activeNetwork) ?: return false
        return active.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            (!music.settings.current.wifiDownloads || active.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
    }

    private suspend fun waitForNetwork(row: DownloadRow) {
        val why = if (music.settings.current.wifiDownloads) "Waiting for Wi-Fi" else "Waiting for network"
        downloads.update(row) { it.copy(status = DownloadStatus.QUEUED, error = why) }
    }

    private suspend fun transfer(row: DownloadRow) = supervisorScope {
        val download = async {
            downloads.prepareStorage()
            val file = downloads.file(row)
            if (!file.isFile && downloads.freeBytes() < MIN_FREE_STORAGE_BYTES) {
                throw IllegalStateException("Not enough free storage on this phone")
            }
            val loudness = if (file.isFile) row.loudness else {
                music.client().downloadTrack(row.track(), file.absolutePath, object : DownloadProgress {
                    override fun progress(completed: ULong, total: ULong?) {
                        val latest = Progress(completed.toLong(), total?.toLong())
                        running.update { map -> map[row.attempt]?.let { map + (row.attempt to (row to latest)) } ?: map }
                    }
                }).loudnessDb.also { value -> downloads.update(row) { it.copy(loudness = value) } }
            }
            ensureActive()
            downloads.finish(row, loudness)
            downloads.saveCover(row.videoId)
            // Bundle synced lyrics alongside downloaded audio so karaoke works 100% offline.
            runCatching { music.client().lyrics(row.videoId) }
        }
        val guard = launch {
            while (download.isActive) {
                if (!allowed() || !downloads.active(row)) download.cancel()
                delay(350)
            }
        }
        try { download.await() }
        finally { guard.cancel() }
    }

    private data class Progress(val done: Long = 0, val total: Long? = null)

    /**
     * One notification for everything on its way: the song's name and a Cancel button when one
     * is downloading, else how many are, with their progress together and how many are left.
     */
    private fun notification(now: List<Pair<DownloadRow, Progress>>, pending: Int): Notification {
        val builder = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
        val known = now.map { it.second }.filter { (it.total ?: 0) > 0 }
        val percent = if (known.isEmpty() || known.size < now.size) null
            else (100.0 * known.sumOf { it.done } / known.sumOf { it.total ?: 0 }).toInt().coerceIn(0, 100)
        builder.setProgress(100, percent ?: 0, percent == null)
        val single = now.singleOrNull()?.first
        if (single != null) {
            val cancel = Intent(applicationContext, CancelDownloadReceiver::class.java).apply {
                data = android.net.Uri.Builder().scheme("ytm").authority("download").appendPath(single.attempt).build()
                putExtra("videoId", single.videoId)
                putExtra("attempt", single.attempt)
            }
            val action = PendingIntent.getBroadcast(applicationContext, 0, cancel, PendingIntent.FLAG_IMMUTABLE)
            builder.setContentTitle(single.title)
                .setContentText(if (pending > 1) "Downloading · ${pending - 1} more waiting" else "Downloading")
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", action)
        } else {
            builder.setContentTitle("Downloading ${now.size} songs")
                .setContentText(if (pending > now.size) "${pending - now.size} more waiting" else now.joinToString { it.first.title })
        }
        return builder.build()
    }

    private companion object {
        const val CHANNEL = "downloads"
        const val NOTIFICATION = 5912
        /** Songs downloaded at once. */
        const val LANES = 3
        /** Minimum free disk headroom before starting a new track download. */
        const val MIN_FREE_STORAGE_BYTES = 64L * 1024L * 1024L
    }
}

class CancelDownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val videoId = intent.getStringExtra("videoId") ?: return
        val attempt = intent.getStringExtra("attempt") ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { (context.applicationContext as YtmApplication).music.downloads.remove(videoId, attempt, activeOnly = true) }
            catch (e: Exception) { android.util.Log.w("YtmApp", "Download cancel failed: ${e.javaClass.simpleName}") }
            finally { pending.finish() }
        }
    }
}
