package com.example.downloader.engine

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.local.MediaMetadataExtractor
import com.example.domain.model.VideoSource
import com.example.domain.repository.VideoLibraryRepository
import com.example.downloader.analyzer.UrlAnalyzer
import com.example.downloader.data.DownloadHistoryRepository
import com.example.downloader.data.DownloadPreferencesManager
import com.example.downloader.data.DownloaderRepository
import com.example.downloader.model.DownloadTask
import com.example.downloader.model.DownloaderSettings
import com.example.downloader.model.MediaFormatOption
import com.example.downloader.model.StorageInfo
import com.example.downloader.model.UrlAnalysisResult
import com.example.downloader.security.DownloadSecurityValidator
import com.example.downloader.service.DownloadForegroundService
import com.example.downloader.service.DownloadWorker
import com.example.downloader.storage.DownloadStorageManager
import com.example.downloader.storage.SavedMediaLocation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * High-level Android facade for LoopCast Live's Video Downloader module.
 * Coordinates UrlAnalyzer, DownloadQueueManager, DownloadForegroundService, WorkManager,
 * DownloadStorageManager, DataStore settings, and automatic Media Library registration.
 */
class DownloadManager(
    private val context: Context,
    private val repository: DownloaderRepository,
    val historyRepository: DownloadHistoryRepository,
    val preferencesManager: DownloadPreferencesManager,
    val storageManager: DownloadStorageManager,
    val urlAnalyzer: UrlAnalyzer,
    private val securityValidator: DownloadSecurityValidator,
    private val videoLibraryRepository: VideoLibraryRepository,
    private val metadataExtractor: MediaMetadataExtractor
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val muxer = MediaStreamMuxer()
    val progressTracker = DownloadProgressTracker()

    private val queueManager = DownloadQueueManager(
        repository = repository,
        downloader = DirectHttpDownloader(
            securityValidator = securityValidator,
            minFreeBufferBytes = DownloadStorageManager.MIN_FREE_SPACE_BUFFER_BYTES
        ),
        validator = DownloadValidator(securityValidator),
        progressTracker = progressTracker,
        securityValidator = securityValidator,
        stagingFileProvider = { taskId, ext -> storageManager.getStagingFile(taskId, ext) },
        deleteStagingFile = { path -> storageManager.deleteStagingFile(path) },
        deleteStoredMedia = { uri -> storageManager.deleteStoredMedia(uri) },
        availableStorageBytesProvider = { storageManager.getAvailableBytes() },
        minFreeBufferBytes = DownloadStorageManager.MIN_FREE_SPACE_BUFFER_BYTES,
        finalizeFile = { staging, fileName, mime, settings ->
            storageManager.finalizeDownloadToStorage(
                stagingFile = staging,
                requestedFileName = fileName,
                mimeType = mime,
                customFolderTreeUri = settings.customFolderUri,
                customFolderDisplay = settings.storageFolderDisplay
            )
        },
        muxStreams = { video, audio, out -> muxer.muxVideoAndAudio(video, audio, out) },
        onImportToLibrary = { task, saved, settings ->
            importCompletedDownloadToLibrary(task, saved, settings)
        },
        authHeadersProvider = { url ->
            val token = preferencesManager.getCustomBearerToken()
            if (!token.isNullOrBlank() && url.startsWith("https://", ignoreCase = true)) {
                mapOf("Authorization" to "Bearer $token")
            } else {
                emptyMap()
            }
        },
        networkGateCheck = { wifiOnly -> checkNetworkGate(wifiOnly) },
        onScheduleDeferredWork = { wifiOnly -> enqueueDeferredWork(wifiOnly) },
        onActiveTransferCountChanged = { activeCount -> syncForegroundService(activeCount) },
        scope = scope
    )

    val allTasks: Flow<List<DownloadTask>> = repository.allTasks
    val historyTasks: Flow<List<DownloadTask>> = historyRepository.historyTasks
    val totalCompletedBytes: Flow<Long> = repository.totalCompletedBytes
    val settings: Flow<DownloaderSettings> = repository.settings
    val liveMetrics: StateFlow<Map<String, LiveTransferMetrics>> = progressTracker.metrics

    init {
        scope.launch {
            runCatching { queueManager.recoverInterruptedTasks() }
        }
    }

    suspend fun analyzeUrl(url: String): UrlAnalysisResult = urlAnalyzer.analyze(url)

    suspend fun enqueueDownload(
        analysis: UrlAnalysisResult.Success,
        format: MediaFormatOption,
        allowDuplicateOverride: Boolean = false
    ): EnqueueDownloadResult {
        return queueManager.enqueueDownload(analysis, format, allowDuplicateOverride)
    }

    suspend fun pauseDownload(taskId: String) = queueManager.pauseTask(taskId)

    suspend fun resumeDownload(taskId: String) = queueManager.resumeTask(taskId)

    suspend fun cancelDownload(taskId: String) = queueManager.cancelTask(taskId)

    suspend fun retryDownload(taskId: String) = queueManager.retryTask(taskId)

    suspend fun pauseAllDownloads() = queueManager.pauseAll()

    suspend fun cancelAllDownloads() = queueManager.cancelAll()

    suspend fun deleteDownload(taskId: String, deleteLocalFile: Boolean = false) =
        queueManager.deleteTask(taskId, deleteLocalFile)

    suspend fun clearHistory() = historyRepository.clearAllHistory()

    suspend fun processPendingQueueAndWait() {
        queueManager.processQueue()
        queueManager.awaitAllActive()
    }

    suspend fun getCurrentStorageInfo(): StorageInfo {
        val currentSettings = settings.first()
        val downloaded = totalCompletedBytes.first()
        return storageManager.getStorageInfo(downloaded, currentSettings.storageFolderDisplay)
    }

    fun isOnMeteredNetwork(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val isUnmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        return hasInternet && !isUnmetered
    }

    fun checkNetworkGate(wifiOnly: Boolean): NetworkGateStatus {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return NetworkGateStatus.READY
        val network = cm.activeNetwork ?: return NetworkGateStatus.OFFLINE
        val caps = cm.getNetworkCapabilities(network) ?: return NetworkGateStatus.OFFLINE
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return NetworkGateStatus.OFFLINE
        }
        if (wifiOnly && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) {
            return NetworkGateStatus.WAIT_FOR_WIFI
        }
        return NetworkGateStatus.READY
    }

    fun openDownloadedMedia(task: DownloadTask): Boolean {
        val uri = task.localUriString ?: return false
        return runCatching {
            val intent = storageManager.buildOpenIntent(uri, task.mimeType)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun shareDownloadedMedia(task: DownloadTask): Boolean {
        val uri = task.localUriString ?: return false
        return runCatching {
            val intent = storageManager.buildShareIntent(uri, task.mimeType, task.title)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /**
     * Registers a completed & validated download into LoopCast Live's Media Library (with deduplication)
     * so it is immediately available as a source for single-video or playlist Live Streaming.
     */
    suspend fun ensureImportedToLibrary(task: DownloadTask): String? {
        if (!task.mediaLibraryVideoId.isNullOrBlank()) {
            val existing = videoLibraryRepository.videos.first().firstOrNull { it.id == task.mediaLibraryVideoId }
            if (existing != null) return existing.id
        }
        val uri = task.localUriString ?: return null
        val saved = SavedMediaLocation(
            uriString = uri,
            displayLocation = task.storageLocationDisplay,
            finalFileName = task.fileName
        )
        val currentSettings = settings.first().copy(autoImportToLibrary = true)
        val imported = importCompletedDownloadToLibrary(task, saved, currentSettings)
        if (imported.videoId != null) {
            repository.upsertTask(
                task.copy(
                    mediaLibraryVideoId = imported.videoId,
                    thumbnailPath = imported.thumbnailPath ?: task.thumbnailPath,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
        }
        return imported.videoId
    }

    private suspend fun importCompletedDownloadToLibrary(
        task: DownloadTask,
        saved: SavedMediaLocation,
        settings: DownloaderSettings
    ): LibraryImportOutcome {
        val existingVideos = videoLibraryRepository.videos.first()
        val duplicate = existingVideos.firstOrNull { video ->
            video.uriString == saved.uriString ||
                (video.title.equals(saved.finalFileName, ignoreCase = true) && video.fileSizeBytes == task.downloadedBytes)
        }
        if (duplicate != null) {
            return LibraryImportOutcome(videoId = duplicate.id, thumbnailPath = duplicate.thumbnailPath)
        }

        // Extract real local video metadata & thumbnail via Android MediaMetadataRetriever/MediaExtractor
        val extracted = runCatching {
            metadataExtractor.extractLocalVideo(Uri.parse(saved.uriString))
        }.getOrNull()

        val thumbPath = if (settings.autoGenerateThumbnail) extracted?.thumbnailPath else null

        if (!settings.autoImportToLibrary) {
            return LibraryImportOutcome(videoId = null, thumbnailPath = thumbPath)
        }

        val videoSource = if (extracted != null) {
            extracted.copy(
                title = task.title.ifBlank { saved.finalFileName },
                uriString = saved.uriString,
                isRemote = false,
                width = if (extracted.width > 0) extracted.width else task.width,
                height = if (extracted.height > 0) extracted.height else task.height,
                fps = if (extracted.fps > 0) extracted.fps else task.fps.coerceAtLeast(30),
                fileSizeBytes = if (extracted.fileSizeBytes > 0L) extracted.fileSizeBytes else task.downloadedBytes,
                thumbnailPath = thumbPath
            )
        } else {
            VideoSource(
                title = task.title.ifBlank { saved.finalFileName },
                uriString = saved.uriString,
                isRemote = false,
                durationMs = 0L,
                width = task.width,
                height = task.height,
                fps = task.fps.coerceAtLeast(30),
                bitrateBps = 0L,
                mimeType = task.mimeType,
                codec = task.videoCodec,
                fileSizeBytes = task.downloadedBytes,
                thumbnailPath = thumbPath
            )
        }

        videoLibraryRepository.upsertVideo(videoSource)
        return LibraryImportOutcome(videoId = videoSource.id, thumbnailPath = videoSource.thumbnailPath)
    }

    private fun enqueueDeferredWork(wifiOnly: Boolean) {
        runCatching {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                DownloadWorker.UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }.onFailure { err ->
            Log.w(TAG, "Unable to schedule deferred WorkManager download: ${err.message}")
        }
    }

    private fun syncForegroundService(activeCount: Int) {
        scope.launch {
            val notificationsAllowed = runCatching { settings.first().notificationsEnabled }.getOrDefault(true)
            runCatching {
                val intent = Intent(context, DownloadForegroundService::class.java)
                if (activeCount > 0 && notificationsAllowed) {
                    intent.action = DownloadForegroundService.ACTION_START_OR_UPDATE
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    intent.action = DownloadForegroundService.ACTION_STOP
                    context.startService(intent)
                }
            }.onFailure { err ->
                Log.w(TAG, "Foreground download service sync skipped: ${err.message}")
            }
        }
    }

    companion object {
        private const val TAG = "DownloadManager"
    }
}
