package com.example.downloader.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class LiveTransferMetrics(
    val taskId: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val etaSeconds: Long,
    val supportsRangeResume: Boolean
)

/**
 * Tracks smooth, real-time transfer speed, downloaded bytes, and ETA per active download task.
 */
class DownloadProgressTracker {

    private val _metrics = MutableStateFlow<Map<String, LiveTransferMetrics>>(emptyMap())
    val metrics: StateFlow<Map<String, LiveTransferMetrics>> = _metrics.asStateFlow()

    fun update(
        taskId: String,
        downloadedBytes: Long,
        totalBytes: Long,
        speedBytesPerSec: Long,
        supportsRangeResume: Boolean
    ) {
        val eta = if (totalBytes > 0L && speedBytesPerSec > 0L && downloadedBytes < totalBytes) {
            ((totalBytes - downloadedBytes) / speedBytesPerSec).coerceAtLeast(1L)
        } else {
            -1L
        }
        _metrics.update { current ->
            current + (
                taskId to LiveTransferMetrics(
                    taskId = taskId,
                    downloadedBytes = downloadedBytes,
                    totalBytes = totalBytes,
                    speedBytesPerSec = speedBytesPerSec,
                    etaSeconds = eta,
                    supportsRangeResume = supportsRangeResume
                )
            )
        }
    }

    fun remove(taskId: String) {
        _metrics.update { it - taskId }
    }
}
