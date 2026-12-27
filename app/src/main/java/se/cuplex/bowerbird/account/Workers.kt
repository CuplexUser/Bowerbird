package se.cuplex.bowerbird.account

import android.content.Context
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
import se.cuplex.bowerbird.BowerbirdApp
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

private val ONLINE = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

/** Asks Google now and then whether the watch history is ready. */
class HistoryWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val account = (applicationContext as BowerbirdApp).account
        return if (account.checkHistory()) Result.success() else Result.retry()
    }

    companion object {
        fun start(context: Context) {
            val work = OneTimeWorkRequestBuilder<HistoryWorker>().setConstraints(ONLINE)
                .setInitialDelay(5, TimeUnit.MINUTES)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("history", ExistingWorkPolicy.REPLACE, work)
        }
    }
}

/** Keeps the feeds fresh, so that new videos are there when the app opens. */
class SyncWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as BowerbirdApp
        val state = app.account.state.value
        val isDue = state.syncedAt?.let { it < Instant.now().minus(Duration.ofHours(20)) } ?: true
        if (state.connected && isDue) app.account.sync()
        val rumble = app.rumble.state.value
        val isRumbleDue =
            rumble.syncedAt?.let { it < Instant.now().minus(Duration.ofHours(20)) } ?: true
        if (rumble.signedIn && isRumbleDue && app.settings.rumble.value) app.rumble.sync()
        app.library.refreshSubscriptions(Duration.ofHours(1))
        app.library.discover()
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val work = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(ONLINE).setInitialDelay(1, TimeUnit.HOURS).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork("sync", ExistingPeriodicWorkPolicy.KEEP, work)
        }
    }
}
