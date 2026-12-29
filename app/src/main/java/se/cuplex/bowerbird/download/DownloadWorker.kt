package se.cuplex.bowerbird.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import se.cuplex.bowerbird.BowerbirdApp
import se.cuplex.bowerbird.MainActivity
import se.cuplex.bowerbird.R

/** Downloads everything that is waiting, also while the app is closed. */
class DownloadWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as BowerbirdApp
        app.downloads.clean()
        while (true) {
            val video = app.library.nextDownload()?.video ?: return Result.success()
            show(video.title, 0)
            if (!app.downloads.save(video) { show(video.title, it) }) return Result.retry()
        }
    }

    override suspend fun getForegroundInfo() = foregroundInfo("Downloading", 0)

    /** Without a notification, Android would stop the work after ten minutes. */
    private suspend fun show(title: String, percent: Int) = try {
        setForeground(foregroundInfo(title, percent))
    } catch (e: IllegalStateException) {
        // Not allowed when Android starts this in the background. Short videos still work.
        Log.w("BowerbirdDownloads", "no notification", e)
        Unit
    }

    private fun foregroundInfo(title: String, percent: Int): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            applicationContext, 0, Intent(applicationContext, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_download).setContentTitle(title)
            .setContentText("Downloading").setProgress(100, percent, percent == 0)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setSilent(true).build()
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(ID, notification)
        }
    }

    private companion object {
        const val CHANNEL = "downloads"
        const val ID = 41
    }
}
