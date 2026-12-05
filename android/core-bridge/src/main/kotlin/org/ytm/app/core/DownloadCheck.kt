package org.ytm.app.core

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Once a week, on Wi-Fi with a healthy battery: checks that YouTube Music still has every
 * downloaded song. Songs it no longer has (removed, or their licence ended) are marked in
 * Downloads, to remove there; they aren't deleted from the phone by themselves.
 */
class DownloadCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val music = (applicationContext as YtmApplication).music
        music.downloads.checkAvailable(music.client())
        return Result.success()
    }

    companion object {
        private const val WORK = "download-check"

        internal fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<DownloadCheckWorker>(7, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
