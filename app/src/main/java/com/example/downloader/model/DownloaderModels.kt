package com.example.downloader.model

import java.util.UUID

enum class DownloadStatus {
    QUEUED,
    ANALYZING,
    DOWNLOADING,
    MERGING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED;

    val isActiveTransfer: Boolean
        get() = this == DOWNLOADING || this == MERGING || this == ANALYZING

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED
}

enum class QualityTier(val displayLabel: String, val heightPx: Int) {
    P144("144p", 144),
    P240("240p", 240),
    P360("360p", 360),
    P480("480p", 480),
    P720("720p HD", 720),
    P1080("1080p Full HD", 1080),
    P1440("1440p 2K", 1440),
    P2160("2160p 4K", 2160),
    P4320("4320p 8K", 4320),
    UNKNOWN("Original", 0);

    companion object {
        fun fromHeight(height: Int): QualityTier = when {
            height >= 3800 -> P4320
            height >= 2000 -> P2160
            height >= 1300 -> P1440
            height >= 960 -> P1080
            height >= 640 -> P720
            height >= 420 -> P480
            height >= 300 -> P360
            height >= 200 -> P240
            height > 0 -> P144
            else -> UNKNOWN
        }
    }
}

enum class CompatibilityStatus(val label: String) {
    COMPATIBLE("Loop Studio Ready"),
    NEEDS_MUXING("Auto-Mux Video + Audio"),
    LIMITED("Limited Compatibility")
}

data class MediaFormatOption(
    val id: String = UUID.randomUUID().toString(),
    val qualityTier: QualityTier,
    val resolutionLabel: String,
    val width: Int,
    val height: Int,
    val containerFormat: String,
    val videoCodec: String,
    val audioCodec: String,
    val fps: Int,
    val hasAudio: Boolean,
    val isSeparateAudioStream: Boolean = false,
    val videoUrl: String,
    val audioUrl: String? = null,
    val mimeType: String,
    val estimatedSizeBytes: Long,
    val bitrateBps: Long = 0L,
    val supportsRangeResume: Boolean = false,
    val compatibilityStatus: CompatibilityStatus = CompatibilityStatus.COMPATIBLE
) {
    fun estimatedDownloadSeconds(assumedSpeedBytesPerSec: Long = 1_500_000L): Long? {
        if (estimatedSizeBytes <= 0L || assumedSpeedBytesPerSec <= 0L) return null
        return (estimatedSizeBytes / assumedSpeedBytesPerSec).coerceAtLeast(1L)
    }
}

enum class AnalyzedUrlType(val label: String) {
    DIRECT_MP4("Direct MP4"),
    DIRECT_WEBM("Direct WebM"),
    DIRECT_VIDEO("Direct Media"),
    HLS_STREAM("Authorized HLS (.m3u8)"),
    AUTHORIZED_PROVIDER("Authorized Provider")
}

sealed class UrlAnalysisResult {
    data class Success(
        val title: String,
        val sourceUrl: String,
        val finalUrl: String,
        val providerName: String,
        val urlType: AnalyzedUrlType,
        val durationMs: Long,
        val thumbnailUrl: String?,
        val formats: List<MediaFormatOption>,
        val supportsRangeResume: Boolean,
        val notes: String? = null
    ) : UrlAnalysisResult()

    data class Unsupported(
        val providerName: String,
        val reason: String,
        val guidance: String
    ) : UrlAnalysisResult()

    data class Error(val reason: String) : UrlAnalysisResult()
}

data class DownloadTask(
    val id: String = UUID.randomUUID().toString(),
    val sourceUrl: String,
    val downloadUrl: String,
    val audioStreamUrl: String? = null,
    val fileName: String,
    val title: String,
    val providerName: String,
    val mimeType: String,
    val containerFormat: String,
    val resolutionLabel: String,
    val width: Int = 0,
    val height: Int = 0,
    val videoCodec: String = "Unknown",
    val fps: Int = 0,
    val hasAudio: Boolean = true,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L,
    val supportsRangeResume: Boolean = false,
    val rangeResumeNotice: String? = null,
    val errorMessage: String? = null,
    val stagingFilePath: String? = null,
    val localUriString: String? = null,
    val storageLocationDisplay: String = DEFAULT_FOLDER_DISPLAY,
    val thumbnailPath: String? = null,
    val mediaLibraryVideoId: String? = null,
    val eTag: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val completedAtMs: Long? = null
) {
    val progressFraction: Float
        get() = when {
            status == DownloadStatus.COMPLETED -> 1f
            totalBytes > 0L -> (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }

    val progressPercent: Int
        get() = (progressFraction * 100f).toInt().coerceIn(0, 100)

    companion object {
        const val DEFAULT_FOLDER_DISPLAY = "Movies/LoopCast Live/"
    }
}

data class DownloaderSettings(
    val maxConcurrentDownloads: Int = 2,
    val maxQueueSize: Int = 50,
    val defaultQualityLabel: String = "Best Available",
    val defaultAudioFormat: String = "MP3",
    val defaultAudioBitrateKbps: Int = 192,
    val autoFormatSelection: Boolean = true,
    val autoMergeVideoAudio: Boolean = true,
    val filenameTemplate: String = "%(title)s [%(height)sp].%(ext)s",
    val wifiOnly: Boolean = false,
    val mobileDataWarning: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val backgroundDownloadingEnabled: Boolean = true,
    val autoRetryCount: Int = 2,
    val downloadSubtitlesByDefault: Boolean = false,
    val preferredSubtitleLanguage: String = "en",
    val preferredSubtitleFormat: String = "SRT",
    val embedSubtitles: Boolean = false,
    val embedMetadata: Boolean = true,
    val embedThumbnail: Boolean = true,
    val saveDescription: Boolean = false,
    val customFolderUri: String? = null,
    val storageFolderDisplay: String = DownloadTask.DEFAULT_FOLDER_DISPLAY,
    val duplicateDetectionEnabled: Boolean = true,
    val autoImportToLibrary: Boolean = true,
    val autoGenerateThumbnail: Boolean = true,
    val hasFacebookGraphToken: Boolean = false,
    val hasCustomBearerToken: Boolean = false
)

data class StorageInfo(
    val availableBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val totalDownloadedBytes: Long = 0L,
    val folderDisplay: String = DownloadTask.DEFAULT_FOLDER_DISPLAY
)

enum class HistoryFilter(val label: String) {
    ALL("All"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled")
}
