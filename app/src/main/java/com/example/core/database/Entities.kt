package com.example.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "video_items")
data class VideoItemEntity(
    @PrimaryKey val id: String,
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
    val thumbnailPath: String?,
    val addedAtMs: Long
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "playlist_entries",
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = VideoItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["videoId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("playlistId"), Index("videoId")]
)
data class PlaylistEntryEntity(
    @PrimaryKey(autoGenerate = true) val entryId: Long = 0,
    val playlistId: String,
    val videoId: String,
    val positionIndex: Int
)

@Entity(tableName = "destination_profiles")
data class DestinationProfileEntity(
    @PrimaryKey val id: String,
    val type: String,
    val displayName: String,
    val serverUrl: String,
    val encryptedStreamKey: String,
    val maskedStreamKey: String,
    val preset: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val videoBitrateKbps: Int,
    val audioBitrateKbps: Int,
    val keyframeIntervalSec: Int,
    val cbrMode: Boolean,
    val enabled: Boolean,
    val maxRetries: Int,
    val initialBackoffMs: Long,
    val maxBackoffMs: Long,
    val backoffMultiplier: Float,
    val createdAtMs: Long
)

@Entity(tableName = "streaming_sessions")
data class StreamingSessionEntity(
    @PrimaryKey val sessionId: String,
    val destinationId: String,
    val destinationName: String,
    val destinationType: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val durationMs: Long,
    val resolutionLabel: String,
    val fps: Int,
    val avgBitrateKbps: Int,
    val maxBitrateKbps: Int,
    val reconnectCount: Int,
    val droppedPackets: Int,
    val errorHistorySerialized: String,
    val result: String
)
