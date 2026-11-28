package app.openradio.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.openradio.RadioApp
import java.util.concurrent.TimeUnit

/**
 * Daily network-constrained WorkManager job that refreshes cached podcast Browse and Top 50 lists.
 * Keeps each source's last successful results untouched if an upstream directory is unavailable.
 */
class PodcastDirectoryRefreshWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = (applicationContext as? RadioApp)
            ?: (applicationContext.applicationContext as? RadioApp)
            ?: return Result.failure()
        return try {
            val refreshed = app.container.podcasts.refreshCachedDirectorySources()
            if (refreshed || runAttemptCount >= 2) Result.success() else Result.retry()
        } catch (_: Exception) {
            if (runAttemptCount < 2) Result.retry() else Result.success()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "podcast_directory_daily_refresh"

        fun scheduleDaily(context: Context) {
            val request = PeriodicWorkRequestBuilder<PodcastDirectoryRefreshWorker>(
                repeatInterval = 24,
                repeatIntervalTimeUnit = TimeUnit.HOURS,
            )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
