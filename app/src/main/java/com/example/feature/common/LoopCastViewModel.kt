package com.example.feature.common

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.LoopCastApplication
import com.example.core.network.RemoteMediaCheckResult
import com.example.domain.model.DestinationRuntime
import com.example.domain.model.DestinationState
import com.example.domain.model.DestinationType
import com.example.domain.model.EncodingProfile
import com.example.domain.model.EngineHealth
import com.example.domain.model.EnginePreferences
import com.example.domain.model.LoopMode
import com.example.domain.model.PlaylistWithVideos
import com.example.domain.model.StreamDestination
import com.example.domain.model.StreamingSessionRecord
import com.example.domain.model.VideoSource
import com.example.streamingengine.destination.AdapterRegistry
import com.example.streamingengine.destination.RtmpTestResult
import com.example.streamingengine.destination.ValidationIssue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed class ImportStatus {
    data object Idle : ImportStatus()
    data class InProgress(val message: String) : ImportStatus()
    data class Success(val message: String) : ImportStatus()
    data class Error(val message: String) : ImportStatus()
}

sealed class ConnectionTestUiState {
    data object Idle : ConnectionTestUiState()
    data object Testing : ConnectionTestUiState()
    data class Result(val testResult: RtmpTestResult) : ConnectionTestUiState()
    data class Error(val message: String) : ConnectionTestUiState()
}

class LoopCastViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as LoopCastApplication).container
    private val videoRepo = container.videoLibraryRepository
    private val playlistRepo = container.playlistRepository
    private val destinationRepo = container.destinationRepository
    private val historyRepo = container.streamingHistoryRepository
    private val settingsRepo = container.settingsRepository
    private val router = container.streamRouter

    val videos: StateFlow<List<VideoSource>> = videoRepo.videos
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlists: StateFlow<List<PlaylistWithVideos>> = playlistRepo.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val destinations: StateFlow<List<StreamDestination>> = destinationRepo.destinations
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val destinationRuntimes: StateFlow<List<DestinationRuntime>> = router.runtimes

    val historySessions: StateFlow<List<StreamingSessionRecord>> = historyRepo.sessions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val preferences: StateFlow<EnginePreferences> = settingsRepo.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), EnginePreferences())

    private val _importStatus = MutableStateFlow<ImportStatus>(ImportStatus.Idle)
    val importStatus: StateFlow<ImportStatus> = _importStatus.asStateFlow()

    private val _connectionTestState = MutableStateFlow<ConnectionTestUiState>(ConnectionTestUiState.Idle)
    val connectionTestState: StateFlow<ConnectionTestUiState> = _connectionTestState.asStateFlow()

    private val _selectedPreviewVideoId = MutableStateFlow<String?>(null)
    val selectedPreviewVideoId: StateFlow<String?> = _selectedPreviewVideoId.asStateFlow()

    val activeQueueSources: StateFlow<List<VideoSource>> = combine(
        videos,
        playlists,
        preferences
    ) { allVideos, allPlaylists, prefs ->
        when (prefs.defaultLoopMode) {
            LoopMode.SINGLE_VIDEO -> {
                val chosen = allVideos.firstOrNull { it.id == prefs.activeSingleVideoId }
                    ?: allVideos.firstOrNull()
                listOfNotNull(chosen)
            }
            LoopMode.PLAYLIST_INFINITE -> {
                val chosenPlaylist = allPlaylists.firstOrNull { it.playlist.id == prefs.activePlaylistId }
                    ?: allPlaylists.firstOrNull()
                chosenPlaylist?.videos.orEmpty()
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val engineHealth: StateFlow<EngineHealth> = combine(
        router.pipelineStatus,
        router.runtimes,
        container.telemetryMonitor.telemetry,
        preferences
    ) { pipeline, runtimes, telemetry, prefs ->
        val activeRuntimes = runtimes.filter { it.state.isActive }
        val streamingRuntimes = runtimes.filter { it.state == DestinationState.STREAMING }
        val requiredKbps = runtimes
            .filter { it.state.isActive || it.destination.enabled }
            .sumOf { it.destination.encodingProfile.totalTargetKbps }
        val actualOutputKbps = streamingRuntimes.sumOf { it.stats.actualBitrateKbps }
        val maxDuration = streamingRuntimes.maxOfOrNull { it.stats.liveDurationMs } ?: 0L
        val bandwidthOk = telemetry.measuredUploadCapacityKbps == 0 ||
            requiredKbps == 0 ||
            telemetry.measuredUploadCapacityKbps >= (requiredKbps * 1.15f)

        EngineHealth(
            isPipelineRunning = pipeline.isRunning,
            isForegroundServiceActive = activeRuntimes.isNotEmpty(),
            activeDestinationCount = activeRuntimes.size,
            totalLiveDurationMs = maxDuration,
            currentLoopIteration = pipeline.loopIteration,
            currentVideoTitle = pipeline.currentVideoTitle,
            loopMode = prefs.defaultLoopMode,
            estimatedRequiredKbps = requiredKbps,
            measuredUploadCapacityKbps = telemetry.measuredUploadCapacityKbps,
            actualTotalOutputKbps = actualOutputKbps,
            networkStability = telemetry.networkStability,
            isBandwidthSufficient = bandwidthOk,
            cpuUsagePercent = telemetry.cpuUsagePercent,
            memoryUsedMb = telemetry.memoryUsedMb,
            memoryTotalMb = telemetry.memoryTotalMb,
            batteryPercent = telemetry.batteryPercent,
            isCharging = telemetry.isCharging,
            thermalLevel = telemetry.thermalLevel,
            activeVideoCodec = prefs.defaultEncodingProfile.videoCodec,
            activeAudioCodec = prefs.defaultEncodingProfile.audioCodec,
            encoderError = pipeline.lastError
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), EngineHealth())

    init {
        viewModelScope.launch {
            combine(activeQueueSources, preferences) { queue, prefs ->
                Triple(queue, prefs.defaultLoopMode, prefs.defaultEncodingProfile)
            }.collect { (queue, loopMode, profile) ->
                router.updateMediaSelection(queue, loopMode, profile)
            }
        }
    }

    fun importLocalVideos(uris: List<Uri>, takePersistablePermission: Boolean) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _importStatus.value = ImportStatus.InProgress("Extracting video metadata...")
            var importedCount = 0
            for (uri in uris) {
                if (takePersistablePermission) {
                    runCatching {
                        getApplication<Application>().contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                }
                val result = runCatching { container.metadataExtractor.extractLocalVideo(uri) }
                result.onSuccess { video ->
                    videoRepo.upsertVideo(video)
                    importedCount++
                    if (preferences.value.activeSingleVideoId == null) {
                        settingsRepo.updateActiveSelection(video.id, preferences.value.activePlaylistId)
                    }
                }
            }
            _importStatus.value = if (importedCount > 0) {
                ImportStatus.Success("Imported $importedCount video${if (importedCount > 1) "s" else ""}")
            } else {
                ImportStatus.Error("Unable to read selected video metadata.")
            }
        }
    }

    fun importRemoteVideoUrl(rawUrl: String) {
        viewModelScope.launch {
            _importStatus.value = ImportStatus.InProgress("Validating remote media URL...")
            when (val check = container.remoteMediaValidator.validateRemoteVideoUrl(rawUrl)) {
                is RemoteMediaCheckResult.Rejected -> {
                    _importStatus.value = ImportStatus.Error(check.reason)
                }
                is RemoteMediaCheckResult.AccessibleVideo -> {
                    _importStatus.value = ImportStatus.InProgress("Inspecting remote stream metadata...")
                    val video = container.metadataExtractor.extractRemoteVideo(
                        url = check.finalUrl,
                        detectedContentType = check.contentType,
                        contentLengthBytes = check.contentLengthBytes
                    )
                    videoRepo.upsertVideo(video)
                    if (preferences.value.activeSingleVideoId == null) {
                        settingsRepo.updateActiveSelection(video.id, preferences.value.activePlaylistId)
                    }
                    _importStatus.value = ImportStatus.Success("Added remote media: ${video.title}")
                }
            }
        }
    }

    fun clearImportStatus() {
        _importStatus.value = ImportStatus.Idle
    }

    fun deleteVideo(videoId: String) {
        viewModelScope.launch {
            videoRepo.deleteVideo(videoId)
        }
    }

    fun selectSingleVideoForLoop(videoId: String) {
        viewModelScope.launch {
            settingsRepo.updateLoopMode(LoopMode.SINGLE_VIDEO)
            settingsRepo.updateActiveSelection(videoId, preferences.value.activePlaylistId)
        }
    }

    fun selectPlaylistForLoop(playlistId: String) {
        viewModelScope.launch {
            settingsRepo.updateLoopMode(LoopMode.PLAYLIST_INFINITE)
            settingsRepo.updateActiveSelection(preferences.value.activeSingleVideoId, playlistId)
        }
    }

    fun setLoopMode(mode: LoopMode) {
        viewModelScope.launch {
            settingsRepo.updateLoopMode(mode)
        }
    }

    fun setPreviewVideo(videoId: String?) {
        _selectedPreviewVideoId.value = videoId
    }

    fun createPlaylist(name: String, initialVideoIds: List<String> = emptyList()) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val playlist = playlistRepo.createPlaylist(name)
            initialVideoIds.forEach { vidId ->
                playlistRepo.addVideoToPlaylist(playlist.id, vidId)
            }
            if (preferences.value.activePlaylistId == null) {
                settingsRepo.updateActiveSelection(preferences.value.activeSingleVideoId, playlist.id)
            }
        }
    }

    fun renamePlaylist(playlistId: String, newName: String) {
        if (newName.isBlank()) return
        viewModelScope.launch {
            playlistRepo.renamePlaylist(playlistId, newName)
        }
    }

    fun deletePlaylist(playlistId: String) {
        viewModelScope.launch {
            playlistRepo.deletePlaylist(playlistId)
        }
    }

    fun addVideoToPlaylist(playlistId: String, videoId: String) {
        viewModelScope.launch {
            playlistRepo.addVideoToPlaylist(playlistId, videoId)
        }
    }

    fun removeVideoFromPlaylist(playlistId: String, index: Int) {
        viewModelScope.launch {
            playlistRepo.removeVideoFromPlaylist(playlistId, index)
        }
    }

    fun movePlaylistItem(playlistId: String, fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            val playlist = playlists.value.firstOrNull { it.playlist.id == playlistId } ?: return@launch
            val list = playlist.videos.map { it.id }.toMutableList()
            if (fromIndex in list.indices && toIndex in list.indices && fromIndex != toIndex) {
                val moved = list.removeAt(fromIndex)
                list.add(toIndex, moved)
                playlistRepo.reorderPlaylist(playlistId, list)
            }
        }
    }

    fun validateDestinationConfig(
        type: DestinationType,
        serverUrl: String,
        hasKey: Boolean,
        profile: EncodingProfile
    ): List<ValidationIssue> {
        return AdapterRegistry.forType(type).validateConfig(serverUrl, hasKey, profile)
    }

    fun saveDestination(
        id: String?,
        type: DestinationType,
        displayName: String,
        serverUrl: String,
        plainStreamKey: String?,
        encodingProfile: EncodingProfile,
        enabled: Boolean
    ) {
        viewModelScope.launch {
            destinationRepo.saveDestination(
                id = id,
                type = type,
                displayName = displayName,
                serverUrl = serverUrl,
                plainStreamKey = plainStreamKey,
                encodingProfile = encodingProfile,
                enabled = enabled
            )
        }
    }

    fun setDestinationEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            destinationRepo.setDestinationEnabled(id, enabled)
        }
    }

    fun deleteDestination(id: String) {
        viewModelScope.launch {
            router.stopDestination(id)
            destinationRepo.deleteDestination(id)
        }
    }

    fun testDestinationConnection(
        type: DestinationType,
        destinationId: String?,
        serverUrl: String,
        plainKeyInput: String
    ) {
        viewModelScope.launch {
            _connectionTestState.value = ConnectionTestUiState.Testing
            val effectiveKey = if (plainKeyInput.isNotBlank()) {
                plainKeyInput.trim()
            } else if (destinationId != null) {
                destinationRepo.decryptStreamKey(destinationId)
            } else {
                ""
            }
            if (effectiveKey.isBlank()) {
                _connectionTestState.value = ConnectionTestUiState.Error("Enter a Stream Key to test connection.")
                return@launch
            }
            val result = runCatching {
                AdapterRegistry.forType(type).testConnection(serverUrl.trim(), effectiveKey)
            }
            result.onSuccess {
                _connectionTestState.value = ConnectionTestUiState.Result(it)
            }.onFailure { err ->
                _connectionTestState.value = ConnectionTestUiState.Error(
                    err.message ?: "Connection test failed"
                )
            }
        }
    }

    fun clearConnectionTestState() {
        _connectionTestState.value = ConnectionTestUiState.Idle
    }

    fun startDestination(destinationId: String) {
        router.startDestination(destinationId)
    }

    fun stopDestination(destinationId: String) {
        router.stopDestination(destinationId)
    }

    fun reconnectDestination(destinationId: String) {
        router.reconnectDestination(destinationId)
    }

    fun startAllEnabled() {
        router.startAllEnabledDestinations()
    }

    fun stopAll() {
        router.stopAll()
    }

    fun updateDefaultEncodingProfile(profile: EncodingProfile) {
        viewModelScope.launch {
            settingsRepo.updateDefaultEncodingProfile(profile)
        }
    }

    fun updateAutoReconnect(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateAutoReconnect(enabled) }
    }

    fun updateThermalProtection(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateThermalProtection(enabled) }
    }

    fun updateBatteryWarningThreshold(percent: Int) {
        viewModelScope.launch { settingsRepo.updateBatteryWarningThreshold(percent) }
    }

    fun clearStreamingHistory() {
        viewModelScope.launch { historyRepo.clearHistory() }
    }

    companion object {
        fun factory(application: Application): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                    return LoopCastViewModel(application) as T
                }
            }
    }
}
