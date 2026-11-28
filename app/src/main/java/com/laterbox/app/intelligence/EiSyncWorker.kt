package com.laterbox.app.intelligence

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.laterbox.app.LaterboxApplication
import java.util.concurrent.TimeUnit

class EiSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? LaterboxApplication ?: return Result.success()
        val syncResult = runCatching {
            app.container.eiSyncCoordinator.runBackgroundSync()
        }.getOrElse { t ->
            Log.w(TAG, "EI background sync exception: ${t.message}")
            kotlin.Result.failure(t)
        }
        return if (syncResult.isSuccess || runAttemptCount >= MAX_ATTEMPTS) {
            Result.success()
        } else {
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "EiSyncWorker"
        private const val PERIODIC_WORK_NAME = "laterbox_ei_periodic_sync"
        private const val SOON_WORK_NAME = "laterbox_ei_soon_sync"
        private const val MAX_ATTEMPTS = 3

        fun enqueuePeriodic(context: Context) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val req = PeriodicWorkRequestBuilder<EiSyncWorker>(6, TimeUnit.HOURS)
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
                    .build()
                WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                    PERIODIC_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    req
                )
            }
        }

        fun enqueueSoon(context: Context, delaySeconds: Long = 12L) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val req = OneTimeWorkRequestBuilder<EiSyncWorker>()
                    .setConstraints(constraints)
                    .setInitialDelay(delaySeconds.coerceIn(0L, 120L), TimeUnit.SECONDS)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 2, TimeUnit.MINUTES)
                    .build()
                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    SOON_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    req
                )
            }
        }
    }
}
