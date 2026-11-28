package com.example.downloader.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.LoopCastApplication

/**
 * WorkManager worker for network-constrained / Wi-Fi-only deferred downloads.
 * Automatically resumes queued downloads once network constraints are satisfied.
 */
class DownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? LoopCastApplication ?: return Result.failure()
        return try {
            app.container.downloadManager.processPendingQueueAndWait()
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "loopcast_deferred_video_downloads"
    }
}
