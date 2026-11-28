package com.example.downloader.data

import com.example.downloader.model.DownloadStatus
import com.example.downloader.model.DownloadTask
import com.example.downloader.model.DownloaderSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

interface DownloaderRepository {
    val allTasks: Flow<List<DownloadTask>>
    val totalCompletedBytes: Flow<Long>
    val settings: Flow<DownloaderSettings>

    suspend fun getTaskById(id: String): DownloadTask?
    suspend fun findTasksByUrl(url: String): List<DownloadTask>
    suspend fun findCompletedByFileName(fileName: String): DownloadTask?
    suspend fun getQueuedTasks(): List<DownloadTask>
    suspend fun upsertTask(task: DownloadTask)
    suspend fun updateProgress(
        id: String,
        status: DownloadStatus,
        downloadedBytes: Long,
        totalBytes: Long,
        speedBytesPerSec: Long,
        etaSeconds: Long,
        supportsRangeResume: Boolean,
        rangeResumeNotice: String?,
        errorMessage: String?
    )
    suspend fun deleteTask(id: String)
    suspend fun clearTerminalHistory()
}

interface DownloadHistoryRepository {
    val historyTasks: Flow<List<DownloadTask>>
    suspend fun deleteHistoryItem(id: String)
    suspend fun clearAllHistory()
}

class DownloaderRepositoryImpl(
    private val dao: DownloadTaskDao,
    private val prefs: DownloadPreferencesManager
) : DownloaderRepository, DownloadHistoryRepository {

    override val allTasks: Flow<List<DownloadTask>> = dao.observeAll().map { list ->
        list.map { it.toDomain() }
    }

    override val historyTasks: Flow<List<DownloadTask>> = allTasks.map { list ->
        list.filter { it.status.isTerminal }
    }

    override val totalCompletedBytes: Flow<Long> = dao.observeTotalCompletedBytes()

    override val settings: Flow<DownloaderSettings> = prefs.settingsFlow

    override suspend fun getTaskById(id: String): DownloadTask? = dao.getById(id)?.toDomain()

    override suspend fun findTasksByUrl(url: String): List<DownloadTask> =
        dao.findByUrl(url).map { it.toDomain() }

    override suspend fun findCompletedByFileName(fileName: String): DownloadTask? =
        dao.findCompletedByFileName(fileName)?.toDomain()

    override suspend fun getQueuedTasks(): List<DownloadTask> =
        dao.getQueuedTasks().map { it.toDomain() }

    override suspend fun upsertTask(task: DownloadTask) = dao.upsert(task.toEntity())

    override suspend fun updateProgress(
        id: String,
        status: DownloadStatus,
        downloadedBytes: Long,
        totalBytes: Long,
        speedBytesPerSec: Long,
        etaSeconds: Long,
        supportsRangeResume: Boolean,
        rangeResumeNotice: String?,
        errorMessage: String?
    ) {
        dao.updateTransferProgress(
            id = id,
            status = status.name,
            downloadedBytes = downloadedBytes,
            totalBytes = totalBytes,
            speedBytesPerSec = speedBytesPerSec,
            etaSeconds = etaSeconds,
            supportsRangeResume = supportsRangeResume,
            rangeResumeNotice = rangeResumeNotice,
            errorMessage = errorMessage,
            updatedAtMs = System.currentTimeMillis()
        )
    }

    override suspend fun deleteTask(id: String) = dao.deleteById(id)

    override suspend fun deleteHistoryItem(id: String) = dao.deleteById(id)

    override suspend fun clearTerminalHistory() = dao.clearTerminalHistory()

    override suspend fun clearAllHistory() = dao.clearTerminalHistory()
}

private fun DownloadTaskEntity.toDomain(): DownloadTask = DownloadTask(
    id = id,
    sourceUrl = sourceUrl,
    downloadUrl = downloadUrl,
    audioStreamUrl = audioStreamUrl,
    fileName = fileName,
    title = title,
    providerName = providerName,
    mimeType = mimeType,
    containerFormat = containerFormat,
    resolutionLabel = resolutionLabel,
    width = width,
    height = height,
    videoCodec = videoCodec,
    fps = fps,
    hasAudio = hasAudio,
    status = runCatching { DownloadStatus.valueOf(status) }.getOrDefault(DownloadStatus.FAILED),
    downloadedBytes = downloadedBytes,
    totalBytes = totalBytes,
    speedBytesPerSec = speedBytesPerSec,
    etaSeconds = etaSeconds,
    supportsRangeResume = supportsRangeResume,
    rangeResumeNotice = rangeResumeNotice,
    errorMessage = errorMessage,
    stagingFilePath = stagingFilePath,
    localUriString = localUriString,
    storageLocationDisplay = storageLocationDisplay,
    thumbnailPath = thumbnailPath,
    mediaLibraryVideoId = mediaLibraryVideoId,
    eTag = eTag,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs,
    completedAtMs = completedAtMs
)

private fun DownloadTask.toEntity(): DownloadTaskEntity = DownloadTaskEntity(
    id = id,
    sourceUrl = sourceUrl,
    downloadUrl = downloadUrl,
    audioStreamUrl = audioStreamUrl,
    fileName = fileName,
    title = title,
    providerName = providerName,
    mimeType = mimeType,
    containerFormat = containerFormat,
    resolutionLabel = resolutionLabel,
    width = width,
    height = height,
    videoCodec = videoCodec,
    fps = fps,
    hasAudio = hasAudio,
    status = status.name,
    downloadedBytes = downloadedBytes,
    totalBytes = totalBytes,
    speedBytesPerSec = speedBytesPerSec,
    etaSeconds = etaSeconds,
    supportsRangeResume = supportsRangeResume,
    rangeResumeNotice = rangeResumeNotice,
    errorMessage = errorMessage,
    stagingFilePath = stagingFilePath,
    localUriString = localUriString,
    storageLocationDisplay = storageLocationDisplay,
    thumbnailPath = thumbnailPath,
    mediaLibraryVideoId = mediaLibraryVideoId,
    eTag = eTag,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs,
    completedAtMs = completedAtMs
)
