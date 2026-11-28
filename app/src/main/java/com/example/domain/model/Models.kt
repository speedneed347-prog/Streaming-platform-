package com.example.domain.model

import java.util.UUID

enum class LoopMode {
    SINGLE_VIDEO,
    PLAYLIST_INFINITE
}

enum class DestinationType(val label: String) {
    YOUTUBE_LIVE("YouTube Live"),
    FACEBOOK_LIVE("Facebook Live"),
    CUSTOM_RTMP("Custom RTMP"),
    CUSTOM_RTMPS("Custom RTMPS")
}

enum class DestinationState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    STREAMING,
    RECONNECTING,
    FAILED,
    STOPPING;

    val isActive: Boolean
        get() = this == CONNECTING || this == CONNECTED || this == STREAMING || this == RECONNECTING
}

enum class ResolutionPreset(
    val label: String,
    val width: Int,
    val height: Int,
    val recommendedBitrateKbps: Int
) {
    P480("480p", 854, 480, 1500),
    P720("720p", 1280, 720, 4000),
    P1080("1080p", 1920, 1080, 6000),
    CUSTOM("Custom", 1280, 720, 4500)
}

data class EncodingProfile(
    val preset: ResolutionPreset = ResolutionPreset.P720,
    val width: Int = preset.width,
    val height: Int = preset.height,
    val fps: Int = 30,
    val videoBitrateKbps: Int = 4000,
    val audioBitrateKbps: Int = 128,
    val keyframeIntervalSec: Int = 2,
    val cbrMode: Boolean = true,
    val videoCodec: String = "H.264/AVC",
    val audioCodec: String = "AAC-LC"
) {
    val totalTargetKbps: Int
        get() = videoBitrateKbps + audioBitrateKbps

    val resolutionLabel: String
        get() = "${width}x${height}"
}

data class RetryPolicy(
    val maxRetries: Int = 5,
    val initialBackoffMs: Long = 2_000L,
    val maxBackoffMs: Long = 30_000L,
    val backoffMultiplier: Float = 2.0f
)

data class VideoSource(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val uriString: String,
    val isRemote: Boolean,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrateBps: Long,
    val mimeType: String,
    val codec: String,
    val fileSizeBytes: Long,
    val thumbnailPath: String? = null,
    val addedAtMs: Long = System.currentTimeMillis()
) {
    val resolutionLabel: String
        get() = if (width > 0 && height > 0) "${width}x${height}" else "Unknown"
}

data class Playlist(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class PlaylistWithVideos(
    val playlist: Playlist,
    val videos: List<VideoSource>
) {
    val totalDurationMs: Long
        get() = videos.sumOf { it.durationMs.coerceAtLeast(0L) }
}

data class DestinationStats(
    val destinationId: String,
    val actualBitrateKbps: Int = 0,
    val targetBitrateKbps: Int = 0,
    val sentBytes: Long = 0L,
    val sentVideoFrames: Long = 0L,
    val sentAudioFrames: Long = 0L,
    val droppedPackets: Int = 0,
    val queueDepth: Int = 0,
    val latencyMs: Long = 0L,
    val reconnectCount: Int = 0,
    val startedAtMs: Long = 0L,
    val liveDurationMs: Long = 0L,
    val lastError: String? = null
)

data class StreamDestination(
    val id: String = UUID.randomUUID().toString(),
    val type: DestinationType,
    val displayName: String,
    val serverUrl: String,
    val encryptedStreamKey: String,
    val maskedStreamKey: String,
    val encodingProfile: EncodingProfile = EncodingProfile(),
    val enabled: Boolean = true,
    val retryPolicy: RetryPolicy = RetryPolicy(),
    val createdAtMs: Long = System.currentTimeMillis()
)

data class DestinationRuntime(
    val destination: StreamDestination,
    val state: DestinationState = DestinationState.DISCONNECTED,
    val stats: DestinationStats = DestinationStats(
        destinationId = destination.id,
        targetBitrateKbps = destination.encodingProfile.totalTargetKbps
    )
)

enum class StreamingResult {
    COMPLETED,
    STOPPED_BY_USER,
    FAILED,
    NETWORK_LOST
}

data class StreamingSessionRecord(
    val sessionId: String = UUID.randomUUID().toString(),
    val destinationId: String,
    val destinationName: String,
    val destinationType: DestinationType,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val durationMs: Long,
    val resolutionLabel: String,
    val fps: Int,
    val avgBitrateKbps: Int,
    val maxBitrateKbps: Int,
    val reconnectCount: Int,
    val droppedPackets: Int,
    val errorHistory: List<String>,
    val result: StreamingResult
)

enum class ThermalLevel {
    NOMINAL,
    MODERATE,
    SEVERE,
    CRITICAL
}

enum class NetworkStability {
    UNKNOWN,
    EXCELLENT,
    GOOD,
    CONGESTED,
    OFFLINE
}

data class EngineHealth(
    val isPipelineRunning: Boolean = false,
    val isForegroundServiceActive: Boolean = false,
    val activeDestinationCount: Int = 0,
    val totalLiveDurationMs: Long = 0L,
    val currentLoopIteration: Long = 0L,
    val currentVideoTitle: String = "No media loaded",
    val loopMode: LoopMode = LoopMode.SINGLE_VIDEO,
    val estimatedRequiredKbps: Int = 0,
    val measuredUploadCapacityKbps: Int = 0,
    val actualTotalOutputKbps: Int = 0,
    val networkStability: NetworkStability = NetworkStability.UNKNOWN,
    val isBandwidthSufficient: Boolean = true,
    val cpuUsagePercent: Float = 0f,
    val memoryUsedMb: Int = 0,
    val memoryTotalMb: Int = 0,
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val thermalLevel: ThermalLevel = ThermalLevel.NOMINAL,
    val activeVideoCodec: String = "H.264/AVC",
    val activeAudioCodec: String = "AAC-LC",
    val encoderError: String? = null
)

data class EnginePreferences(
    val defaultEncodingProfile: EncodingProfile = EncodingProfile(),
    val defaultLoopMode: LoopMode = LoopMode.SINGLE_VIDEO,
    val autoReconnectEnabled: Boolean = true,
    val thermalProtectionEnabled: Boolean = true,
    val batteryWarningThresholdPercent: Int = 20,
    val preferHardwareEncoder: Boolean = true,
    val activePlaylistId: String? = null,
    val activeSingleVideoId: String? = null
)
