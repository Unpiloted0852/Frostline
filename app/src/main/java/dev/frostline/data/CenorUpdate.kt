package dev.frostline.data

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.frostline.FrostlineApp
import java.util.concurrent.TimeUnit

/**
 * Keeps the CENOR charts current without being asked: twice a day, on Wi-Fi, checks the DFS for a
 * new edition and downloads the volumes already in use. A new edition downloaded ahead of its date
 * waits on the phone and takes over on the day it comes into force.
 */
class CenorUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as FrostlineApp
        if (!app.prefs.cenorAutoUpdate) return Result.success()
        return try {
            app.cenor.updateIfNew()?.let { Log.i(TAG, "Downloaded CENOR edition $it") }
            Result.success()
        } catch (e: Exception) {
            Log.w(TAG, "CENOR update failed", e)
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val TAG = "CenorUpdate"
        private const val WORK = "cenor-update"

        /** Schedules the check, or cancels it if the person turned it off. */
        fun schedule(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) { wm.cancelUniqueWork(WORK); return }
            val request = PeriodicWorkRequestBuilder<CenorUpdateWorker>(12, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .setRequiresBatteryNotLow(true)
                        .setRequiresStorageNotLow(true)
                        .build(),
                )
                .build()
            wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
