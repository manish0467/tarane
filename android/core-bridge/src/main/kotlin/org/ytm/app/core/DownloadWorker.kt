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
import kotlinx.coroutines.sync.withLock
import uniffi.ytm_ffi.DownloadProgress
import uniffi.ytm_ffi.YtmException

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val music = (context.applicationContext as YtmApplication).music
    private val downloads = music.downloads
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val network = context.getSystemService(ConnectivityManager::class.java)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        music.settings.read()
        downloads.worker.withLock {
            while (true) {
                val row = downloads.claim() ?: break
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
                    return@withLock Result.retry()
                }
                try {
                    notifications.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
                    setForeground(ForegroundInfo(NOTIFICATION, notification(row, Progress()),
                        if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0))
                    transfer(row)
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    if (downloads.active(row)) {
                        waitForNetwork(row)
                        return@withLock Result.retry()
                    }
                } catch (e: Exception) {
                    if (!allowed() || e is YtmException.Offline || e is YtmException.Timeout) {
                        waitForNetwork(row)
                        return@withLock Result.retry()
                    }
                    downloads.update(row) { it.copy(status = DownloadStatus.FAILED, error = e.readableMessage()) }
                } finally {
                    withContext(NonCancellable) { downloads.cleanCancelled(row) }
                }
            }
            // With a connection here, covers that couldn't be saved before.
            if (allowed()) downloads.saveMissingCovers()
            Result.success()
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
        val progress = MutableStateFlow(Progress())
        val download = async {
            downloads.prepareStorage()
            val file = downloads.file(row)
            val loudness = if (file.isFile) row.loudness else {
                music.client().downloadTrack(row.track(), file.absolutePath, object : DownloadProgress {
                    override fun progress(completed: ULong, total: ULong?) {
                        progress.value = Progress(completed.toLong(), total?.toLong())
                    }
                }).loudnessDb.also { value -> downloads.update(row) { it.copy(loudness = value) } }
            }
            ensureActive()
            downloads.finish(row, loudness)
            downloads.saveCover(row.videoId)
        }
        val guard = launch {
            while (download.isActive) {
                if (!allowed() || !downloads.active(row)) download.cancel()
                delay(350)
            }
        }
        val display = launch {
            progress.collect { latest ->
                if (downloads.active(row)) {
                    downloads.update(row) { it.copy(completed = latest.done, total = latest.total, error = null) }
                    notifications.notify(NOTIFICATION, notification(row, latest))
                }
                delay(350)
            }
        }
        try { download.await() }
        finally {
            guard.cancel()
            display.cancel()
        }
    }

    private data class Progress(val done: Long = 0, val total: Long? = null)

    private fun notification(row: DownloadRow, progress: Progress): Notification {
        val cancel = Intent(applicationContext, CancelDownloadReceiver::class.java).apply {
            data = android.net.Uri.Builder().scheme("ytm").authority("download").appendPath(row.attempt).build()
            putExtra("videoId", row.videoId)
            putExtra("attempt", row.attempt)
        }
        val action = PendingIntent.getBroadcast(applicationContext, 0, cancel, PendingIntent.FLAG_IMMUTABLE)
        val percent = progress.total?.takeIf { it > 0 }?.let { (100.0 * progress.done / it).toInt().coerceIn(0, 100) }
        return NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(row.title)
            .setContentText("Downloading")
            .setProgress(100, percent ?: 0, percent == null)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", action)
            .build()
    }

    private companion object {
        const val CHANNEL = "downloads"
        const val NOTIFICATION = 5912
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
