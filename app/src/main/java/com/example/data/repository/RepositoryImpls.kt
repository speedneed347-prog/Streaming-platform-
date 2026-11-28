package com.example.data.repository

import com.example.core.database.DestinationDao
import com.example.core.database.DestinationProfileEntity
import com.example.core.database.PlaylistDao
import com.example.core.database.PlaylistEntity
import com.example.core.database.PlaylistEntryEntity
import com.example.core.database.StreamingSessionDao
import com.example.core.database.StreamingSessionEntity
import com.example.core.database.VideoItemDao
import com.example.core.database.VideoItemEntity
import com.example.core.datastore.PreferencesManager
import com.example.core.security.CredentialCipher
import com.example.core.security.StreamKeyMasker
import com.example.domain.model.DestinationType
import com.example.domain.model.EncodingProfile
import com.example.domain.model.EnginePreferences
import com.example.domain.model.LoopMode
import com.example.domain.model.Playlist
import com.example.domain.model.PlaylistWithVideos
import com.example.domain.model.ResolutionPreset
import com.example.domain.model.RetryPolicy
import com.example.domain.model.StreamDestination
import com.example.domain.model.StreamingResult
import com.example.domain.model.StreamingSessionRecord
import com.example.domain.model.VideoSource
import com.example.domain.repository.DestinationRepository
import com.example.domain.repository.PlaylistRepository
import com.example.domain.repository.SettingsRepository
import com.example.domain.repository.StreamingHistoryRepository
import com.example.domain.repository.VideoLibraryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.util.UUID

class VideoLibraryRepositoryImpl(
    private val dao: VideoItemDao
) : VideoLibraryRepository {
    override val videos: Flow<List<VideoSource>> = dao.observeAll().map { list ->
        list.map { it.toDomain() }
    }

    override suspend fun getVideoById(id: String): VideoSource? = dao.getById(id)?.toDomain()

    override suspend fun upsertVideo(video: VideoSource) = dao.upsert(video.toEntity())

    override suspend fun deleteVideo(id: String) = dao.deleteById(id)
}

class PlaylistRepositoryImpl(
    private val playlistDao: PlaylistDao,
    private val videoItemDao: VideoItemDao
) : PlaylistRepository {

    override val playlists: Flow<List<PlaylistWithVideos>> = combine(
        playlistDao.observePlaylists(),
        playlistDao.observeAllEntries(),
        videoItemDao.observeAll()
    ) { playlistEntities, entries, videoEntities ->
        val videoMap = videoEntities.associate { it.id to it.toDomain() }
        val entriesByPlaylist = entries.groupBy { it.playlistId }
        playlistEntities.map { pl ->
            val orderedVideos = entriesByPlaylist[pl.id]
                .orEmpty()
                .sortedBy { it.positionIndex }
                .mapNotNull { entry -> videoMap[entry.videoId] }
            PlaylistWithVideos(
                playlist = Playlist(
                    id = pl.id,
                    name = pl.name,
                    createdAtMs = pl.createdAtMs,
                    updatedAtMs = pl.updatedAtMs
                ),
                videos = orderedVideos
            )
        }
    }

    override suspend fun getPlaylistById(id: String): PlaylistWithVideos? {
        val pl = playlistDao.getPlaylistById(id) ?: return null
        val videos = playlistDao.getVideosForPlaylist(id).map { it.toDomain() }
        return PlaylistWithVideos(
            playlist = Playlist(pl.id, pl.name, pl.createdAtMs, pl.updatedAtMs),
            videos = videos
        )
    }

    override suspend fun createPlaylist(name: String): Playlist {
        val now = System.currentTimeMillis()
        val pl = Playlist(id = UUID.randomUUID().toString(), name = name.trim(), createdAtMs = now, updatedAtMs = now)
        playlistDao.upsertPlaylist(PlaylistEntity(pl.id, pl.name, pl.createdAtMs, pl.updatedAtMs))
        return pl
    }

    override suspend fun renamePlaylist(id: String, name: String) {
        playlistDao.renamePlaylist(id, name.trim(), System.currentTimeMillis())
    }

    override suspend fun deletePlaylist(id: String) {
        playlistDao.deletePlaylist(id)
    }

    override suspend fun addVideoToPlaylist(playlistId: String, videoId: String) {
        val nextPos = playlistDao.getMaxPositionIndex(playlistId) + 1
        playlistDao.insertEntry(
            PlaylistEntryEntity(
                playlistId = playlistId,
                videoId = videoId,
                positionIndex = nextPos
            )
        )
        playlistDao.touchPlaylist(playlistId, System.currentTimeMillis())
    }

    override suspend fun removeVideoFromPlaylist(playlistId: String, positionIndex: Int) {
        val current = playlistDao.getVideosForPlaylist(playlistId).map { it.id }.toMutableList()
        if (positionIndex in current.indices) {
            current.removeAt(positionIndex)
            playlistDao.replacePlaylistEntries(playlistId, current, System.currentTimeMillis())
        }
    }

    override suspend fun reorderPlaylist(playlistId: String, orderedVideoIds: List<String>) {
        playlistDao.replacePlaylistEntries(playlistId, orderedVideoIds, System.currentTimeMillis())
    }
}

class DestinationRepositoryImpl(
    private val dao: DestinationDao,
    private val cipher: CredentialCipher
) : DestinationRepository {

    override val destinations: Flow<List<StreamDestination>> = dao.observeAll().map { list ->
        list.map { it.toDomain() }
    }

    override suspend fun getDestinationById(id: String): StreamDestination? =
        dao.getById(id)?.toDomain()

    override suspend fun saveDestination(
        id: String?,
        type: DestinationType,
        displayName: String,
        serverUrl: String,
        plainStreamKey: String?,
        encodingProfile: EncodingProfile,
        enabled: Boolean
    ): StreamDestination {
        val existing = id?.let { dao.getById(it) }
        val finalId = existing?.id ?: UUID.randomUUID().toString()
        val encryptedKey: String
        val maskedKey: String
        if (!plainStreamKey.isNullOrBlank()) {
            encryptedKey = cipher.encrypt(plainStreamKey.trim())
            maskedKey = StreamKeyMasker.mask(plainStreamKey.trim())
        } else {
            encryptedKey = existing?.encryptedStreamKey.orEmpty()
            maskedKey = existing?.maskedStreamKey ?: "Not configured"
        }

        val entity = DestinationProfileEntity(
            id = finalId,
            type = type.name,
            displayName = displayName.trim(),
            serverUrl = serverUrl.trim().trimEnd('/'),
            encryptedStreamKey = encryptedKey,
            maskedStreamKey = maskedKey,
            preset = encodingProfile.preset.name,
            width = encodingProfile.width,
            height = encodingProfile.height,
            fps = encodingProfile.fps,
            videoBitrateKbps = encodingProfile.videoBitrateKbps,
            audioBitrateKbps = encodingProfile.audioBitrateKbps,
            keyframeIntervalSec = encodingProfile.keyframeIntervalSec,
            cbrMode = encodingProfile.cbrMode,
            enabled = enabled,
            maxRetries = existing?.maxRetries ?: 5,
            initialBackoffMs = existing?.initialBackoffMs ?: 2_000L,
            maxBackoffMs = existing?.maxBackoffMs ?: 30_000L,
            backoffMultiplier = existing?.backoffMultiplier ?: 2.0f,
            createdAtMs = existing?.createdAtMs ?: System.currentTimeMillis()
        )
        dao.upsert(entity)
        return entity.toDomain()
    }

    override suspend fun setDestinationEnabled(id: String, enabled: Boolean) {
        dao.setEnabled(id, enabled)
    }

    override suspend fun deleteDestination(id: String) {
        dao.deleteById(id)
    }

    override suspend fun decryptStreamKey(destinationId: String): String {
        val entity = dao.getById(destinationId) ?: return ""
        if (entity.encryptedStreamKey.isBlank()) return ""
        return cipher.decrypt(entity.encryptedStreamKey)
    }
}

class StreamingHistoryRepositoryImpl(
    private val dao: StreamingSessionDao
) : StreamingHistoryRepository {

    override val sessions: Flow<List<StreamingSessionRecord>> = dao.observeAll().map { list ->
        list.map { it.toDomain() }
    }

    override suspend fun recordSession(record: StreamingSessionRecord) {
        dao.insert(record.toEntity())
    }

    override suspend fun clearHistory() {
        dao.clearAll()
    }
}

class SettingsRepositoryImpl(
    private val preferencesManager: PreferencesManager
) : SettingsRepository {
    override val preferences: Flow<EnginePreferences> = preferencesManager.preferencesFlow

    override suspend fun updateDefaultEncodingProfile(profile: EncodingProfile) =
        preferencesManager.updateDefaultEncodingProfile(profile)

    override suspend fun updateLoopMode(loopMode: LoopMode) =
        preferencesManager.updateLoopMode(loopMode)

    override suspend fun updateActiveSelection(singleVideoId: String?, playlistId: String?) =
        preferencesManager.updateActiveSelection(singleVideoId, playlistId)

    override suspend fun updateAutoReconnect(enabled: Boolean) =
        preferencesManager.updateAutoReconnect(enabled)

    override suspend fun updateThermalProtection(enabled: Boolean) =
        preferencesManager.updateThermalProtection(enabled)

    override suspend fun updateBatteryWarningThreshold(percent: Int) =
        preferencesManager.updateBatteryWarningThreshold(percent)
}

private fun VideoItemEntity.toDomain() = VideoSource(
    id = id,
    title = title,
    uriString = uriString,
    isRemote = isRemote,
    durationMs = durationMs,
    width = width,
    height = height,
    fps = fps,
    bitrateBps = bitrateBps,
    mimeType = mimeType,
    codec = codec,
    fileSizeBytes = fileSizeBytes,
    thumbnailPath = thumbnailPath,
    addedAtMs = addedAtMs
)

private fun VideoSource.toEntity() = VideoItemEntity(
    id = id,
    title = title,
    uriString = uriString,
    isRemote = isRemote,
    durationMs = durationMs,
    width = width,
    height = height,
    fps = fps,
    bitrateBps = bitrateBps,
    mimeType = mimeType,
    codec = codec,
    fileSizeBytes = fileSizeBytes,
    thumbnailPath = thumbnailPath,
    addedAtMs = addedAtMs
)

private fun DestinationProfileEntity.toDomain(): StreamDestination {
    val destType = runCatching { DestinationType.valueOf(type) }.getOrDefault(DestinationType.CUSTOM_RTMP)
    val resPreset = runCatching { ResolutionPreset.valueOf(preset) }.getOrDefault(ResolutionPreset.P720)
    return StreamDestination(
        id = id,
        type = destType,
        displayName = displayName,
        serverUrl = serverUrl,
        encryptedStreamKey = encryptedStreamKey,
        maskedStreamKey = maskedStreamKey,
        encodingProfile = EncodingProfile(
            preset = resPreset,
            width = width,
            height = height,
            fps = fps,
            videoBitrateKbps = videoBitrateKbps,
            audioBitrateKbps = audioBitrateKbps,
            keyframeIntervalSec = keyframeIntervalSec,
            cbrMode = cbrMode
        ),
        enabled = enabled,
        retryPolicy = RetryPolicy(
            maxRetries = maxRetries,
            initialBackoffMs = initialBackoffMs,
            maxBackoffMs = maxBackoffMs,
            backoffMultiplier = backoffMultiplier
        ),
        createdAtMs = createdAtMs
    )
}

private fun StreamingSessionEntity.toDomain(): StreamingSessionRecord {
    val destType = runCatching { DestinationType.valueOf(destinationType) }.getOrDefault(DestinationType.CUSTOM_RTMP)
    val res = runCatching { StreamingResult.valueOf(result) }.getOrDefault(StreamingResult.STOPPED_BY_USER)
    val errors = errorHistorySerialized
        .split("\n")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    return StreamingSessionRecord(
        sessionId = sessionId,
        destinationId = destinationId,
        destinationName = destinationName,
        destinationType = destType,
        startedAtMs = startedAtMs,
        endedAtMs = endedAtMs,
        durationMs = durationMs,
        resolutionLabel = resolutionLabel,
        fps = fps,
        avgBitrateKbps = avgBitrateKbps,
        maxBitrateKbps = maxBitrateKbps,
        reconnectCount = reconnectCount,
        droppedPackets = droppedPackets,
        errorHistory = errors,
        result = res
    )
}

private fun StreamingSessionRecord.toEntity() = StreamingSessionEntity(
    sessionId = sessionId,
    destinationId = destinationId,
    destinationName = destinationName,
    destinationType = destinationType.name,
    startedAtMs = startedAtMs,
    endedAtMs = endedAtMs,
    durationMs = durationMs,
    resolutionLabel = resolutionLabel,
    fps = fps,
    avgBitrateKbps = avgBitrateKbps,
    maxBitrateKbps = maxBitrateKbps,
    reconnectCount = reconnectCount,
    droppedPackets = droppedPackets,
    errorHistorySerialized = errorHistory.joinToString("\n"),
    result = result.name
)
