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
import com.example.downloader.model.ApiStatusResponse
import com.example.downloader.model.AudioOutputFormat
import com.example.downloader.model.ContainerFormatChoice
import com.example.downloader.model.DiagnosticsReport
import com.example.downloader.model.DownloadEventDto
import com.example.downloader.model.DownloadStatus
import com.example.downloader.model.DownloadTask
import com.example.downloader.model.DownloadTaskDto
import com.example.downloader.model.DownloaderSettings
import com.example.downloader.model.EngineHealthStatus
import com.example.downloader.model.EngineInitPhase
import com.example.downloader.model.EngineUpdateResult
import com.example.downloader.model.ExtractApiRequest
import com.example.downloader.model.ExtractedFormat
import com.example.downloader.model.ExtractedMediaInfo
import com.example.downloader.model.MediaFormatOption
import com.example.downloader.model.PlaylistApiRequest
import com.example.downloader.model.StorageInfo
import com.example.downloader.model.StorageInfoDto
import com.example.downloader.model.UniversalDownloadRequest
import com.example.downloader.model.UrlAnalysisResult
import com.example.downloader.model.toApiDto
import com.example.downloader.security.DownloadSecurityValidator
import com.example.downloader.server.LocalDownloaderApiClient
import com.example.downloader.server.LocalDownloaderApiHandler
import com.example.downloader.server.LocalDownloaderHttpServer
import com.example.downloader.service.DownloadForegroundService
import com.example.downloader.service.DownloadWorker
import com.example.downloader.storage.DownloadStorageManager
import com.example.downloader.storage.SavedMediaLocation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * High-level Android facade for LoopCast Live's Universal Video Downloader module.
 * Coordinates:
 * - Native yt-dlp (`youtubedl-android`) + bundled Android FFmpeg (`AndroidYtDlpEngine`, `FfmpegMediaProcessor`)
 * - Embedded local HTTP/1.1 + SSE server strictly on `127.0.0.1` (`LocalDownloaderHttpServer`)
 * - Authenticated loopback client (`LocalDownloaderApiClient`)
 * - Persistent Room Queue (`DownloadQueueManager`), Foreground Service, WorkManager, Storage, & Loop Studio import.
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
    private val metadataExtractor: MediaMetadataExtractor,
    val engineLogBuffer: EngineLogBuffer = EngineLogBuffer(),
    val ffmpegProcessor: FfmpegMediaProcessor = FfmpegMediaProcessor(context, engineLogBuffer),
    val ytDlpEngine: UniversalMediaEngine = AndroidYtDlpEngine(
        context = context,
        securityValidator = securityValidator,
        logBuffer = engineLogBuffer,
        ffmpegProcessor = ffmpegProcessor
    )
) : LocalDownloaderApiHandler {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val muxer = MediaStreamMuxer()
    val progressTracker = DownloadProgressTracker()
    private val extractionCache = ConcurrentHashMap<String, ExtractedMediaInfo>()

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
        muxStreams = { video, audio, out ->
            val ffRes = ffmpegProcessor.mergeVideoAndAudio(video, audio, out)
            if (ffRes.success && ffRes.outputFile != null) ffRes.outputFile
            else muxer.muxVideoAndAudio(video, audio, out)
        },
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
        scope = scope,
        universalEngine = ytDlpEngine,
        taskWorkspaceProvider = { taskId -> storageManager.getTaskWorkspaceDirectory(taskId) }
    )

    val localServer = LocalDownloaderHttpServer(
        handler = this,
        logBuffer = engineLogBuffer
    )
    val apiClient: LocalDownloaderApiClient by lazy {
        if (!localServer.isRunning) {
            runCatching { localServer.start() }
        }
        LocalDownloaderApiClient(server = localServer)
    }
    val diagnosticsRunner = EngineDiagnosticsRunner(
        context = context,
        engine = ytDlpEngine,
        ffmpegProcessor = ffmpegProcessor,
        localServer = localServer,
        storageManager = storageManager,
        logBuffer = engineLogBuffer,
        settingsProvider = { settings.first() }
    )

    val engineInitPhaseFlow: StateFlow<EngineInitPhase> = ytDlpEngine.initPhaseFlow
    override val eventsFlow: SharedFlow<DownloadEventDto> = queueManager.eventsFlow

    val allTasks: Flow<List<DownloadTask>> = repository.allTasks
    val historyTasks: Flow<List<DownloadTask>> = historyRepository.historyTasks
    val totalCompletedBytes: Flow<Long> = repository.totalCompletedBytes
    val settings: Flow<DownloaderSettings> = repository.settings
    val liveMetrics: StateFlow<Map<String, LiveTransferMetrics>> = progressTracker.metrics

    init {
        runCatching {
            val port = localServer.start()
            Log.i(TAG, "LoopCast local downloader engine server listening on 127.0.0.1:$port")
        }.onFailure { err ->
            val msg = "Failed to bind local downloader server: ${err.message}"
            Log.e(TAG, msg)
            engineLogBuffer.log("ERROR", "HttpServer", msg)
        }
        scope.launch {
            runCatching { queueManager.recoverInterruptedTasks() }
            runCatching { ytDlpEngine.ensureInitialized() }
                .onFailure { err ->
                    engineLogBuffer.log("ERROR", "EngineInit", "Unhandled init exception: ${err.message ?: err::class.java.simpleName}")
                }
        }
    }

    // --- LocalDownloaderApiHandler implementation (called by LocalDownloaderHttpServer on 127.0.0.1) ---

    override suspend fun handleExtract(request: ExtractApiRequest): Result<ExtractedMediaInfo> {
        val result = ytDlpEngine.extractInfo(request.url.trim(), request.flatPlaylist)
        result.onSuccess { info ->
            extractionCache[request.url.trim()] = info
            extractionCache[info.webpageUrl] = info
        }
        return result
    }

    override suspend fun handleFormats(url: String): Result<List<ExtractedFormat>> {
        val trimmed = url.trim()
        extractionCache[trimmed]?.let { cached ->
            if (cached.formats.isNotEmpty()) return Result.success(cached.formats)
        }
        return handleExtract(ExtractApiRequest(url = trimmed, flatPlaylist = false)).map { it.formats }
    }

    override suspend fun handleStartDownload(request: UniversalDownloadRequest): ApiStatusResponse {
        val cached = extractionCache[request.url.trim()]
        return when (val res = queueManager.enqueueUniversalDownload(request, cached)) {
            is EnqueueDownloadResult.Enqueued -> ApiStatusResponse(
                ok = true,
                message = "Queued '${res.task.title}'.",
                taskId = res.task.id
            )
            is EnqueueDownloadResult.DuplicateDetected -> ApiStatusResponse(
                ok = false,
                message = res.message,
                taskId = res.existingTask.id,
                duplicateDetected = true
            )
            is EnqueueDownloadResult.InsufficientStorage -> ApiStatusResponse(
                ok = false,
                message = res.message,
                insufficientStorage = true
            )
            is EnqueueDownloadResult.Rejected -> ApiStatusResponse(
                ok = false,
                message = res.message
            )
        }
    }

    override suspend fun handleGetDownloads(): List<DownloadTaskDto> {
        return repository.allTasks.first().map { it.toApiDto() }
    }

    override suspend fun handleGetDownloadById(id: String): DownloadTaskDto? {
        return repository.getTaskById(id)?.toApiDto()
    }

    override suspend fun handlePauseDownload(id: String): ApiStatusResponse {
        queueManager.pauseTask(id)
        return ApiStatusResponse(ok = true, message = "Paused download.", taskId = id)
    }

    override suspend fun handleResumeDownload(id: String): ApiStatusResponse {
        queueManager.resumeTask(id)
        return ApiStatusResponse(ok = true, message = "Resumed download.", taskId = id)
    }

    override suspend fun handleCancelDownload(id: String): ApiStatusResponse {
        queueManager.cancelTask(id)
        return ApiStatusResponse(ok = true, message = "Cancelled download.", taskId = id)
    }

    override suspend fun handleRetryDownload(id: String): ApiStatusResponse {
        queueManager.retryTask(id)
        return ApiStatusResponse(ok = true, message = "Retrying download.", taskId = id)
    }

    override suspend fun handlePlaylist(request: PlaylistApiRequest): Result<ExtractedMediaInfo> {
        return handleExtract(ExtractApiRequest(url = request.url, flatPlaylist = true))
    }

    override suspend fun handleGetHistory(): List<DownloadTaskDto> {
        return historyRepository.historyTasks.first().map { it.toApiDto() }
    }

    override suspend fun handleEngineStatus(checkRemoteLatest: Boolean): EngineHealthStatus {
        val status = ytDlpEngine.checkHealth(
            localServerRunning = localServer.isRunning,
            localServerAddress = if (localServer.isRunning) localServer.baseUrl else "Stopped",
            checkRemoteLatest = checkRemoteLatest
        )
        return status.copy(
            localServerUptimeMs = localServer.uptimeMs,
            diagnostics = diagnosticsRunner.getLastReport().checks
        )
    }

    override suspend fun handleEngineInit(): EngineHealthStatus {
        ytDlpEngine.forceReinitialize()
        return handleEngineStatus(checkRemoteLatest = false)
    }

    override suspend fun handleEngineUpdate(): EngineUpdateResult {
        return ytDlpEngine.updateEngine()
    }

    override suspend fun handleRunDiagnostics(): DiagnosticsReport {
        return diagnosticsRunner.runAllDiagnostics()
    }

    override suspend fun handleStorageInfo(): StorageInfoDto {
        val info = getCurrentStorageInfo()
        return StorageInfoDto(
            availableBytes = info.availableBytes,
            totalBytes = info.totalBytes,
            totalDownloadedBytes = info.totalDownloadedBytes,
            folderDisplay = info.folderDisplay
        )
    }

    // --- Bundled Android FFmpeg Post-Processing on Completed Downloads ---

    suspend fun extractAudioFromCompletedDownload(
        task: DownloadTask,
        audioFormat: AudioOutputFormat,
        bitrateKbps: Int
    ): Result<DownloadTask> = withContext(Dispatchers.IO) {
        val uriString = task.localUriString ?: return@withContext Result.failure(IllegalStateException("Source file URI is missing."))
        val tempDir = storageManager.getTaskWorkspaceDirectory("ff_${UUID.randomUUID().toString().take(8)}")
        try {
            val inputExt = task.fileName.substringAfterLast('.', "mp4")
            val inputFile = File(tempDir, "source.$inputExt")
            context.contentResolver.openInputStream(Uri.parse(uriString))?.use { input ->
                FileOutputStream(inputFile).use { output -> input.copyTo(output, 64 * 1024) }
            } ?: return@withContext Result.failure(IllegalStateException("Unable to read source media file."))

            val targetExt = if (audioFormat == AudioOutputFormat.ORIGINAL) "m4a" else audioFormat.ytDlpValue
            val outFile = File(tempDir, "${task.fileName.substringBeforeLast('.')}.$targetExt")
            val ffRes = ffmpegProcessor.extractOrConvertAudio(inputFile, outFile, audioFormat, bitrateKbps)
            if (!ffRes.success || ffRes.outputFile == null) {
                return@withContext Result.failure(IllegalStateException(ffRes.errorMessage ?: "FFmpeg audio extraction failed."))
            }

            val currentSettings = settings.first()
            val mime = when (audioFormat) {
                AudioOutputFormat.MP3 -> "audio/mpeg"
                AudioOutputFormat.WAV -> "audio/wav"
                AudioOutputFormat.FLAC -> "audio/flac"
                AudioOutputFormat.OPUS -> "audio/opus"
                else -> "audio/mp4"
            }
            val saved = storageManager.finalizeDownloadToStorage(
                stagingFile = ffRes.outputFile,
                requestedFileName = outFile.name,
                mimeType = mime,
                customFolderTreeUri = currentSettings.customFolderUri,
                customFolderDisplay = currentSettings.storageFolderDisplay
            )
            val now = System.currentTimeMillis()
            val newTask = DownloadTask(
                id = UUID.randomUUID().toString(),
                sourceUrl = task.sourceUrl,
                downloadUrl = task.downloadUrl,
                fileName = saved.finalFileName,
                title = "${task.title} (${audioFormat.label})",
                providerName = "${task.providerName} • FFmpeg",
                mimeType = mime,
                containerFormat = targetExt.uppercase(Locale.US),
                resolutionLabel = "Audio ${audioFormat.label} ${bitrateKbps}k",
                videoCodec = audioFormat.label,
                hasAudio = true,
                status = DownloadStatus.COMPLETED,
                downloadedBytes = ffRes.outputFile.length(),
                totalBytes = ffRes.outputFile.length(),
                localUriString = saved.uriString,
                storageLocationDisplay = saved.displayLocation,
                thumbnailPath = task.thumbnailPath,
                createdAtMs = now,
                updatedAtMs = now,
                completedAtMs = now
            )
            repository.upsertTask(newTask)
            Result.success(newTask)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    suspend fun convertCompletedVideoContainer(
        task: DownloadTask,
        targetContainer: ContainerFormatChoice
    ): Result<DownloadTask> = withContext(Dispatchers.IO) {
        val uriString = task.localUriString ?: return@withContext Result.failure(IllegalStateException("Source file URI is missing."))
        val tempDir = storageManager.getTaskWorkspaceDirectory("ff_${UUID.randomUUID().toString().take(8)}")
        try {
            val inputExt = task.fileName.substringAfterLast('.', "mp4")
            val inputFile = File(tempDir, "source.$inputExt")
            context.contentResolver.openInputStream(Uri.parse(uriString))?.use { input ->
                FileOutputStream(inputFile).use { output -> input.copyTo(output, 64 * 1024) }
            } ?: return@withContext Result.failure(IllegalStateException("Unable to read source media file."))

            val targetExt = if (targetContainer == ContainerFormatChoice.AUTO) "mp4" else targetContainer.ext
            val outFile = File(tempDir, "${task.fileName.substringBeforeLast('.')}_converted.$targetExt")
            val ffRes = ffmpegProcessor.convertContainer(inputFile, outFile, targetContainer)
            if (!ffRes.success || ffRes.outputFile == null) {
                return@withContext Result.failure(IllegalStateException(ffRes.errorMessage ?: "FFmpeg conversion failed."))
            }

            val currentSettings = settings.first()
            val mime = when (targetExt) {
                "webm" -> "video/webm"
                "mkv" -> "video/x-matroska"
                else -> "video/mp4"
            }
            val saved = storageManager.finalizeDownloadToStorage(
                stagingFile = ffRes.outputFile,
                requestedFileName = outFile.name,
                mimeType = mime,
                customFolderTreeUri = currentSettings.customFolderUri,
                customFolderDisplay = currentSettings.storageFolderDisplay
            )
            val now = System.currentTimeMillis()
            val newTask = DownloadTask(
                id = UUID.randomUUID().toString(),
                sourceUrl = task.sourceUrl,
                downloadUrl = task.downloadUrl,
                fileName = saved.finalFileName,
                title = "${task.title} (${targetExt.uppercase(Locale.US)})",
                providerName = "${task.providerName} • FFmpeg",
                mimeType = mime,
                containerFormat = targetExt.uppercase(Locale.US),
                resolutionLabel = task.resolutionLabel,
                width = task.width,
                height = task.height,
                videoCodec = task.videoCodec,
                fps = task.fps,
                hasAudio = task.hasAudio,
                status = DownloadStatus.COMPLETED,
                downloadedBytes = ffRes.outputFile.length(),
                totalBytes = ffRes.outputFile.length(),
                localUriString = saved.uriString,
                storageLocationDisplay = saved.displayLocation,
                thumbnailPath = task.thumbnailPath,
                createdAtMs = now,
                updatedAtMs = now,
                completedAtMs = now
            )
            val imported = runCatching {
                importCompletedDownloadToLibrary(newTask, saved, currentSettings)
            }.getOrDefault(LibraryImportOutcome(null, task.thumbnailPath))

            val finalTask = newTask.copy(
                mediaLibraryVideoId = imported.videoId,
                thumbnailPath = imported.thumbnailPath ?: task.thumbnailPath
            )
            repository.upsertTask(finalTask)
            Result.success(finalTask)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // --- Existing Public Facade Methods (Preserved) ---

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

    suspend fun ensureImportedToLibrary(task: DownloadTask): String? {
        if (!task.mimeType.startsWith("video/", ignoreCase = true)) return null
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
        if (!task.mimeType.startsWith("video/", ignoreCase = true)) {
            return LibraryImportOutcome(videoId = null, thumbnailPath = task.thumbnailPath)
        }
        val existingVideos = videoLibraryRepository.videos.first()
        val duplicate = existingVideos.firstOrNull { video ->
            video.uriString == saved.uriString ||
                (video.title.equals(saved.finalFileName, ignoreCase = true) && video.fileSizeBytes == task.downloadedBytes)
        }
        if (duplicate != null) {
            return LibraryImportOutcome(videoId = duplicate.id, thumbnailPath = duplicate.thumbnailPath)
        }

        val extracted = runCatching {
            metadataExtractor.extractLocalVideo(Uri.parse(saved.uriString))
        }.getOrNull()

        val thumbPath = if (settings.autoGenerateThumbnail) extracted?.thumbnailPath ?: task.thumbnailPath else null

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
            val currentSettings = runCatching { settings.first() }.getOrNull()
            val notificationsAllowed = currentSettings?.notificationsEnabled ?: true
            val bgAllowed = currentSettings?.backgroundDownloadingEnabled ?: true
            runCatching {
                val intent = Intent(context, DownloadForegroundService::class.java)
                if (activeCount > 0 && notificationsAllowed && bgAllowed) {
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
