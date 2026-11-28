package com.example.downloader.engine

import com.example.downloader.data.DownloaderRepository
import com.example.downloader.model.AudioOutputFormat
import com.example.downloader.model.ContainerFormatChoice
import com.example.downloader.model.DownloadEventDto
import com.example.downloader.model.DownloadMode
import com.example.downloader.model.DownloadStatus
import com.example.downloader.model.DownloadTask
import com.example.downloader.model.DownloaderSettings
import com.example.downloader.model.ExtractedMediaInfo
import com.example.downloader.model.MediaFormatOption
import com.example.downloader.model.QualityTier
import com.example.downloader.model.UniversalDownloadRequest
import com.example.downloader.model.UrlAnalysisResult
import com.example.downloader.security.DownloadSecurityValidator
import com.example.downloader.storage.SavedMediaLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

sealed class EnqueueDownloadResult {
    data class Enqueued(val task: DownloadTask) : EnqueueDownloadResult()
    data class DuplicateDetected(val existingTask: DownloadTask, val message: String) : EnqueueDownloadResult()
    data class InsufficientStorage(val message: String) : EnqueueDownloadResult()
    data class Rejected(val message: String) : EnqueueDownloadResult()
}

enum class NetworkGateStatus {
    READY,
    WAIT_FOR_WIFI,
    OFFLINE
}

data class LibraryImportOutcome(
    val videoId: String?,
    val thumbnailPath: String?
)

/**
 * Pure coroutine download queue & concurrency orchestrator.
 * Supports both:
 * 1) Universal yt-dlp + FFmpeg extraction/download jobs (YouTube, Facebook, Instagram, TikTok, playlists, live, audio, etc.)
 * 2) Direct HTTP Range streaming downloads with optional native MediaMuxer merge.
 * Emits real-time DownloadEventDto notifications for the local 127.0.0.1 SSE `/api/events` stream.
 */
class DownloadQueueManager(
    private val repository: DownloaderRepository,
    private val downloader: DirectHttpDownloader,
    private val validator: DownloadValidator,
    private val progressTracker: DownloadProgressTracker,
    private val securityValidator: DownloadSecurityValidator,
    private val stagingFileProvider: (taskId: String, ext: String) -> File,
    private val deleteStagingFile: (String?) -> Unit,
    private val deleteStoredMedia: (String?) -> Unit,
    private val availableStorageBytesProvider: () -> Long,
    private val minFreeBufferBytes: Long = 50L * 1024L * 1024L,
    private val finalizeFile: suspend (stagingFile: File, fileName: String, mimeType: String, settings: DownloaderSettings) -> SavedMediaLocation,
    private val muxStreams: suspend (videoFile: File, audioFile: File, outputFile: File) -> File,
    private val onImportToLibrary: suspend (task: DownloadTask, saved: SavedMediaLocation, settings: DownloaderSettings) -> LibraryImportOutcome,
    private val authHeadersProvider: suspend (url: String) -> Map<String, String> = { emptyMap() },
    private val networkGateCheck: (wifiOnly: Boolean) -> NetworkGateStatus = { NetworkGateStatus.READY },
    private val onScheduleDeferredWork: (wifiOnly: Boolean) -> Unit = {},
    private val onActiveTransferCountChanged: (Int) -> Unit = {},
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val universalEngine: UniversalMediaEngine? = null,
    private val taskWorkspaceProvider: (taskId: String) -> File = { taskId ->
        File(stagingFileProvider(taskId, "tmp").parentFile, "job_${taskId.replace(Regex("[^A-Za-z0-9\\-_]"), "")}").apply { mkdirs() }
    }
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val queueMutex = Mutex()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val universalRequests = ConcurrentHashMap<String, UniversalDownloadRequest>()
    private val pausedTaskIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val cancelledTaskIds = Collections.synchronizedSet(mutableSetOf<String>())

    private val _eventsFlow = MutableSharedFlow<DownloadEventDto>(extraBufferCapacity = 128)
    val eventsFlow: SharedFlow<DownloadEventDto> = _eventsFlow.asSharedFlow()

    suspend fun recoverInterruptedTasks() {
        val currentTasks = repository.allTasks.first()
        currentTasks.filter { it.status.isActiveTransfer }.forEach { task ->
            val updated = task.copy(
                status = DownloadStatus.PAUSED,
                speedBytesPerSec = 0L,
                etaSeconds = -1L,
                rangeResumeNotice = if (task.supportsRangeResume) {
                    "Interrupted download ready to resume."
                } else {
                    "Interrupted download will restart from 0% when resumed."
                },
                updatedAtMs = System.currentTimeMillis()
            )
            repository.upsertTask(updated)
            emitTaskEvent("status", updated)
        }
    }

    /**
     * Enqueues a Universal yt-dlp + FFmpeg download task (any supported website, social platform,
     * playlist entry, live stream, audio extraction, or direct media URL).
     */
    suspend fun enqueueUniversalDownload(
        request: UniversalDownloadRequest,
        metadata: ExtractedMediaInfo? = null
    ): EnqueueDownloadResult {
        if (universalEngine == null) {
            return EnqueueDownloadResult.Rejected("Universal yt-dlp engine is not configured.")
        }

        val settings = repository.settings.first()

        // Enforce maximum queue size
        val pendingCount = repository.allTasks.first().count { !it.status.isTerminal }
        if (pendingCount >= settings.maxQueueSize.coerceIn(5, 200)) {
            return EnqueueDownloadResult.Rejected(
                "Download queue limit reached (${settings.maxQueueSize} active/queued items). Adjust Max Queue Size in Settings or wait for items to complete."
            )
        }

        val resolvedTitle = request.title?.takeIf { it.isNotBlank() }
            ?: metadata?.title?.takeIf { it.isNotBlank() }
            ?: request.url.substringAfterLast('/').substringBefore('?').ifBlank { "Universal Media" }

        val targetExt = expectedExtensionForUniversalRequest(request)
        val rawFileName = buildUniversalFileName(resolvedTitle, request, targetExt)
        val safeFileName = securityValidator.sanitizeFileName(rawFileName, targetExt)

        // Duplicate detection by URL (unless overridden or different mode/audio-only)
        if (settings.duplicateDetectionEnabled && !request.allowDuplicateOverride) {
            val existingByUrl = repository.findTasksByUrl(request.url)
                .filter { it.status != DownloadStatus.CANCELLED && it.status != DownloadStatus.FAILED }
                .firstOrNull { existing ->
                    val existingIsAudio = existing.mimeType.startsWith("audio/", ignoreCase = true)
                    val newIsAudio = request.mode == DownloadMode.AUDIO_ONLY
                    existingIsAudio == newIsAudio
                }
            if (existingByUrl != null) {
                val stateLabel = existingByUrl.status.name.lowercase(Locale.US)
                return EnqueueDownloadResult.DuplicateDetected(
                    existingTask = existingByUrl,
                    message = "This media URL is already $stateLabel (${existingByUrl.fileName})."
                )
            }
        }

        // Pre-enqueue storage check
        val available = availableStorageBytesProvider()
        val estimatedSize = estimateSizeForRequest(request, metadata)
        val required = if (estimatedSize > 0L) estimatedSize else 0L
        if (available < required + minFreeBufferBytes) {
            val reason = "Insufficient storage space (${formatBytes(available)} free" +
                if (required > 0L) ", requires ${formatBytes(required)} + safety buffer)." else ")."
            return EnqueueDownloadResult.InsufficientStorage(reason)
        }

        val taskId = UUID.randomUUID().toString()
        val workspaceDir = taskWorkspaceProvider(taskId)
        val now = System.currentTimeMillis()
        val serializedRequest = YTDLP_REQ_PREFIX + json.encodeToString(request)

        val resolutionLabel = when {
            request.isLiveRecording -> "LIVE" + if (request.liveRecordDurationSec > 0) " (${request.liveRecordDurationSec}s)" else ""
            request.mode == DownloadMode.AUDIO_ONLY -> "Audio ${request.audioFormat.label} ${request.audioBitrateKbps}k"
            request.maxHeightPx != null && request.maxHeightPx > 0 -> QualityTier.fromHeight(request.maxHeightPx).displayLabel
            request.mode == DownloadMode.VIDEO_ONLY -> "Best Video Only"
            request.mode == DownloadMode.ORIGINAL -> "Original"
            request.mode == DownloadMode.CUSTOM && !request.selectedFormatId.isNullOrBlank() -> "Format ${request.selectedFormatId}"
            else -> "Best Available"
        }

        val mimeType = if (request.mode == DownloadMode.AUDIO_ONLY) {
            audioMimeType(request.audioFormat)
        } else {
            videoMimeType(targetExt)
        }

        val task = DownloadTask(
            id = taskId,
            sourceUrl = request.url,
            downloadUrl = request.url,
            audioStreamUrl = null,
            fileName = safeFileName,
            title = resolvedTitle,
            providerName = request.extractorName?.takeIf { it.isNotBlank() }
                ?: metadata?.extractorName
                ?: "yt-dlp",
            mimeType = mimeType,
            containerFormat = targetExt.uppercase(Locale.US),
            resolutionLabel = resolutionLabel,
            width = metadata?.formats?.firstOrNull { it.height == request.maxHeightPx }?.width ?: 0,
            height = request.maxHeightPx ?: (metadata?.availableHeights?.firstOrNull() ?: 0),
            videoCodec = if (request.mode == DownloadMode.AUDIO_ONLY) request.audioFormat.label else "Auto",
            fps = metadata?.formats?.firstOrNull { it.height == request.maxHeightPx }?.fps ?: 0,
            hasAudio = request.mode != DownloadMode.VIDEO_ONLY,
            status = DownloadStatus.QUEUED,
            downloadedBytes = 0L,
            totalBytes = estimatedSize,
            supportsRangeResume = !request.isLiveRecording && (metadata?.supportsResume ?: true),
            stagingFilePath = workspaceDir.absolutePath,
            storageLocationDisplay = if (request.mode == DownloadMode.AUDIO_ONLY && settings.customFolderUri.isNullOrBlank()) {
                "Music/LoopCast Live/"
            } else {
                settings.storageFolderDisplay
            },
            thumbnailPath = request.thumbnailUrl ?: metadata?.thumbnailUrl,
            eTag = serializedRequest,
            createdAtMs = now,
            updatedAtMs = now
        )

        universalRequests[taskId] = request
        repository.upsertTask(task)
        emitTaskEvent("queued", task)
        processQueue()
        return EnqueueDownloadResult.Enqueued(task)
    }

    /**
     * Direct HTTP enqueue path (preserved for direct MP4/WebM links & full backward compatibility).
     */
    suspend fun enqueueDownload(
        analysis: UrlAnalysisResult.Success,
        format: MediaFormatOption,
        allowDuplicateOverride: Boolean = false
    ): EnqueueDownloadResult {
        val settings = repository.settings.first()

        val pendingCount = repository.allTasks.first().count { !it.status.isTerminal }
        if (pendingCount >= settings.maxQueueSize.coerceIn(5, 200)) {
            return EnqueueDownloadResult.Rejected(
                "Download queue limit reached (${settings.maxQueueSize} active/queued items)."
            )
        }

        val ext = extensionForContainer(format.containerFormat, format.mimeType)
        val rawFileName = buildDefaultFileName(analysis.title, format.qualityTier.name, ext)
        val safeFileName = securityValidator.sanitizeFileName(rawFileName, ext)

        // Duplicate detection by URL and completed filename
        if (settings.duplicateDetectionEnabled && !allowDuplicateOverride) {
            val matchingUrlTasks = repository.findTasksByUrl(format.videoUrl)
                .filter { it.status != DownloadStatus.CANCELLED && it.status != DownloadStatus.FAILED }
            val existingByUrl = matchingUrlTasks.firstOrNull()
            if (existingByUrl != null) {
                val stateLabel = existingByUrl.status.name.lowercase(Locale.US)
                return EnqueueDownloadResult.DuplicateDetected(
                    existingTask = existingByUrl,
                    message = "This media URL is already $stateLabel (${existingByUrl.fileName})."
                )
            }
            val existingByName = repository.findCompletedByFileName(safeFileName)
            if (existingByName != null) {
                return EnqueueDownloadResult.DuplicateDetected(
                    existingTask = existingByName,
                    message = "A completed download named '${existingByName.fileName}' already exists."
                )
            }
        }

        // Pre-enqueue storage check
        val available = availableStorageBytesProvider()
        val required = if (format.estimatedSizeBytes > 0L) format.estimatedSizeBytes else 0L
        if (available < required + minFreeBufferBytes) {
            val reason = "Insufficient storage space (${formatBytes(available)} free" +
                if (required > 0L) ", requires ${formatBytes(required)} + safety buffer)." else ")."
            return EnqueueDownloadResult.InsufficientStorage(reason)
        }

        val taskId = UUID.randomUUID().toString()
        val stagingFile = stagingFileProvider(taskId, "part")
        val now = System.currentTimeMillis()
        val task = DownloadTask(
            id = taskId,
            sourceUrl = analysis.sourceUrl,
            downloadUrl = format.videoUrl,
            audioStreamUrl = format.audioUrl,
            fileName = safeFileName,
            title = analysis.title,
            providerName = analysis.providerName,
            mimeType = format.mimeType,
            containerFormat = format.containerFormat,
            resolutionLabel = format.resolutionLabel,
            width = format.width,
            height = format.height,
            videoCodec = format.videoCodec,
            fps = format.fps,
            hasAudio = format.hasAudio,
            status = DownloadStatus.QUEUED,
            downloadedBytes = 0L,
            totalBytes = format.estimatedSizeBytes,
            supportsRangeResume = format.supportsRangeResume,
            stagingFilePath = stagingFile.absolutePath,
            storageLocationDisplay = settings.storageFolderDisplay,
            createdAtMs = now,
            updatedAtMs = now
        )

        repository.upsertTask(task)
        emitTaskEvent("queued", task)
        processQueue()
        return EnqueueDownloadResult.Enqueued(task)
    }

    suspend fun processQueue() {
        queueMutex.withLock {
            val settings = repository.settings.first()
            val queued = repository.getQueuedTasks()
            if (queued.isEmpty()) {
                onActiveTransferCountChanged(activeJobs.size)
                return
            }

            when (networkGateCheck(settings.wifiOnly)) {
                NetworkGateStatus.WAIT_FOR_WIFI -> {
                    queued.forEach { task ->
                        if (task.rangeResumeNotice != WIFI_WAITING_NOTICE) {
                            repository.upsertTask(
                                task.copy(
                                    rangeResumeNotice = WIFI_WAITING_NOTICE,
                                    updatedAtMs = System.currentTimeMillis()
                                )
                            )
                        }
                    }
                    onScheduleDeferredWork(true)
                    onActiveTransferCountChanged(activeJobs.size)
                    return
                }
                NetworkGateStatus.OFFLINE -> {
                    queued.forEach { task ->
                        if (task.rangeResumeNotice != OFFLINE_WAITING_NOTICE) {
                            repository.upsertTask(
                                task.copy(
                                    rangeResumeNotice = OFFLINE_WAITING_NOTICE,
                                    updatedAtMs = System.currentTimeMillis()
                                )
                            )
                        }
                    }
                    onScheduleDeferredWork(settings.wifiOnly)
                    onActiveTransferCountChanged(activeJobs.size)
                    return
                }
                NetworkGateStatus.READY -> Unit
            }

            val maxSlots = settings.maxConcurrentDownloads.coerceIn(1, 5)
            for (task in queued) {
                if (activeJobs.size >= maxSlots) break
                if (activeJobs.containsKey(task.id)) continue

                pausedTaskIds.remove(task.id)
                cancelledTaskIds.remove(task.id)

                val job = scope.launch {
                    try {
                        executeTask(task.id)
                    } finally {
                        activeJobs.remove(task.id)
                        progressTracker.remove(task.id)
                        onActiveTransferCountChanged(activeJobs.size)
                        processQueue()
                    }
                }
                activeJobs[task.id] = job
            }
            onActiveTransferCountChanged(activeJobs.size)
        }
    }

    /**
     * Suspends until all currently active downloads finish (used by WorkManager worker & deterministic tests).
     */
    suspend fun awaitAllActive() {
        while (true) {
            val snapshot = activeJobs.values.toList()
            if (snapshot.isEmpty()) break
            snapshot.forEach { it.join() }
        }
    }

    suspend fun pauseTask(taskId: String) {
        val task = repository.getTaskById(taskId) ?: return
        if (task.status == DownloadStatus.COMPLETED || task.status == DownloadStatus.CANCELLED) return

        pausedTaskIds.add(taskId)
        universalEngine?.cancelProcess(taskId)
        val runningJob = activeJobs[taskId]
        if (runningJob != null) {
            runningJob.cancel()
        } else {
            val paused = task.copy(
                status = DownloadStatus.PAUSED,
                speedBytesPerSec = 0L,
                etaSeconds = -1L,
                updatedAtMs = System.currentTimeMillis()
            )
            repository.upsertTask(paused)
            progressTracker.remove(taskId)
            emitTaskEvent("paused", paused)
        }
    }

    suspend fun resumeTask(taskId: String) {
        val task = repository.getTaskById(taskId) ?: return
        if (task.status != DownloadStatus.PAUSED && task.status != DownloadStatus.FAILED) return
        pausedTaskIds.remove(taskId)
        cancelledTaskIds.remove(taskId)

        val notice = if (task.downloadedBytes > 0L && !task.supportsRangeResume) {
            "Source does not support byte-range resume; restarting from 0%."
        } else {
            null
        }
        val resumed = task.copy(
            status = DownloadStatus.QUEUED,
            errorMessage = null,
            rangeResumeNotice = notice,
            speedBytesPerSec = 0L,
            etaSeconds = -1L,
            updatedAtMs = System.currentTimeMillis()
        )
        repository.upsertTask(resumed)
        emitTaskEvent("queued", resumed)
        processQueue()
    }

    suspend fun cancelTask(taskId: String) {
        val task = repository.getTaskById(taskId) ?: return
        cancelledTaskIds.add(taskId)
        pausedTaskIds.remove(taskId)
        universalEngine?.cancelProcess(taskId)

        val runningJob = activeJobs[taskId]
        if (runningJob != null) {
            runningJob.cancel()
        } else {
            deleteStagingFile(task.stagingFilePath)
            universalRequests.remove(taskId)
            val cancelled = task.copy(
                status = DownloadStatus.CANCELLED,
                speedBytesPerSec = 0L,
                etaSeconds = -1L,
                errorMessage = "Cancelled by user.",
                updatedAtMs = System.currentTimeMillis()
            )
            repository.upsertTask(cancelled)
            progressTracker.remove(taskId)
            emitTaskEvent("cancelled", cancelled)
        }
    }

    suspend fun retryTask(taskId: String) {
        val task = repository.getTaskById(taskId) ?: return
        if (task.status != DownloadStatus.FAILED && task.status != DownloadStatus.CANCELLED) return
        pausedTaskIds.remove(taskId)
        cancelledTaskIds.remove(taskId)

        val isUniversal = resolveUniversalRequest(task) != null
        val keepPartial = task.status == DownloadStatus.FAILED && task.supportsRangeResume
        if (!keepPartial) {
            deleteStagingFile(task.stagingFilePath)
        }

        val stagingPath = if (isUniversal) {
            taskWorkspaceProvider(task.id).absolutePath
        } else {
            (task.stagingFilePath?.let { File(it) } ?: stagingFileProvider(task.id, "part")).absolutePath
        }
        val existingLen = if (!isUniversal && keepPartial && File(stagingPath).exists()) File(stagingPath).length() else 0L

        val retried = task.copy(
            status = DownloadStatus.QUEUED,
            downloadedBytes = existingLen,
            speedBytesPerSec = 0L,
            etaSeconds = -1L,
            errorMessage = null,
            rangeResumeNotice = null,
            stagingFilePath = stagingPath,
            updatedAtMs = System.currentTimeMillis()
        )
        repository.upsertTask(retried)
        emitTaskEvent("queued", retried)
        processQueue()
    }

    suspend fun pauseAll() {
        val tasks = repository.allTasks.first()
        tasks.filter { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
            .forEach { pauseTask(it.id) }
    }

    suspend fun cancelAll() {
        val tasks = repository.allTasks.first()
        tasks.filter { !it.status.isTerminal }
            .forEach { cancelTask(it.id) }
    }

    suspend fun deleteTask(taskId: String, deleteLocalFile: Boolean = false) {
        val task = repository.getTaskById(taskId) ?: return
        universalEngine?.cancelProcess(taskId)
        if (activeJobs.containsKey(taskId)) {
            cancelledTaskIds.add(taskId)
            activeJobs[taskId]?.cancel()
        }
        deleteStagingFile(task.stagingFilePath)
        universalRequests.remove(taskId)
        if (deleteLocalFile) {
            deleteStoredMedia(task.localUriString)
        }
        progressTracker.remove(taskId)
        repository.deleteTask(taskId)
    }

    private suspend fun executeTask(taskId: String) {
        val initialTask = repository.getTaskById(taskId) ?: return
        val universalReq = resolveUniversalRequest(initialTask)
        if (universalReq != null && universalEngine != null) {
            executeUniversalTask(initialTask, universalReq, universalEngine)
        } else {
            executeDirectHttpTask(initialTask)
        }
    }

    private suspend fun executeUniversalTask(
        initialTask: DownloadTask,
        request: UniversalDownloadRequest,
        engine: UniversalMediaEngine
    ) {
        val taskId = initialTask.id
        val settings = repository.settings.first()
        val workspaceDir = initialTask.stagingFilePath?.let { File(it) } ?: taskWorkspaceProvider(taskId)
        workspaceDir.mkdirs()

        var lastDbWriteMs = 0L
        var lastEventMs = 0L
        var latestDownloaded = initialTask.downloadedBytes
        var latestTotal = initialTask.totalBytes

        val starting = initialTask.copy(
            status = DownloadStatus.DOWNLOADING,
            stagingFilePath = workspaceDir.absolutePath,
            errorMessage = null,
            rangeResumeNotice = null,
            updatedAtMs = System.currentTimeMillis()
        )
        repository.upsertTask(starting)
        emitTaskEvent("status", starting)

        try {
            val outcome = engine.executeDownload(
                taskId = taskId,
                request = request,
                outputDir = workspaceDir,
                settings = settings,
                onProgress = { progress ->
                    val statusNow = if (progress.isMerging) DownloadStatus.MERGING else DownloadStatus.DOWNLOADING
                    if (progress.downloadedBytes > 0L) latestDownloaded = progress.downloadedBytes
                    if (progress.totalBytes > 0L) latestTotal = progress.totalBytes

                    val effectiveDownloaded = when {
                        latestDownloaded > 0L -> latestDownloaded
                        latestTotal > 0L && progress.percent > 0f -> ((latestTotal * progress.percent) / 100f).toLong()
                        else -> (progress.percent * 1000f).toLong()
                    }
                    val effectiveTotal = if (latestTotal > 0L) latestTotal else 100_000L

                    progressTracker.update(
                        taskId = taskId,
                        downloadedBytes = effectiveDownloaded,
                        totalBytes = effectiveTotal,
                        speedBytesPerSec = progress.speedBytesPerSec,
                        supportsRangeResume = initialTask.supportsRangeResume
                    )

                    val now = System.currentTimeMillis()
                    if (now - lastEventMs >= SSE_PROGRESS_THROTTLE_MS || progress.isMerging) {
                        lastEventMs = now
                        _eventsFlow.tryEmit(
                            DownloadEventDto(
                                eventType = if (progress.isMerging) "merging" else "progress",
                                taskId = taskId,
                                status = statusNow.name,
                                progressPercent = progress.percent.toInt().coerceIn(0, 100),
                                downloadedBytes = effectiveDownloaded,
                                totalBytes = if (latestTotal > 0L) latestTotal else -1L,
                                speedBytesPerSec = progress.speedBytesPerSec,
                                etaSeconds = progress.etaSeconds,
                                notice = progress.statusLine.take(180)
                            )
                        )
                    }

                    if (now - lastDbWriteMs >= DB_PROGRESS_THROTTLE_MS || progress.isMerging) {
                        lastDbWriteMs = now
                        repository.updateProgress(
                            id = taskId,
                            status = statusNow,
                            downloadedBytes = effectiveDownloaded,
                            totalBytes = if (latestTotal > 0L) latestTotal else -1L,
                            speedBytesPerSec = progress.speedBytesPerSec,
                            etaSeconds = progress.etaSeconds,
                            supportsRangeResume = initialTask.supportsRangeResume,
                            rangeResumeNotice = if (progress.isMerging) "FFmpeg processing / merging tracks..." else null,
                            errorMessage = null
                        )
                    }
                }
            )

            when (outcome) {
                is UniversalDownloadOutcome.Failed -> {
                    markTaskFailed(
                        taskId = taskId,
                        reason = outcome.reason,
                        downloadedBytes = latestDownloaded,
                        totalBytes = latestTotal,
                        supportsRangeResume = initialTask.supportsRangeResume,
                        keepStaging = outcome.isRetryable && initialTask.supportsRangeResume,
                        stagingPath = workspaceDir.absolutePath
                    )
                    return
                }
                is UniversalDownloadOutcome.Success -> {
                    val outputFile = outcome.outputFile
                    val validation = validator.validateCompletedFile(
                        file = outputFile,
                        expectedTotalBytes = outcome.fileSizeBytes,
                        expectedMimeType = outcome.mimeType
                    )
                    if (validation is DownloadValidationOutcome.Invalid) {
                        markTaskFailed(
                            taskId = taskId,
                            reason = "Post-download validation failed: ${validation.reason}",
                            downloadedBytes = outputFile.length(),
                            totalBytes = outcome.fileSizeBytes,
                            supportsRangeResume = false,
                            keepStaging = false,
                            stagingPath = workspaceDir.absolutePath
                        )
                        return
                    }

                    val validResult = validation as DownloadValidationOutcome.Valid
                    val finalRequestedName = if (outputFile.name.isNotBlank()) {
                        outputFile.name
                    } else {
                        initialTask.fileName
                    }

                    val saved = try {
                        finalizeFile(outputFile, finalRequestedName, outcome.mimeType, settings)
                    } catch (e: Exception) {
                        markTaskFailed(
                            taskId = taskId,
                            reason = "Unable to save media to storage: ${e.message ?: "storage I/O error"}.",
                            downloadedBytes = validResult.fileSizeBytes,
                            totalBytes = validResult.fileSizeBytes,
                            supportsRangeResume = outcome.supportsResume,
                            keepStaging = true,
                            stagingPath = workspaceDir.absolutePath
                        )
                        return
                    }

                    // Persist optional sidecar files (subtitles, description, info.json, thumbnail)
                    outcome.sidecarFiles.forEach { sidecar ->
                        runCatching {
                            val sidecarMime = sidecarMimeType(sidecar.extension)
                            finalizeFile(sidecar, sidecar.name, sidecarMime, settings)
                        }
                    }

                    // Clean up staging workspace
                    deleteStagingFile(workspaceDir.absolutePath)
                    universalRequests.remove(taskId)

                    val latestTask = repository.getTaskById(taskId) ?: initialTask
                    val completedSnapshot = latestTask.copy(
                        fileName = saved.finalFileName,
                        mimeType = outcome.mimeType,
                        containerFormat = outcome.containerFormat,
                        status = DownloadStatus.COMPLETED,
                        downloadedBytes = validResult.fileSizeBytes,
                        totalBytes = validResult.fileSizeBytes,
                        speedBytesPerSec = 0L,
                        etaSeconds = 0L,
                        supportsRangeResume = outcome.supportsResume,
                        rangeResumeNotice = null,
                        errorMessage = null,
                        stagingFilePath = null,
                        localUriString = saved.uriString,
                        storageLocationDisplay = saved.displayLocation,
                        updatedAtMs = System.currentTimeMillis(),
                        completedAtMs = System.currentTimeMillis()
                    )

                    val imported = if (outcome.mimeType.startsWith("video/", ignoreCase = true)) {
                        runCatching {
                            onImportToLibrary(completedSnapshot, saved, settings)
                        }.getOrDefault(LibraryImportOutcome(null, null))
                    } else {
                        LibraryImportOutcome(null, completedSnapshot.thumbnailPath)
                    }

                    val finalPersisted = completedSnapshot.copy(
                        mediaLibraryVideoId = imported.videoId,
                        thumbnailPath = imported.thumbnailPath ?: completedSnapshot.thumbnailPath
                    )
                    repository.upsertTask(finalPersisted)
                    emitTaskEvent("completed", finalPersisted)
                }
            }
        } catch (ce: CancellationException) {
            engine.cancelProcess(taskId)
            val current = repository.getTaskById(taskId) ?: initialTask
            if (cancelledTaskIds.remove(taskId)) {
                deleteStagingFile(workspaceDir.absolutePath)
                universalRequests.remove(taskId)
                val cancelled = current.copy(
                    status = DownloadStatus.CANCELLED,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    errorMessage = "Cancelled by user.",
                    stagingFilePath = null,
                    updatedAtMs = System.currentTimeMillis()
                )
                repository.upsertTask(cancelled)
                emitTaskEvent("cancelled", cancelled)
            } else {
                pausedTaskIds.remove(taskId)
                val paused = current.copy(
                    status = DownloadStatus.PAUSED,
                    downloadedBytes = latestDownloaded,
                    totalBytes = latestTotal,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    rangeResumeNotice = if (current.supportsRangeResume) {
                        "Partial file kept; tap Resume to continue via yt-dlp."
                    } else {
                        "Live or stream source will restart when resumed."
                    },
                    updatedAtMs = System.currentTimeMillis()
                )
                repository.upsertTask(paused)
                emitTaskEvent("paused", paused)
            }
            throw ce
        }
    }

    private suspend fun executeDirectHttpTask(initialTask: DownloadTask) {
        val taskId = initialTask.id
        val settings = repository.settings.first()
        val stagingPath = initialTask.stagingFilePath ?: stagingFileProvider(taskId, "part").absolutePath
        val stagingFile = File(stagingPath)

        var lastDbWriteMs = 0L
        var lastEventMs = 0L
        var latestDownloaded = stagingFile.takeIf { it.exists() }?.length() ?: initialTask.downloadedBytes
        var latestTotal = initialTask.totalBytes
        var latestSupportsRange = initialTask.supportsRangeResume
        var latestNotice = initialTask.rangeResumeNotice

        val starting = initialTask.copy(
            status = DownloadStatus.DOWNLOADING,
            stagingFilePath = stagingPath,
            errorMessage = null,
            rangeResumeNotice = null,
            updatedAtMs = System.currentTimeMillis()
        )
        repository.upsertTask(starting)
        emitTaskEvent("status", starting)

        try {
            val extraHeaders = authHeadersProvider(initialTask.downloadUrl)
            val primaryOutcome = downloader.downloadFile(
                url = initialTask.downloadUrl,
                targetFile = stagingFile,
                allowResume = initialTask.downloadedBytes > 0L && stagingFile.exists(),
                knownETag = initialTask.eTag?.takeUnless { it.startsWith(YTDLP_REQ_PREFIX) },
                extraHeaders = extraHeaders,
                availableStorageBytesProvider = availableStorageBytesProvider,
                onProgress = { update ->
                    latestDownloaded = update.downloadedBytes
                    latestTotal = update.totalBytes
                    latestSupportsRange = update.supportsRangeResume
                    latestNotice = update.rangeResumeNotice

                    progressTracker.update(
                        taskId = taskId,
                        downloadedBytes = update.downloadedBytes,
                        totalBytes = update.totalBytes,
                        speedBytesPerSec = update.speedBytesPerSec,
                        supportsRangeResume = update.supportsRangeResume
                    )

                    val now = System.currentTimeMillis()
                    val eta = if (update.totalBytes > 0L && update.speedBytesPerSec > 0L) {
                        ((update.totalBytes - update.downloadedBytes) / update.speedBytesPerSec).coerceAtLeast(1L)
                    } else -1L
                    val pct = if (update.totalBytes > 0L) {
                        ((update.downloadedBytes * 100L) / update.totalBytes).toInt().coerceIn(0, 100)
                    } else 0

                    if (now - lastEventMs >= SSE_PROGRESS_THROTTLE_MS) {
                        lastEventMs = now
                        _eventsFlow.tryEmit(
                            DownloadEventDto(
                                eventType = "progress",
                                taskId = taskId,
                                status = DownloadStatus.DOWNLOADING.name,
                                progressPercent = pct,
                                downloadedBytes = update.downloadedBytes,
                                totalBytes = update.totalBytes,
                                speedBytesPerSec = update.speedBytesPerSec,
                                etaSeconds = eta
                            )
                        )
                    }

                    if (now - lastDbWriteMs >= DB_PROGRESS_THROTTLE_MS) {
                        lastDbWriteMs = now
                        repository.updateProgress(
                            id = taskId,
                            status = DownloadStatus.DOWNLOADING,
                            downloadedBytes = update.downloadedBytes,
                            totalBytes = update.totalBytes,
                            speedBytesPerSec = update.speedBytesPerSec,
                            etaSeconds = eta,
                            supportsRangeResume = update.supportsRangeResume,
                            rangeResumeNotice = update.rangeResumeNotice,
                            errorMessage = null
                        )
                    }
                }
            )

            when (primaryOutcome) {
                is DownloadTransferOutcome.Failed -> {
                    markTaskFailed(
                        taskId = taskId,
                        reason = primaryOutcome.reason,
                        downloadedBytes = primaryOutcome.downloadedBytes.coerceAtLeast(latestDownloaded),
                        totalBytes = if (primaryOutcome.totalBytes > 0L) primaryOutcome.totalBytes else latestTotal,
                        supportsRangeResume = primaryOutcome.supportsRangeResume,
                        keepStaging = primaryOutcome.isRetryable && primaryOutcome.supportsRangeResume,
                        stagingPath = stagingPath
                    )
                    return
                }
                is DownloadTransferOutcome.Success -> {
                    var finalCandidateFile = stagingFile
                    var finalMimeType = primaryOutcome.mimeType
                    var finalExpectedBytes = primaryOutcome.totalBytes
                    var audioTempFile: File? = null
                    var muxedTempFile: File? = null

                    if (!initialTask.audioStreamUrl.isNullOrBlank()) {
                        audioTempFile = stagingFileProvider(taskId, "audio.part")
                        val audioOutcome = downloader.downloadFile(
                            url = initialTask.audioStreamUrl,
                            targetFile = audioTempFile,
                            allowResume = false,
                            availableStorageBytesProvider = availableStorageBytesProvider,
                            onProgress = { _ -> }
                        )
                        if (audioOutcome is DownloadTransferOutcome.Failed) {
                            audioTempFile.delete()
                            markTaskFailed(
                                taskId = taskId,
                                reason = "Audio stream download failed: ${audioOutcome.reason}",
                                downloadedBytes = primaryOutcome.downloadedBytes,
                                totalBytes = primaryOutcome.totalBytes,
                                supportsRangeResume = primaryOutcome.supportsRangeResume,
                                keepStaging = true,
                                stagingPath = stagingPath
                            )
                            return
                        }

                        val current = repository.getTaskById(taskId) ?: initialTask
                        val merging = current.copy(
                            status = DownloadStatus.MERGING,
                            speedBytesPerSec = 0L,
                            etaSeconds = -1L,
                            rangeResumeNotice = "Merging video and audio tracks...",
                            updatedAtMs = System.currentTimeMillis()
                        )
                        repository.upsertTask(merging)
                        emitTaskEvent("merging", merging)

                        muxedTempFile = stagingFileProvider(taskId, "muxed.mp4")
                        try {
                            finalCandidateFile = muxStreams(stagingFile, audioTempFile, muxedTempFile)
                            finalMimeType = "video/mp4"
                            finalExpectedBytes = finalCandidateFile.length()
                        } catch (e: Exception) {
                            audioTempFile.delete()
                            muxedTempFile.delete()
                            markTaskFailed(
                                taskId = taskId,
                                reason = "Failed to merge video and audio streams: ${e.message ?: "unsupported codec"}.",
                                downloadedBytes = primaryOutcome.downloadedBytes,
                                totalBytes = primaryOutcome.totalBytes,
                                supportsRangeResume = false,
                                keepStaging = false,
                                stagingPath = stagingPath
                            )
                            return
                        } finally {
                            audioTempFile.delete()
                        }
                    }

                    when (val validation = validator.validateCompletedFile(finalCandidateFile, finalExpectedBytes, finalMimeType)) {
                        is DownloadValidationOutcome.Invalid -> {
                            muxedTempFile?.delete()
                            markTaskFailed(
                                taskId = taskId,
                                reason = "Post-download validation failed: ${validation.reason}",
                                downloadedBytes = finalCandidateFile.length(),
                                totalBytes = finalExpectedBytes,
                                supportsRangeResume = false,
                                keepStaging = false,
                                stagingPath = stagingPath
                            )
                            return
                        }
                        is DownloadValidationOutcome.Valid -> {
                            val saved = try {
                                finalizeFile(finalCandidateFile, initialTask.fileName, finalMimeType, settings)
                            } catch (e: Exception) {
                                muxedTempFile?.delete()
                                markTaskFailed(
                                    taskId = taskId,
                                    reason = "Unable to save file to storage: ${e.message ?: "permission or I/O error"}.",
                                    downloadedBytes = validation.fileSizeBytes,
                                    totalBytes = validation.fileSizeBytes,
                                    supportsRangeResume = primaryOutcome.supportsRangeResume,
                                    keepStaging = true,
                                    stagingPath = stagingPath
                                )
                                return
                            }

                            deleteStagingFile(stagingPath)
                            muxedTempFile?.delete()

                            val latestTask = repository.getTaskById(taskId) ?: initialTask
                            val completedSnapshot = latestTask.copy(
                                fileName = saved.finalFileName,
                                mimeType = finalMimeType,
                                status = DownloadStatus.COMPLETED,
                                downloadedBytes = validation.fileSizeBytes,
                                totalBytes = validation.fileSizeBytes,
                                speedBytesPerSec = 0L,
                                etaSeconds = 0L,
                                supportsRangeResume = primaryOutcome.supportsRangeResume,
                                rangeResumeNotice = primaryOutcome.rangeResumeNotice,
                                errorMessage = null,
                                stagingFilePath = null,
                                localUriString = saved.uriString,
                                storageLocationDisplay = saved.displayLocation,
                                eTag = primaryOutcome.eTag,
                                updatedAtMs = System.currentTimeMillis(),
                                completedAtMs = System.currentTimeMillis()
                            )

                            val imported = runCatching {
                                onImportToLibrary(completedSnapshot, saved, settings)
                            }.getOrDefault(LibraryImportOutcome(null, null))

                            val persisted = completedSnapshot.copy(
                                mediaLibraryVideoId = imported.videoId,
                                thumbnailPath = imported.thumbnailPath
                            )
                            repository.upsertTask(persisted)
                            emitTaskEvent("completed", persisted)
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            val current = repository.getTaskById(taskId) ?: initialTask
            val onDiskBytes = stagingFile.takeIf { it.exists() }?.length() ?: latestDownloaded
            if (cancelledTaskIds.remove(taskId)) {
                deleteStagingFile(stagingPath)
                val cancelled = current.copy(
                    status = DownloadStatus.CANCELLED,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    errorMessage = "Cancelled by user.",
                    stagingFilePath = null,
                    updatedAtMs = System.currentTimeMillis()
                )
                repository.upsertTask(cancelled)
                emitTaskEvent("cancelled", cancelled)
            } else {
                pausedTaskIds.remove(taskId)
                val paused = current.copy(
                    status = DownloadStatus.PAUSED,
                    downloadedBytes = onDiskBytes,
                    totalBytes = latestTotal,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    supportsRangeResume = latestSupportsRange,
                    rangeResumeNotice = if (!latestSupportsRange) {
                        "Server does not support HTTP Range resume; resuming will restart from 0%."
                    } else {
                        latestNotice
                    },
                    updatedAtMs = System.currentTimeMillis()
                )
                repository.upsertTask(paused)
                emitTaskEvent("paused", paused)
            }
            throw ce
        }
    }

    private fun resolveUniversalRequest(task: DownloadTask): UniversalDownloadRequest? {
        universalRequests[task.id]?.let { return it }
        val encoded = task.eTag?.takeIf { it.startsWith(YTDLP_REQ_PREFIX) }
            ?.removePrefix(YTDLP_REQ_PREFIX)
            ?: return null
        return runCatching {
            json.decodeFromString<UniversalDownloadRequest>(encoded)
        }.getOrNull()?.also { universalRequests[task.id] = it }
    }

    private suspend fun markTaskFailed(
        taskId: String,
        reason: String,
        downloadedBytes: Long,
        totalBytes: Long,
        supportsRangeResume: Boolean,
        keepStaging: Boolean,
        stagingPath: String
    ) {
        if (!keepStaging) {
            deleteStagingFile(stagingPath)
        }
        val current = repository.getTaskById(taskId) ?: return
        val failed = current.copy(
            status = DownloadStatus.FAILED,
            downloadedBytes = if (keepStaging) downloadedBytes else 0L,
            totalBytes = totalBytes,
            speedBytesPerSec = 0L,
            etaSeconds = -1L,
            supportsRangeResume = supportsRangeResume,
            errorMessage = reason,
            stagingFilePath = if (keepStaging) stagingPath else null,
            updatedAtMs = System.currentTimeMillis()
        )
        repository.upsertTask(failed)
        emitTaskEvent("failed", failed)
    }

    private fun emitTaskEvent(eventType: String, task: DownloadTask) {
        val pct = if (task.totalBytes > 0L) {
            ((task.downloadedBytes * 100L) / task.totalBytes).toInt().coerceIn(0, 100)
        } else if (task.status == DownloadStatus.COMPLETED) 100 else 0
        _eventsFlow.tryEmit(
            DownloadEventDto(
                eventType = eventType,
                taskId = task.id,
                status = task.status.name,
                progressPercent = pct,
                downloadedBytes = task.downloadedBytes,
                totalBytes = task.totalBytes,
                speedBytesPerSec = task.speedBytesPerSec,
                etaSeconds = task.etaSeconds,
                notice = task.errorMessage ?: task.rangeResumeNotice
            )
        )
    }

    private fun expectedExtensionForUniversalRequest(req: UniversalDownloadRequest): String {
        if (req.mode == DownloadMode.AUDIO_ONLY) {
            return when (req.audioFormat) {
                AudioOutputFormat.ORIGINAL -> "m4a"
                else -> req.audioFormat.ytDlpValue
            }
        }
        return when (req.preferredContainer) {
            ContainerFormatChoice.MP4 -> "mp4"
            ContainerFormatChoice.MKV -> "mkv"
            ContainerFormatChoice.WEBM -> "webm"
            ContainerFormatChoice.AUTO -> "mp4"
        }
    }

    private fun estimateSizeForRequest(req: UniversalDownloadRequest, metadata: ExtractedMediaInfo?): Long {
        if (metadata == null || metadata.formats.isEmpty()) return -1L
        val match = when {
            !req.selectedFormatId.isNullOrBlank() ->
                metadata.formats.firstOrNull { it.formatId == req.selectedFormatId }
            req.mode == DownloadMode.AUDIO_ONLY ->
                metadata.formats.firstOrNull { !it.hasVideo && it.hasAudio }
            req.maxHeightPx != null && req.maxHeightPx > 0 ->
                metadata.formats.firstOrNull { it.hasVideo && it.height <= req.maxHeightPx }
            else -> metadata.formats.firstOrNull { it.hasVideo }
        }
        return match?.filesizeBytes ?: -1L
    }

    private fun audioMimeType(format: AudioOutputFormat): String = when (format) {
        AudioOutputFormat.MP3 -> "audio/mpeg"
        AudioOutputFormat.M4A, AudioOutputFormat.ORIGINAL -> "audio/mp4"
        AudioOutputFormat.WAV -> "audio/wav"
        AudioOutputFormat.FLAC -> "audio/flac"
        AudioOutputFormat.OPUS -> "audio/opus"
    }

    private fun videoMimeType(ext: String): String = when (ext.lowercase(Locale.US)) {
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        else -> "video/mp4"
    }

    private fun sidecarMimeType(ext: String): String = when (ext.lowercase(Locale.US)) {
        "srt" -> "application/x-subrip"
        "vtt" -> "text/vtt"
        "ass" -> "text/plain"
        "json" -> "application/json"
        "description", "txt" -> "text/plain"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> "application/octet-stream"
    }

    private fun buildUniversalFileName(title: String, req: UniversalDownloadRequest, ext: String): String {
        val cleanTitle = title.substringBeforeLast('.').ifBlank { "loopcast_media" }
        val suffix = when {
            req.mode == DownloadMode.AUDIO_ONLY -> "_audio"
            req.maxHeightPx != null && req.maxHeightPx > 0 -> "_${req.maxHeightPx}p"
            else -> ""
        }
        return "${cleanTitle}${suffix}.${ext}"
    }

    private fun extensionForContainer(container: String, mimeType: String): String {
        return when (container.uppercase(Locale.US)) {
            "WEBM" -> "webm"
            "MKV" -> "mkv"
            "MOV" -> "mov"
            "HLS/TS", "TS" -> "ts"
            "MP4" -> "mp4"
            "MP3" -> "mp3"
            "M4A" -> "m4a"
            "WAV" -> "wav"
            "FLAC" -> "flac"
            "OPUS" -> "opus"
            else -> when {
                mimeType.contains("webm", true) -> "webm"
                mimeType.contains("matroska", true) -> "mkv"
                mimeType.contains("quicktime", true) -> "mov"
                mimeType.contains("mp2t", true) -> "ts"
                mimeType.contains("mpeg", true) -> "mp3"
                mimeType.contains("flac", true) -> "flac"
                mimeType.contains("wav", true) -> "wav"
                else -> "mp4"
            }
        }
    }

    private fun buildDefaultFileName(title: String, tierName: String, ext: String): String {
        val cleanTitle = title.substringBeforeLast('.').ifBlank { "loopcast_video" }
        val suffix = if (tierName != "UNKNOWN" && !cleanTitle.contains(tierName.removePrefix("P"), true)) {
            "_${tierName.removePrefix("P")}p"
        } else {
            ""
        }
        return "${cleanTitle}${suffix}.${ext}"
    }

    private fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) String.format(Locale.US, "%.1f GB", mb / 1024.0)
        else String.format(Locale.US, "%.1f MB", mb)
    }

    companion object {
        private const val DB_PROGRESS_THROTTLE_MS = 850L
        private const val SSE_PROGRESS_THROTTLE_MS = 350L
        private const val YTDLP_REQ_PREFIX = "ytdlp_req:"
        const val WIFI_WAITING_NOTICE = "Waiting for Wi-Fi connection (Wi-Fi Only mode enabled)."
        const val OFFLINE_WAITING_NOTICE = "Waiting for network connection."
    }
}
