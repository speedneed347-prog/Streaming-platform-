package com.example.streamingengine.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.example.LoopCastApplication
import com.example.MainActivity
import com.example.R
import com.example.core.common.Formatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class LoopCastForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var statusJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP, ACTION_STOP_ALL -> {
                val app = application as? LoopCastApplication
                if (intent.action == ACTION_STOP_ALL) {
                    app?.container?.streamRouter?.stopAll()
                }
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                acquireWakeLock()
                val notification = buildNotification(
                    activeCount = 0,
                    totalBitrateKbps = 0,
                    videoTitle = "Initializing broadcast..."
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                startNotificationUpdates()
                return START_STICKY
            }
        }
    }

    private fun startNotificationUpdates() {
        if (statusJob?.isActive == true) return
        statusJob = serviceScope.launch {
            val container = (application as? LoopCastApplication)?.container ?: return@launch
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            while (isActive) {
                val activeCount = container.streamRouter.activeDestinationCount()
                val bitrate = container.streamRouter.totalActualBitrateKbps()
                val title = container.streamRouter.pipelineStatus.value.currentVideoTitle
                manager.notify(
                    NOTIFICATION_ID,
                    buildNotification(activeCount, bitrate, title)
                )
                delay(2_000L)
            }
        }
    }

    private fun buildNotification(
        activeCount: Int,
        totalBitrateKbps: Int,
        videoTitle: String
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopAllIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, LoopCastForegroundService::class.java).apply { action = ACTION_STOP_ALL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = if (activeCount > 0) {
            "$activeCount live • ${Formatters.formatBitrateKbps(totalBitrateKbps)} • $videoTitle"
        } else {
            "Broadcast engine standby • $videoTitle"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher_round)
            .setContentTitle("LoopCast Live Broadcasting")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.action_stop_all), stopAllIntent)
            .build()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
        }
        manager.createNotificationChannel(channel)
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LoopCastLive::BroadcastWakeLock").apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L) // 6-hour safety timeout
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    override fun onDestroy() {
        statusJob?.cancel()
        serviceScope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "loopcast_live_broadcast_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.example.loopcast.ACTION_START"
        const val ACTION_STOP = "com.example.loopcast.ACTION_STOP"
        const val ACTION_STOP_ALL = "com.example.loopcast.ACTION_STOP_ALL"
    }
}
