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
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

class EiSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? LaterboxApplication ?: return Result.success()
        val refreshComposition = inputData.getBoolean(KEY_REFRESH_COMPOSITION, false)
        val syncResult = try {
            val base = app.container.eiSyncCoordinator.runBackgroundSync()
            if (base.isSuccess && refreshComposition) {
                app.container.eiSyncCoordinator.refreshCloudIntelligenceSnapshot(forceCompositionRefresh = true)
                    .map { }
            } else {
                base
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "EI background sync exception: ${t.message}")
            kotlin.Result.failure(t)
        }
        return decideWorkerResult(syncResult, runAttemptCount)
    }

    companion object {
        private const val TAG = "EiSyncWorker"
        private const val PERIODIC_WORK_NAME = "laterbox_ei_periodic_sync"
        private const val SOON_WORK_NAME = "laterbox_ei_soon_sync"
        private const val REFRESH_WORK_NAME = "laterbox_ei_v3_refresh"
        private const val KEY_REFRESH_COMPOSITION = "refresh_composition_v3"
        private const val MAX_ATTEMPTS = 3

        internal fun decideWorkerResult(syncResult: kotlin.Result<Unit>, runAttemptCount: Int): Result {
            if (syncResult.isSuccess) return Result.success()
            val error = syncResult.exceptionOrNull()
            return if (!EiSyncCoordinator.isRetryableSyncFailure(error) || runAttemptCount >= MAX_ATTEMPTS) {
                Result.failure()
            } else {
                Result.retry()
            }
        }

        fun enqueuePeriodic(context: Context) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val req = PeriodicWorkRequestBuilder<EiSyncWorker>(6, TimeUnit.HOURS)
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
                    .setInputData(androidx.work.workDataOf(KEY_REFRESH_COMPOSITION to true))
                    .build()
                WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                    PERIODIC_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    req
                )
            }
        }

        fun enqueueSoon(context: Context, delaySeconds: Long = 90L) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val jitter = (System.currentTimeMillis() % 5L).coerceAtLeast(0L)
                val req = OneTimeWorkRequestBuilder<EiSyncWorker>()
                    .setConstraints(constraints)
                    .setInitialDelay((delaySeconds + jitter).coerceIn(0L, 300L), TimeUnit.SECONDS)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 2, TimeUnit.MINUTES)
                    .build()
                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    SOON_WORK_NAME,
                    ExistingWorkPolicy.KEEP,
                    req
                )
            }
        }

        fun enqueueCompositionRefresh(context: Context, delaySeconds: Long = 45L) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val jitter = (System.currentTimeMillis() % 7L).coerceAtLeast(0L)
                val req = OneTimeWorkRequestBuilder<EiSyncWorker>()
                    .setConstraints(constraints)
                    .setInitialDelay((delaySeconds + jitter).coerceIn(0L, 300L), TimeUnit.SECONDS)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 3, TimeUnit.MINUTES)
                    .setInputData(androidx.work.workDataOf(KEY_REFRESH_COMPOSITION to true))
                    .build()
                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    REFRESH_WORK_NAME,
                    ExistingWorkPolicy.KEEP,
                    req
                )
            }
        }
    }
}
