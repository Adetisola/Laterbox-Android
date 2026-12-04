package com.laterbox.app.reminders

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.laterbox.app.LaterboxApplication
import java.util.concurrent.TimeUnit

/**
 * Periodic worker that evaluates automatic Laterbox notifications (Inbox + Movies & TV)
 * independently of the user's Custom Smart Reminder alarm schedule.
 */
class AutomaticNotificationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? LaterboxApplication ?: return Result.success()
        val container = app.container
        return try {
            container.contextualNotificationEngine.runAutomaticNotificationsCycle(
                moviesRepository = container.moviesRepository
            )
            Result.success()
        } catch (_: Throwable) {
            Result.retry()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "laterbox_automatic_notifications_periodic"
        private const val INTERVAL_HOURS = 4L

        fun sync(context: Context, defaultNotificationsEnabled: Boolean) {
            val workManager = WorkManager.getInstance(context.applicationContext)
            if (!defaultNotificationsEnabled) {
                workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<AutomaticNotificationWorker>(
                INTERVAL_HOURS,
                TimeUnit.HOURS
            ).build()
            workManager.enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
