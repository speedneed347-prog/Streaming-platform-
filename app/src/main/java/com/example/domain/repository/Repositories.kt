package com.example.domain.repository

import com.example.domain.model.DestinationType
import com.example.domain.model.EncodingProfile
import com.example.domain.model.EnginePreferences
import com.example.domain.model.LoopMode
import com.example.domain.model.Playlist
import com.example.domain.model.PlaylistWithVideos
import com.example.domain.model.StreamDestination
import com.example.domain.model.StreamingSessionRecord
import com.example.domain.model.VideoSource
import kotlinx.coroutines.flow.Flow

interface VideoLibraryRepository {
    val videos: Flow<List<VideoSource>>
    suspend fun getVideoById(id: String): VideoSource?
    suspend fun upsertVideo(video: VideoSource)
    suspend fun deleteVideo(id: String)
}

interface PlaylistRepository {
    val playlists: Flow<List<PlaylistWithVideos>>
    suspend fun getPlaylistById(id: String): PlaylistWithVideos?
    suspend fun createPlaylist(name: String): Playlist
    suspend fun renamePlaylist(id: String, name: String)
    suspend fun deletePlaylist(id: String)
    suspend fun addVideoToPlaylist(playlistId: String, videoId: String)
    suspend fun removeVideoFromPlaylist(playlistId: String, positionIndex: Int)
    suspend fun reorderPlaylist(playlistId: String, orderedVideoIds: List<String>)
}

interface DestinationRepository {
    val destinations: Flow<List<StreamDestination>>
    suspend fun getDestinationById(id: String): StreamDestination?
    suspend fun saveDestination(
        id: String?,
        type: DestinationType,
        displayName: String,
        serverUrl: String,
        plainStreamKey: String?,
        encodingProfile: EncodingProfile,
        enabled: Boolean
    ): StreamDestination
    suspend fun setDestinationEnabled(id: String, enabled: Boolean)
    suspend fun deleteDestination(id: String)
    suspend fun decryptStreamKey(destinationId: String): String
}

interface StreamingHistoryRepository {
    val sessions: Flow<List<StreamingSessionRecord>>
    suspend fun recordSession(record: StreamingSessionRecord)
    suspend fun clearHistory()
}

interface SettingsRepository {
    val preferences: Flow<EnginePreferences>
    suspend fun updateDefaultEncodingProfile(profile: EncodingProfile)
    suspend fun updateLoopMode(loopMode: LoopMode)
    suspend fun updateActiveSelection(singleVideoId: String?, playlistId: String?)
    suspend fun updateAutoReconnect(enabled: Boolean)
    suspend fun updateThermalProtection(enabled: Boolean)
    suspend fun updateBatteryWarningThreshold(percent: Int)
}
