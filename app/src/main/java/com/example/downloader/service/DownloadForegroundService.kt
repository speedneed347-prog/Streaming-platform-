package com.example.downloader.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.LoopCastApplication
import com.example.MainActivity
import com.example.R
import com.example.downloader.model.DownloadStatus
import com.example.downloader.model.DownloadTask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Foreground service (dataSync) keeping user-initiated video downloads alive in the background
 * with live progress, transfer speed, and Pause All / Cancel All actions.
 */
class DownloadForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var lastNotificationUpdateMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? LoopCastApplication ?: return START_NOT_STICKY
        val downloadManager = app.container.downloadManager

        when (intent?.action) {
            ACTION_PAUSE_ALL -> {
                serviceScope.launch {
                    downloadManager.pauseAllDownloads()
                    stopForegroundAndSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_CANCEL_ALL -> {
                serviceScope.launch {
                    downloadManager.cancelAllDownloads()
                    stopForegroundAndSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
        }

        val initialNotification = buildNotification(
            title = "LoopCast Video Downloader",
            content = "Preparing video download...",
            progress = 0,
            indeterminate = true
        )
        startForegroundCompat(initialNotification)
        startObservingDownloads(app)
        return START_STICKY
    }

    private fun startObservingDownloads(app: LoopCastApplication) {
        if (observerJob?.isActive == true) return
        val manager = app.container.downloadManager
        val notificationManager = getSystemService(NotificationManager::class.java)

        observerJob = serviceScope.launch {
            combine(manager.allTasks, manager.liveMetrics, manager.settings) { tasks, metrics, settings ->
                Triple(tasks, metrics, settings)
            }.collect { (tasks, metrics, settings) ->
                val activeTasks = tasks.filter { it.status.isActiveTransfer }
                if (activeTasks.isEmpty() || !settings.notificationsEnabled) {
                    stopForegroundAndSelf()
                    return@collect
                }

                val now = System.currentTimeMillis()
                if (now - lastNotificationUpdateMs < 650L) return@collect
                lastNotificationUpdateMs = now

                val primary = activeTasks.first()
                val live = metrics[primary.id]
                val downloaded = live?.downloadedBytes ?: primary.downloadedBytes
                val total = live?.totalBytes ?: primary.totalBytes
                val speed = live?.speedBytesPerSec ?: primary.speedBytesPerSec

                val percent = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                val indeterminate = total <= 0L || primary.status == DownloadStatus.MERGING
                val title = if (activeTasks.size == 1) {
                    primary.title
                } else {
                    "Downloading ${activeTasks.size} videos"
                }
                val content = when {
                    primary.status == DownloadStatus.MERGING -> "Merging video & audio streams..."
                    total > 0L -> "$percent% • ${formatSpeed(speed)} • ${formatBytes(downloaded)} / ${formatBytes(total)}"
                    else -> "${formatBytes(downloaded)} • ${formatSpeed(speed)}"
                }

                notificationManager.notify(
                    NOTIFICATION_ID,
                    buildNotification(title, content, percent, indeterminate)
                )
            }
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundAndSelf() {
        observerJob?.cancel()
        observerJob = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.downloader_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.downloader_channel_desc)
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(
        title: String,
        content: String,
        progress: Int,
        indeterminate: Boolean
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            10,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pausePending = PendingIntent.getService(
            this,
            11,
            Intent(this, DownloadForegroundService::class.java).setAction(ACTION_PAUSE_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelPending = PendingIntent.getService(
            this,
            12,
            Intent(this, DownloadForegroundService::class.java).setAction(ACTION_CANCEL_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress, indeterminate)
            .setContentIntent(openPending)
            .addAction(0, getString(R.string.action_pause_all_downloads), pausePending)
            .addAction(0, getString(R.string.action_cancel_all_downloads), cancelPending)
            .build()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun formatBytes(bytes: Long): String {
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    private fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "Connecting..."
        return "${formatBytes(bytesPerSec)}/s"
    }

    companion object {
        const val CHANNEL_ID = "loopcast_downloader_channel"
        const val NOTIFICATION_ID = 2042
        const val ACTION_START_OR_UPDATE = "com.example.downloader.ACTION_START_OR_UPDATE"
        const val ACTION_STOP = "com.example.downloader.ACTION_STOP"
        const val ACTION_PAUSE_ALL = "com.example.downloader.ACTION_PAUSE_ALL"
        const val ACTION_CANCEL_ALL = "com.example.downloader.ACTION_CANCEL_ALL"
    }
}
