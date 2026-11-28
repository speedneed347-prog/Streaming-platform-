package com.example.downloader.engine

import com.example.downloader.data.DownloaderRepository
import com.example.downloader.model.DownloadStatus
import com.example.downloader.model.DownloadTask
import com.example.downloader.model.DownloaderSettings
import com.example.downloader.model.MediaFormatOption
import com.example.downloader.model.UrlAnalysisResult
import com.example.downloader.security.DownloadSecurityValidator
import com.example.downloader.storage.SavedMediaLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
 * Manages duplicate detection, max simultaneous transfers, real pause/resume/cancel/retry lifecycles,
 * optional video+audio muxing, post-download file validation, final storage handoff, and Media Library import.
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
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {

    private val queueMutex = Mutex()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val pausedTaskIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val cancelledTaskIds = Collections.synchronizedSet(mutableSetOf<String>())

    suspend fun recoverInterruptedTasks() {
        val currentTasks = repository.allTasks.first()
        currentTasks.filter { it.status.isActiveTransfer }.forEach { task ->
            repository.upsertTask(
                task.copy(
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
            )
        }
    }

    suspend fun enqueueDownload(
        analysis: UrlAnalysisResult.Success,
        format: MediaFormatOption,
        allowDuplicateOverride: Boolean = false
    ): EnqueueDownloadResult {
        val settings = repository.settings.first()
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
        val runningJob = activeJobs[taskId]
        if (runningJob != null) {
            runningJob.cancel()
        } else {
            // Task was queued (not yet running)
            repository.upsertTask(
                task.copy(
                    status = DownloadStatus.PAUSED,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
            progressTracker.remove(taskId)
        }
    }

    suspend fun resumeTask(taskId: String) {
        val task = repository.getTaskById(taskId) ?: return
        if (task.status != DownloadStatus.PAUSED && task.status != DownloadStatus.FAILED) return
        pausedTaskIds.remove(taskId)
        cancelledTaskIds.remove(taskId)

        val notice = if (task.downloadedBytes > 0L && !task.supportsRangeResume) {
            "Server does not support HTTP Range resume; restarting from 0%."
        } else {
            null
        }
        repository.upsertTask(
            task.copy(
                status = DownloadStatus.QUEUED,
                errorMessage = null,
                rangeResumeNotice = notice,
                speedBytesPerSec = 0L,
                etaSeconds = -1L,
                updatedAtMs = System.currentTimeMillis()
            )
        )
        processQueue()
    }

    suspend fun cancelTask(taskId: String) {
        val task = repository.getTaskById(taskId) ?: return
        cancelledTaskIds.add(taskId)
        pausedTaskIds.remove(taskId)

        val runningJob = activeJobs[taskId]
        if (runningJob != null) {
            runningJob.cancel()
        } else {
            deleteStagingFile(task.stagingFilePath)
            repository.upsertTask(
                task.copy(
                    status = DownloadStatus.CANCELLED,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    errorMessage = "Cancelled by user.",
                    updatedAtMs = System.currentTimeMillis()
                )
            )
            progressTracker.remove(taskId)
        }
    }

    suspend fun retryTask(taskId: String) {
        val task = repository.getTaskById(taskId) ?: return
        if (task.status != DownloadStatus.FAILED && task.status != DownloadStatus.CANCELLED) return
        pausedTaskIds.remove(taskId)
        cancelledTaskIds.remove(taskId)

        // If previously cancelled or non-resumable, clean staging file so retry starts fresh
        val keepPartial = task.status == DownloadStatus.FAILED && task.supportsRangeResume
        if (!keepPartial) {
            deleteStagingFile(task.stagingFilePath)
        }
        val stagingFile = task.stagingFilePath?.let { File(it) } ?: stagingFileProvider(task.id, "part")
        val existingLen = if (keepPartial && stagingFile.exists()) stagingFile.length() else 0L

        repository.upsertTask(
            task.copy(
                status = DownloadStatus.QUEUED,
                downloadedBytes = existingLen,
                speedBytesPerSec = 0L,
                etaSeconds = -1L,
                errorMessage = null,
                rangeResumeNotice = null,
                stagingFilePath = stagingFile.absolutePath,
                updatedAtMs = System.currentTimeMillis()
            )
        )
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
        if (activeJobs.containsKey(taskId)) {
            cancelledTaskIds.add(taskId)
            activeJobs[taskId]?.cancel()
        }
        deleteStagingFile(task.stagingFilePath)
        if (deleteLocalFile) {
            deleteStoredMedia(task.localUriString)
        }
        progressTracker.remove(taskId)
        repository.deleteTask(taskId)
    }

    private suspend fun executeTask(taskId: String) {
        val initialTask = repository.getTaskById(taskId) ?: return
        val settings = repository.settings.first()
        val stagingPath = initialTask.stagingFilePath ?: stagingFileProvider(taskId, "part").absolutePath
        val stagingFile = File(stagingPath)

        var lastDbWriteMs = 0L
        var latestDownloaded = stagingFile.takeIf { it.exists() }?.length() ?: initialTask.downloadedBytes
        var latestTotal = initialTask.totalBytes
        var latestSupportsRange = initialTask.supportsRangeResume
        var latestNotice = initialTask.rangeResumeNotice

        repository.upsertTask(
            initialTask.copy(
                status = DownloadStatus.DOWNLOADING,
                stagingFilePath = stagingPath,
                errorMessage = null,
                rangeResumeNotice = null,
                updatedAtMs = System.currentTimeMillis()
            )
        )

        try {
            val extraHeaders = authHeadersProvider(initialTask.downloadUrl)
            val primaryOutcome = downloader.downloadFile(
                url = initialTask.downloadUrl,
                targetFile = stagingFile,
                allowResume = initialTask.downloadedBytes > 0L && stagingFile.exists(),
                knownETag = initialTask.eTag,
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
                    if (now - lastDbWriteMs >= DB_PROGRESS_THROTTLE_MS) {
                        lastDbWriteMs = now
                        val eta = if (update.totalBytes > 0L && update.speedBytesPerSec > 0L) {
                            ((update.totalBytes - update.downloadedBytes) / update.speedBytesPerSec).coerceAtLeast(1L)
                        } else -1L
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

                    // Optional dual-stream audio download + native MediaMuxer merge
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
                        repository.upsertTask(
                            current.copy(
                                status = DownloadStatus.MERGING,
                                speedBytesPerSec = 0L,
                                etaSeconds = -1L,
                                rangeResumeNotice = "Merging video and audio tracks...",
                                updatedAtMs = System.currentTimeMillis()
                            )
                        )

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

                    // Strict post-download file & magic-byte validation BEFORE marking COMPLETED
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

                            // Clean up staging files after durable write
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

                            repository.upsertTask(
                                completedSnapshot.copy(
                                    mediaLibraryVideoId = imported.videoId,
                                    thumbnailPath = imported.thumbnailPath
                                )
                            )
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            val current = repository.getTaskById(taskId) ?: initialTask
            val onDiskBytes = stagingFile.takeIf { it.exists() }?.length() ?: latestDownloaded
            if (cancelledTaskIds.remove(taskId)) {
                deleteStagingFile(stagingPath)
                repository.upsertTask(
                    current.copy(
                        status = DownloadStatus.CANCELLED,
                        speedBytesPerSec = 0L,
                        etaSeconds = -1L,
                        errorMessage = "Cancelled by user.",
                        stagingFilePath = null,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
            } else {
                pausedTaskIds.remove(taskId)
                repository.upsertTask(
                    current.copy(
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
                )
            }
            throw ce
        }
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
        repository.upsertTask(
            current.copy(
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
        )
    }

    private fun extensionForContainer(container: String, mimeType: String): String {
        return when (container.uppercase(Locale.US)) {
            "WEBM" -> "webm"
            "MKV" -> "mkv"
            "MOV" -> "mov"
            "HLS/TS", "TS" -> "ts"
            "MP4" -> "mp4"
            else -> when {
                mimeType.contains("webm", true) -> "webm"
                mimeType.contains("matroska", true) -> "mkv"
                mimeType.contains("quicktime", true) -> "mov"
                mimeType.contains("mp2t", true) -> "ts"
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
        const val WIFI_WAITING_NOTICE = "Waiting for Wi-Fi connection (Wi-Fi Only mode enabled)."
        const val OFFLINE_WAITING_NOTICE = "Waiting for network connection."
    }
}
