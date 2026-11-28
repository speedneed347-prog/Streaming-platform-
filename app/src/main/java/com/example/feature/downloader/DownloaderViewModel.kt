package com.example.feature.downloader

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.LoopCastApplication
import com.example.downloader.engine.DownloadManager
import com.example.downloader.engine.EngineDiagnosticsRunner
import com.example.downloader.model.AudioOutputFormat
import com.example.downloader.model.ContainerFormatChoice
import com.example.downloader.model.DiagnosticStatus
import com.example.downloader.model.DiagnosticsReport
import com.example.downloader.model.DownloadEventDto
import com.example.downloader.model.DownloadMode
import com.example.downloader.model.DownloadStatus
import com.example.downloader.model.DownloadTask
import com.example.downloader.model.DownloaderSettings
import com.example.downloader.model.EngineHealthStatus
import com.example.downloader.model.EngineInitPhase
import com.example.downloader.model.ExtractedMediaInfo
import com.example.downloader.model.HistoryFilter
import com.example.downloader.model.PlaylistApiRequest
import com.example.downloader.model.ServerHealthResponse
import com.example.downloader.model.StorageInfo
import com.example.downloader.model.SubtitleFormat
import com.example.downloader.model.UniversalDownloadRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed class UniversalAnalysisUiState {
    data object Idle : UniversalAnalysisUiState()
    data class Analyzing(val url: String) : UniversalAnalysisUiState()
    data class Ready(val info: ExtractedMediaInfo) : UniversalAnalysisUiState()
    data class Error(val message: String) : UniversalAnalysisUiState()
}

data class UniversalDownloadConfig(
    val mode: DownloadMode = DownloadMode.BEST_VIDEO_AUDIO,
    val maxHeightPx: Int? = null, // null = Best Available
    val customFormatId: String? = null,
    val preferredContainer: ContainerFormatChoice = ContainerFormatChoice.AUTO,
    val audioFormat: AudioOutputFormat = AudioOutputFormat.MP3,
    val audioBitrateKbps: Int = 192,
    val downloadSubtitles: Boolean = false,
    val subtitleLanguage: String = "en",
    val subtitleFormat: SubtitleFormat = SubtitleFormat.SRT,
    val embedSubtitles: Boolean = false,
    val embedMetadata: Boolean = true,
    val embedThumbnail: Boolean = true,
    val saveDescription: Boolean = false,
    val saveThumbnail: Boolean = false,
    val liveRecordDurationSec: Int = 0,
    val trimStartSec: Int? = null,
    val trimEndSec: Int? = null,
    val videoCompressCrf: Int? = null
)

data class PendingDuplicatePrompt(
    val request: UniversalDownloadRequest,
    val message: String
)

data class PendingMobileDataPrompt(
    val request: UniversalDownloadRequest,
    val title: String
)

class DownloaderViewModel(
    private val application: Application,
    private val downloadManager: DownloadManager
) : ViewModel() {

    private val apiClient = downloadManager.apiClient

    private val _urlInput = MutableStateFlow("")
    val urlInput: StateFlow<String> = _urlInput.asStateFlow()

    private val _analysisState = MutableStateFlow<UniversalAnalysisUiState>(UniversalAnalysisUiState.Idle)
    val analysisState: StateFlow<UniversalAnalysisUiState> = _analysisState.asStateFlow()

    private val _downloadConfig = MutableStateFlow(UniversalDownloadConfig())
    val downloadConfig: StateFlow<UniversalDownloadConfig> = _downloadConfig.asStateFlow()

    // Playlist & Batch state
    private val _playlistUrlInput = MutableStateFlow("")
    val playlistUrlInput: StateFlow<String> = _playlistUrlInput.asStateFlow()

    private val _playlistInfo = MutableStateFlow<ExtractedMediaInfo?>(null)
    val playlistInfo: StateFlow<ExtractedMediaInfo?> = _playlistInfo.asStateFlow()

    private val _playlistLoading = MutableStateFlow(false)
    val playlistLoading: StateFlow<Boolean> = _playlistLoading.asStateFlow()

    private val _playlistError = MutableStateFlow<String?>(null)
    val playlistError: StateFlow<String?> = _playlistError.asStateFlow()

    private val _selectedPlaylistItemIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedPlaylistItemIds: StateFlow<Set<String>> = _selectedPlaylistItemIds.asStateFlow()

    private val _batchUrlsInput = MutableStateFlow("")
    val batchUrlsInput: StateFlow<String> = _batchUrlsInput.asStateFlow()

    // Engine Health, Diagnostics & Update state
    private val _engineHealth = MutableStateFlow(
        EngineHealthStatus(
            initPhase = downloadManager.engineInitPhaseFlow.value.name,
            initStatusDetail = "Checking runtime...",
            ytDlpInstalled = false,
            ytDlpVersion = "Initializing...",
            ffmpegInstalled = false,
            ffmpegVersion = "Checking...",
            localServerRunning = downloadManager.localServer.isRunning,
            localServerAddress = if (downloadManager.localServer.isRunning) downloadManager.localServer.baseUrl else "Starting...",
            diagnostics = downloadManager.diagnosticsRunner.defaultPendingChecks()
        )
    )
    val engineHealth: StateFlow<EngineHealthStatus> = _engineHealth.asStateFlow()

    private val _serverHealth = MutableStateFlow<ServerHealthResponse?>(null)
    val serverHealth: StateFlow<ServerHealthResponse?> = _serverHealth.asStateFlow()

    private val _diagnosticsReport = MutableStateFlow(downloadManager.diagnosticsRunner.getLastReport())
    val diagnosticsReport: StateFlow<DiagnosticsReport> = _diagnosticsReport.asStateFlow()

    private val _diagnosticsRunning = MutableStateFlow(false)
    val diagnosticsRunning: StateFlow<Boolean> = _diagnosticsRunning.asStateFlow()

    private val _sampleTestStatus = MutableStateFlow<String?>(null)
    val sampleTestStatus: StateFlow<String?> = _sampleTestStatus.asStateFlow()

    private val _engineBusy = MutableStateFlow(false)
    val engineBusy: StateFlow<Boolean> = _engineBusy.asStateFlow()

    private val _historyFilter = MutableStateFlow(HistoryFilter.ALL)
    val historyFilter: StateFlow<HistoryFilter> = _historyFilter.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _pendingDuplicate = MutableStateFlow<PendingDuplicatePrompt?>(null)
    val pendingDuplicate: StateFlow<PendingDuplicatePrompt?> = _pendingDuplicate.asStateFlow()

    private val _pendingMobileData = MutableStateFlow<PendingMobileDataPrompt?>(null)
    val pendingMobileData: StateFlow<PendingMobileDataPrompt?> = _pendingMobileData.asStateFlow()

    private val _sseEvents = MutableStateFlow<Map<String, DownloadEventDto>>(emptyMap())

    val settings: StateFlow<DownloaderSettings> = downloadManager.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DownloaderSettings())

    // Merge Room task rows with live metrics AND live SSE events from http://127.0.0.1:<port>/api/events
    val allTasks: StateFlow<List<DownloadTask>> = combine(
        downloadManager.allTasks,
        downloadManager.liveMetrics,
        _sseEvents
    ) { tasks, metrics, sseMap ->
        tasks.map { task ->
            val live = metrics[task.id]
            val sse = sseMap[task.id]
            if (task.status.isActiveTransfer) {
                task.copy(
                    downloadedBytes = live?.downloadedBytes ?: sse?.downloadedBytes ?: task.downloadedBytes,
                    totalBytes = when {
                        live != null && live.totalBytes > 0L -> live.totalBytes
                        sse != null && sse.totalBytes > 0L -> sse.totalBytes
                        else -> task.totalBytes
                    },
                    speedBytesPerSec = live?.speedBytesPerSec ?: sse?.speedBytesPerSec ?: task.speedBytesPerSec,
                    etaSeconds = live?.etaSeconds ?: sse?.etaSeconds ?: task.etaSeconds,
                    supportsRangeResume = live?.supportsRangeResume ?: task.supportsRangeResume
                )
            } else {
                task
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val storageInfo: StateFlow<StorageInfo> = combine(
        downloadManager.totalCompletedBytes,
        downloadManager.settings
    ) { downloadedBytes, currentSettings ->
        downloadManager.storageManager.getStorageInfo(
            totalDownloadedBytes = downloadedBytes,
            folderDisplay = currentSettings.storageFolderDisplay
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StorageInfo())

    val filteredHistoryTasks: StateFlow<List<DownloadTask>> = combine(
        downloadManager.historyTasks,
        _historyFilter
    ) { history, filter ->
        when (filter) {
            HistoryFilter.ALL -> history
            HistoryFilter.COMPLETED -> history.filter { it.status == DownloadStatus.COMPLETED }
            HistoryFilter.FAILED -> history.filter { it.status == DownloadStatus.FAILED }
            HistoryFilter.CANCELLED -> history.filter { it.status == DownloadStatus.CANCELLED }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        // Subscribe to embedded 127.0.0.1 SSE stream for real-time progress updates
        viewModelScope.launch {
            apiClient.observeEvents()
                .catch { /* Reconnects automatically on next observation */ }
                .collect { event ->
                    if (event.taskId.isNotBlank()) {
                        _sseEvents.update { it + (event.taskId to event) }
                    }
                }
        }
        // Automatically refresh live engine health whenever initialization phase changes
        // (NOT_STARTED -> INITIALIZING -> READY / FAILED) so UI never stays stuck in PENDING!
        viewModelScope.launch {
            downloadManager.engineInitPhaseFlow.collect {
                refreshEngineHealth(checkRemoteLatest = false)
            }
        }
    }

    fun onUrlInputChange(value: String) {
        _urlInput.value = value
    }

    fun pasteUrl(rawText: String?) {
        val cleaned = rawText?.trim().orEmpty()
        if (cleaned.isNotEmpty()) {
            _urlInput.value = cleaned
        } else {
            _snackbarMessage.value = "Clipboard is empty."
        }
    }

    /**
     * Universal URL extraction via embedded local REST API: POST http://127.0.0.1:<port>/api/extract
     */
    fun analyzeCurrentUrl(
        onSingleVideoReady: (() -> Unit)? = null,
        onPlaylistReady: (() -> Unit)? = null
    ) {
        val target = _urlInput.value.trim()
        if (target.isEmpty()) {
            _analysisState.value = UniversalAnalysisUiState.Error("Paste or enter any supported website, social media, playlist, live, or direct media URL.")
            return
        }
        viewModelScope.launch {
            _analysisState.value = UniversalAnalysisUiState.Analyzing(target)
            val isLikelyPlaylist = target.contains("list=", ignoreCase = true) || target.contains("/playlist", ignoreCase = true)
            apiClient.extract(url = target, flatPlaylist = isLikelyPlaylist).fold(
                onSuccess = { info ->
                    _analysisState.value = UniversalAnalysisUiState.Ready(info)
                    initializeConfigFromExtraction(info)
                    if (info.isPlaylist && info.playlistEntries.isNotEmpty()) {
                        _playlistUrlInput.value = target
                        _playlistInfo.value = info
                        _selectedPlaylistItemIds.value = info.playlistEntries.map { it.id }.toSet()
                        onPlaylistReady?.invoke()
                    } else {
                        onSingleVideoReady?.invoke()
                    }
                },
                onFailure = { err ->
                    _analysisState.value = UniversalAnalysisUiState.Error(
                        err.message ?: "Unable to extract media info from this URL."
                    )
                }
            )
        }
    }

    /**
     * Quick Download action from Dashboard:
     * Extracts real formats via POST /api/extract; if autoFormatSelection is ON and single video, starts immediately,
     * otherwise opens Quality Selection or Playlist Downloader!
     */
    fun quickAnalyzeAndDownload(
        onSelectQualityNavigate: () -> Unit,
        onPlaylistNavigate: () -> Unit,
        onStartedNavigate: () -> Unit
    ) {
        val target = _urlInput.value.trim()
        if (target.isEmpty()) {
            _snackbarMessage.value = "Enter or paste a valid URL first."
            return
        }
        viewModelScope.launch {
            _analysisState.value = UniversalAnalysisUiState.Analyzing(target)
            val isLikelyPlaylist = target.contains("list=", ignoreCase = true) || target.contains("/playlist", ignoreCase = true)
            apiClient.extract(url = target, flatPlaylist = isLikelyPlaylist).fold(
                onSuccess = { info ->
                    _analysisState.value = UniversalAnalysisUiState.Ready(info)
                    initializeConfigFromExtraction(info)
                    if (info.isPlaylist && info.playlistEntries.isNotEmpty()) {
                        _playlistUrlInput.value = target
                        _playlistInfo.value = info
                        _selectedPlaylistItemIds.value = info.playlistEntries.map { it.id }.toSet()
                        onPlaylistNavigate()
                    } else if (settings.value.autoFormatSelection) {
                        val req = buildUniversalRequest(info, _downloadConfig.value, allowDuplicate = false)
                        requestStartUniversalDownload(req, info.title, onStartedNavigate)
                    } else {
                        onSelectQualityNavigate()
                    }
                },
                onFailure = { err ->
                    val msg = err.message ?: "Extraction failed."
                    _analysisState.value = UniversalAnalysisUiState.Error(msg)
                    _snackbarMessage.value = msg
                }
            )
        }
    }

    private fun initializeConfigFromExtraction(info: ExtractedMediaInfo) {
        val s = settings.value
        val preferredHeight = parseDefaultQualityHeight(s.defaultQualityLabel, info.availableHeights)
        val audioFmt = AudioOutputFormat.entries.firstOrNull { it.name == s.defaultAudioFormat }
            ?: AudioOutputFormat.MP3
        val subFmt = SubtitleFormat.entries.firstOrNull { it.name == s.preferredSubtitleFormat }
            ?: SubtitleFormat.SRT
        val preferredSubLang = info.subtitles.firstOrNull {
            it.languageCode.equals(s.preferredSubtitleLanguage, ignoreCase = true)
        }?.languageCode ?: info.subtitles.firstOrNull()?.languageCode ?: s.preferredSubtitleLanguage

        _downloadConfig.value = UniversalDownloadConfig(
            mode = DownloadMode.BEST_VIDEO_AUDIO,
            maxHeightPx = preferredHeight,
            customFormatId = info.formats.firstOrNull()?.formatId,
            preferredContainer = ContainerFormatChoice.AUTO,
            audioFormat = audioFmt,
            audioBitrateKbps = s.defaultAudioBitrateKbps,
            downloadSubtitles = s.downloadSubtitlesByDefault && info.subtitles.isNotEmpty(),
            subtitleLanguage = preferredSubLang,
            subtitleFormat = subFmt,
            embedSubtitles = s.embedSubtitles,
            embedMetadata = s.embedMetadata,
            embedThumbnail = s.embedThumbnail,
            saveDescription = s.saveDescription,
            saveThumbnail = false,
            liveRecordDurationSec = if (info.isLive) 0 else 0
        )
    }

    fun updateDownloadConfig(transform: (UniversalDownloadConfig) -> UniversalDownloadConfig) {
        _downloadConfig.update(transform)
    }

    fun startConfiguredDownload(onStarted: () -> Unit = {}) {
        val ready = _analysisState.value as? UniversalAnalysisUiState.Ready ?: return
        val req = buildUniversalRequest(ready.info, _downloadConfig.value, allowDuplicate = false)
        requestStartUniversalDownload(req, ready.info.title, onStarted)
    }

    private fun requestStartUniversalDownload(
        request: UniversalDownloadRequest,
        title: String,
        onStarted: () -> Unit = {}
    ) {
        val currentSettings = settings.value
        if (currentSettings.mobileDataWarning && !currentSettings.wifiOnly && downloadManager.isOnMeteredNetwork()) {
            _pendingMobileData.value = PendingMobileDataPrompt(request = request, title = title)
            return
        }
        submitUniversalDownload(request, onStarted)
    }

    fun confirmMobileDataDownload(onStarted: () -> Unit = {}) {
        val pending = _pendingMobileData.value ?: return
        _pendingMobileData.value = null
        submitUniversalDownload(pending.request, onStarted)
    }

    fun dismissMobileDataPrompt() {
        _pendingMobileData.value = null
    }

    fun confirmDuplicateDownload(onStarted: () -> Unit = {}) {
        val pending = _pendingDuplicate.value ?: return
        _pendingDuplicate.value = null
        submitUniversalDownload(pending.request.copy(allowDuplicateOverride = true), onStarted)
    }

    fun dismissDuplicatePrompt() {
        _pendingDuplicate.value = null
    }

    private fun submitUniversalDownload(
        request: UniversalDownloadRequest,
        onStarted: () -> Unit
    ) {
        viewModelScope.launch {
            runCatching { apiClient.startDownload(request) }.fold(
                onSuccess = { resp ->
                    if (resp.ok) {
                        _snackbarMessage.value = resp.message
                        onStarted()
                    } else if ((resp.duplicateDetected || resp.message.contains("already", ignoreCase = true)) && !request.allowDuplicateOverride) {
                        _pendingDuplicate.value = PendingDuplicatePrompt(request, resp.message)
                    } else {
                        _snackbarMessage.value = resp.message
                    }
                },
                onFailure = { err ->
                    _snackbarMessage.value = err.message ?: "Failed to queue download via local engine."
                }
            )
        }
    }

    // --- Playlist & Batch URL Downloader ---

    fun onPlaylistUrlInputChange(value: String) {
        _playlistUrlInput.value = value
    }

    fun analyzePlaylistUrl() {
        val target = _playlistUrlInput.value.trim()
        if (target.isEmpty()) {
            _playlistError.value = "Enter a playlist or channel URL first."
            return
        }
        viewModelScope.launch {
            _playlistLoading.value = true
            _playlistError.value = null
            apiClient.processPlaylist(PlaylistApiRequest(url = target)).fold(
                onSuccess = { info ->
                    _playlistInfo.value = info
                    _selectedPlaylistItemIds.value = info.playlistEntries.map { it.id }.toSet()
                    if (info.playlistEntries.isEmpty()) {
                        _playlistError.value = "No playlist entries found. Use Single URL Analyzer for individual videos."
                    }
                },
                onFailure = { err ->
                    _playlistError.value = err.message ?: "Playlist extraction failed."
                }
            )
            _playlistLoading.value = false
        }
    }

    fun togglePlaylistItem(itemId: String) {
        _selectedPlaylistItemIds.update { current ->
            if (itemId in current) current - itemId else current + itemId
        }
    }

    fun selectAllPlaylistItems(selectAll: Boolean) {
        val entries = _playlistInfo.value?.playlistEntries.orEmpty()
        _selectedPlaylistItemIds.value = if (selectAll) entries.map { it.id }.toSet() else emptySet()
    }

    fun enqueuePlaylistItems(
        downloadAll: Boolean,
        mode: DownloadMode,
        maxHeightPx: Int?,
        audioFormat: AudioOutputFormat,
        onQueued: () -> Unit
    ) {
        val info = _playlistInfo.value ?: return
        val targets = if (downloadAll) {
            info.playlistEntries
        } else {
            val selected = _selectedPlaylistItemIds.value
            info.playlistEntries.filter { it.id in selected }
        }
        if (targets.isEmpty()) {
            _snackbarMessage.value = "Select at least one playlist item first."
            return
        }
        val s = settings.value
        viewModelScope.launch {
            var queuedCount = 0
            var skippedCount = 0
            for (item in targets) {
                val req = UniversalDownloadRequest(
                    url = item.url,
                    title = item.title,
                    extractorName = info.extractorName,
                    thumbnailUrl = item.thumbnailUrl,
                    mode = mode,
                    maxHeightPx = maxHeightPx,
                    audioFormat = audioFormat,
                    audioBitrateKbps = s.defaultAudioBitrateKbps,
                    embedMetadata = s.embedMetadata,
                    embedThumbnail = s.embedThumbnail
                )
                val res = runCatching { apiClient.startDownload(req) }.getOrNull()
                if (res?.ok == true) queuedCount++ else skippedCount++
            }
            _snackbarMessage.value = buildString {
                append("Queued $queuedCount playlist item(s)")
                if (skippedCount > 0) append(" ($skippedCount duplicate/skipped)")
                append(".")
            }
            if (queuedCount > 0) onQueued()
        }
    }

    fun onBatchUrlsInputChange(value: String) {
        _batchUrlsInput.value = value
    }

    fun enqueueBatchUrls(
        mode: DownloadMode,
        maxHeightPx: Int?,
        audioFormat: AudioOutputFormat,
        onQueued: () -> Unit
    ) {
        val urls = _batchUrlsInput.value
            .lines()
            .map { it.trim() }
            .filter { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
            .distinct()

        if (urls.isEmpty()) {
            _snackbarMessage.value = "Paste one or more HTTP/HTTPS URLs (one per line)."
            return
        }
        val s = settings.value
        viewModelScope.launch {
            var queuedCount = 0
            var skippedCount = 0
            for (url in urls) {
                val req = UniversalDownloadRequest(
                    url = url,
                    mode = mode,
                    maxHeightPx = maxHeightPx,
                    audioFormat = audioFormat,
                    audioBitrateKbps = s.defaultAudioBitrateKbps,
                    embedMetadata = s.embedMetadata,
                    embedThumbnail = s.embedThumbnail
                )
                val res = runCatching { apiClient.startDownload(req) }.getOrNull()
                if (res?.ok == true) queuedCount++ else skippedCount++
            }
            _snackbarMessage.value = buildString {
                append("Batch queued $queuedCount URL(s)")
                if (skippedCount > 0) append(" ($skippedCount duplicate/skipped)")
                append(".")
            }
            if (queuedCount > 0) {
                _batchUrlsInput.value = ""
                onQueued()
            }
        }
    }

    // --- Task Actions via Local REST API (`http://127.0.0.1:<port>/api/downloads/{id}/...`) ---

    fun pauseDownload(taskId: String) {
        viewModelScope.launch { apiClient.pauseDownload(taskId) }
    }

    fun resumeDownload(taskId: String) {
        viewModelScope.launch { apiClient.resumeDownload(taskId) }
    }

    fun cancelDownload(taskId: String) {
        viewModelScope.launch { apiClient.cancelDownload(taskId) }
    }

    fun retryDownload(taskId: String) {
        viewModelScope.launch { apiClient.retryDownload(taskId) }
    }

    fun deleteDownload(taskId: String, deleteLocalFile: Boolean = false) {
        viewModelScope.launch {
            downloadManager.deleteDownload(taskId, deleteLocalFile)
            _snackbarMessage.value = if (deleteLocalFile) "Download and file removed." else "Removed from download list."
        }
    }

    fun openDownload(task: DownloadTask) {
        val opened = downloadManager.openDownloadedMedia(task)
        if (!opened) {
            _snackbarMessage.value = "No media player found or file is no longer accessible."
        }
    }

    fun shareDownload(task: DownloadTask) {
        val shared = downloadManager.shareDownloadedMedia(task)
        if (!shared) {
            _snackbarMessage.value = "Unable to share this file."
        }
    }

    fun importAndUseInLoopStudio(task: DownloadTask, onReadyForStudio: (videoId: String) -> Unit) {
        viewModelScope.launch {
            val videoId = downloadManager.ensureImportedToLibrary(task)
            if (videoId != null) {
                onReadyForStudio(videoId)
            } else {
                _snackbarMessage.value = "Only video files can be loaded into Loop Studio."
            }
        }
    }

    fun extractAudioFromCompleted(task: DownloadTask, format: AudioOutputFormat = AudioOutputFormat.MP3) {
        viewModelScope.launch {
            _snackbarMessage.value = "Extracting ${format.label} with bundled FFmpeg..."
            val bitrate = settings.value.defaultAudioBitrateKbps
            downloadManager.extractAudioFromCompletedDownload(task, format, bitrate).fold(
                onSuccess = { newTask ->
                    _snackbarMessage.value = "Saved ${newTask.fileName} to ${newTask.storageLocationDisplay}"
                },
                onFailure = { err ->
                    _snackbarMessage.value = err.message ?: "FFmpeg audio extraction failed."
                }
            )
        }
    }

    fun convertCompletedContainer(task: DownloadTask, container: ContainerFormatChoice) {
        viewModelScope.launch {
            _snackbarMessage.value = "Converting to ${container.label} via bundled FFmpeg..."
            downloadManager.convertCompletedVideoContainer(task, container).fold(
                onSuccess = { newTask ->
                    _snackbarMessage.value = "Converted & saved ${newTask.fileName}"
                },
                onFailure = { err ->
                    _snackbarMessage.value = err.message ?: "FFmpeg conversion failed."
                }
            )
        }
    }

    // --- Engine Management (yt-dlp + FFmpeg + Local Server 127.0.0.1 + 8-Check Diagnostics) ---

    fun refreshEngineHealth(checkRemoteLatest: Boolean = false) {
        viewModelScope.launch {
            _engineBusy.value = true
            val result = runCatching {
                if (checkRemoteLatest) {
                    val status = apiClient.getEngineStatus(checkUpdates = true)
                    val health = runCatching { apiClient.getHealth() }.getOrNull()
                    status to health
                } else {
                    val health = apiClient.getHealth()
                    health.engineStatus to health
                }
            }
            result.fold(
                onSuccess = { (status, healthResp) ->
                    _engineHealth.value = status
                    if (healthResp != null) _serverHealth.value = healthResp
                    if (checkRemoteLatest) {
                        _snackbarMessage.value = if (status.updateAvailable) {
                            "Update available: ${status.latestCompatibleVersion} (installed: ${status.ytDlpVersion})."
                        } else if (status.ytDlpInstalled) {
                            "yt-dlp engine verified (${status.ytDlpVersion})."
                        } else {
                            status.lastError ?: "yt-dlp engine is not ready yet."
                        }
                    }
                },
                onFailure = { err ->
                    val errMsg = err.message ?: "Could not inspect engine status."
                    _engineHealth.update { current ->
                        current.copy(
                            initPhase = EngineInitPhase.FAILED.name,
                            lastError = errMsg,
                            recentLogs = downloadManager.engineLogBuffer.snapshot()
                        )
                    }
                    _snackbarMessage.value = errMsg
                }
            )
            _engineBusy.value = false
        }
    }

    fun reinitializeEngine() {
        viewModelScope.launch {
            _engineBusy.value = true
            _engineHealth.update {
                it.copy(
                    initPhase = EngineInitPhase.INITIALIZING.name,
                    initStatusDetail = "Re-initializing yt-dlp & FFmpeg runtimes..."
                )
            }
            runCatching { apiClient.initializeEngine() }.fold(
                onSuccess = { status ->
                    _engineHealth.value = status
                    _serverHealth.value = runCatching { apiClient.getHealth() }.getOrNull()
                    _snackbarMessage.value = if (status.healthy) {
                        "Engines verified: yt-dlp ${status.ytDlpVersion} & FFmpeg ready."
                    } else {
                        status.lastError ?: status.initStatusDetail
                    }
                },
                onFailure = { err ->
                    val errMsg = err.message ?: "Engine initialization failed."
                    _engineHealth.update {
                        it.copy(
                            initPhase = EngineInitPhase.FAILED.name,
                            lastError = errMsg,
                            recentLogs = downloadManager.engineLogBuffer.snapshot()
                        )
                    }
                    _snackbarMessage.value = errMsg
                }
            )
            _engineBusy.value = false
        }
    }

    fun runEngineDiagnostics() {
        viewModelScope.launch {
            _diagnosticsRunning.value = true
            _diagnosticsReport.update { report ->
                report.copy(
                    checks = report.checks.map { it.copy(status = DiagnosticStatus.RUNNING, summary = "Running check...") }
                )
            }
            runCatching { apiClient.runDiagnostics() }.fold(
                onSuccess = { report ->
                    _diagnosticsReport.value = report
                    refreshEngineHealth(checkRemoteLatest = false)
                    _snackbarMessage.value = "Diagnostics complete: ${report.passedCount} PASS, ${report.failedCount} FAIL."
                },
                onFailure = { err ->
                    val errMsg = err.message ?: "Diagnostics execution failed."
                    _snackbarMessage.value = errMsg
                }
            )
            _diagnosticsRunning.value = false
        }
    }

    /**
     * Tests the complete real Universal Downloader pipeline (POST /api/extract -> format listing ->
     * POST /api/download -> SSE progress -> final media file) with an authorized public CC sample MP4 URL.
     */
    fun runAuthorizedSampleMediaTest(onDownloadStarted: () -> Unit = {}) {
        val sampleUrl = EngineDiagnosticsRunner.SAMPLE_AUTHORIZED_TEST_URL
        viewModelScope.launch {
            _sampleTestStatus.value = "Extracting sample media metadata via local API..."
            apiClient.extract(sampleUrl, flatPlaylist = false).fold(
                onSuccess = { info ->
                    _sampleTestStatus.value = "Extracted '${info.title}' (${info.formats.size} format(s)). Starting download..."
                    val req = UniversalDownloadRequest(
                        url = info.webpageUrl.ifBlank { sampleUrl },
                        title = info.title.ifBlank { "Sample Verification Video" },
                        extractorName = info.extractorName,
                        thumbnailUrl = info.thumbnailUrl,
                        mode = DownloadMode.BEST_VIDEO_AUDIO,
                        preferredContainer = ContainerFormatChoice.MP4,
                        allowDuplicateOverride = true
                    )
                    runCatching { apiClient.startDownload(req) }.fold(
                        onSuccess = { resp ->
                            _sampleTestStatus.value = if (resp.ok) {
                                "PASS: Extracted ${info.formats.size} format(s) & queued download (${resp.taskId?.take(8)})."
                            } else {
                                "Download rejected: ${resp.message}"
                            }
                            _snackbarMessage.value = resp.message
                            refreshEngineHealth(checkRemoteLatest = false)
                            if (resp.ok) onDownloadStarted()
                        },
                        onFailure = { err ->
                            val msg = "Sample download start failed: ${err.message}"
                            _sampleTestStatus.value = "FAIL: $msg"
                            _snackbarMessage.value = msg
                        }
                    )
                },
                onFailure = { err ->
                    val msg = err.message ?: "Sample extraction failed."
                    _sampleTestStatus.value = "FAIL: $msg"
                    _snackbarMessage.value = msg
                    refreshEngineHealth(checkRemoteLatest = false)
                }
            )
        }
    }

    fun buildCopyableDiagnosticsReport(): String {
        return EngineDiagnosticsRunner.formatCopyableDiagnosticsReport(
            health = _engineHealth.value,
            report = _diagnosticsReport.value
        )
    }

    fun notifyDiagnosticsCopied() {
        _snackbarMessage.value = "Diagnostics & engine logs copied to clipboard."
    }

    fun updateEngineNow() {
        viewModelScope.launch {
            _engineBusy.value = true
            runCatching { apiClient.updateEngine() }.fold(
                onSuccess = { res ->
                    _snackbarMessage.value = res.message
                    refreshEngineHealth(checkRemoteLatest = false)
                },
                onFailure = { err ->
                    _snackbarMessage.value = err.message ?: "yt-dlp update failed."
                    _engineBusy.value = false
                }
            )
        }
    }

    // --- History & Snackbar ---

    fun setHistoryFilter(filter: HistoryFilter) {
        _historyFilter.value = filter
    }

    fun clearHistory() {
        viewModelScope.launch {
            downloadManager.clearHistory()
            _snackbarMessage.value = "Download history cleared."
        }
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    // --- All 14 Download Settings persisted in DataStore ---

    fun updateMaxConcurrent(value: Int) {
        viewModelScope.launch { downloadManager.preferencesManager.updateMaxConcurrent(value) }
    }

    fun updateMaxQueueSize(value: Int) {
        viewModelScope.launch { downloadManager.preferencesManager.updateMaxQueueSize(value) }
    }

    fun updateDefaultQuality(label: String) {
        viewModelScope.launch { downloadManager.preferencesManager.updateDefaultQuality(label) }
    }

    fun updateDefaultAudioFormat(format: AudioOutputFormat) {
        viewModelScope.launch { downloadManager.preferencesManager.updateDefaultAudioFormat(format.name) }
    }

    fun updateDefaultAudioBitrate(kbps: Int) {
        viewModelScope.launch { downloadManager.preferencesManager.updateDefaultAudioBitrate(kbps) }
    }

    fun updateAutoFormatSelection(enabled: Boolean) {
        viewModelScope.launch { downloadManager.preferencesManager.updateAutoFormatSelection(enabled) }
    }

    fun updateAutoMergeVideoAudio(enabled: Boolean) {
        viewModelScope.launch { downloadManager.preferencesManager.updateAutoMergeVideoAudio(enabled) }
    }

    fun updateFilenameTemplate(template: String) {
        viewModelScope.launch {
            downloadManager.preferencesManager.updateFilenameTemplate(template)
            _snackbarMessage.value = "Filename template updated."
        }
    }

    fun updateWifiOnly(enabled: Boolean) {
        viewModelScope.launch { downloadManager.preferencesManager.updateWifiOnly(enabled) }
    }

    fun updateMobileDataWarning(enabled: Boolean) {
        viewModelScope.launch { downloadManager.preferencesManager.updateMobileDataWarning(enabled) }
    }

    fun updateBackgroundDownloading(enabled: Boolean) {
        viewModelScope.launch { downloadManager.preferencesManager.updateBackgroundDownloading(enabled) }
    }

    fun updateAutoRetryCount(count: Int) {
        viewModelScope.launch { downloadManager.preferencesManager.updateAutoRetryCount(count) }
    }

    fun updateNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch { downloadManager.preferencesManager.updateNotificationsEnabled(enabled) }
    }

    fun updateDuplicateDetection(enabled: Boolean) {
        viewModelScope.launch { downloadManager.preferencesManager.updateDuplicateDetection(enabled) }
    }

    fun updateAutoImportToLibrary(enabled: Boolean) {
        viewModelScope.launch { downloadManager.preferencesManager.updateAutoImportToLibrary(enabled) }
    }

    fun updateAutoGenerateThumbnail(enabled: Boolean) {
        viewModelScope.launch { downloadManager.preferencesManager.updateAutoGenerateThumbnail(enabled) }
    }

    fun updateDownloadSubtitlesByDefault(enabled: Boolean) {
        val s = settings.value
        viewModelScope.launch {
            downloadManager.preferencesManager.updateSubtitlePreferences(
                downloadByDefault = enabled,
                language = s.preferredSubtitleLanguage,
                format = s.preferredSubtitleFormat,
                embed = s.embedSubtitles
            )
        }
    }

    fun updatePreferredSubtitleLanguage(lang: String) {
        val s = settings.value
        viewModelScope.launch {
            downloadManager.preferencesManager.updateSubtitlePreferences(
                downloadByDefault = s.downloadSubtitlesByDefault,
                language = lang,
                format = s.preferredSubtitleFormat,
                embed = s.embedSubtitles
            )
        }
    }

    fun updatePreferredSubtitleFormat(format: SubtitleFormat) {
        val s = settings.value
        viewModelScope.launch {
            downloadManager.preferencesManager.updateSubtitlePreferences(
                downloadByDefault = s.downloadSubtitlesByDefault,
                language = s.preferredSubtitleLanguage,
                format = format.name,
                embed = s.embedSubtitles
            )
        }
    }

    fun updateEmbedSubtitles(enabled: Boolean) {
        val s = settings.value
        viewModelScope.launch {
            downloadManager.preferencesManager.updateSubtitlePreferences(
                downloadByDefault = s.downloadSubtitlesByDefault,
                language = s.preferredSubtitleLanguage,
                format = s.preferredSubtitleFormat,
                embed = enabled
            )
        }
    }

    fun updateEmbedMetadata(enabled: Boolean) {
        val s = settings.value
        viewModelScope.launch {
            downloadManager.preferencesManager.updateMetadataPreferences(
                embedMetadata = enabled,
                embedThumbnail = s.embedThumbnail,
                saveDescription = s.saveDescription
            )
        }
    }

    fun updateEmbedThumbnail(enabled: Boolean) {
        val s = settings.value
        viewModelScope.launch {
            downloadManager.preferencesManager.updateMetadataPreferences(
                embedMetadata = s.embedMetadata,
                embedThumbnail = enabled,
                saveDescription = s.saveDescription
            )
        }
    }

    fun updateSaveDescription(enabled: Boolean) {
        val s = settings.value
        viewModelScope.launch {
            downloadManager.preferencesManager.updateMetadataPreferences(
                embedMetadata = s.embedMetadata,
                embedThumbnail = s.embedThumbnail,
                saveDescription = enabled
            )
        }
    }

    fun updateCustomStorageFolder(treeUri: Uri?) {
        viewModelScope.launch {
            if (treeUri == null) {
                downloadManager.preferencesManager.updateCustomFolder(null, DownloadTask.DEFAULT_FOLDER_DISPLAY)
                _snackbarMessage.value = "Reset storage folder to ${DownloadTask.DEFAULT_FOLDER_DISPLAY}"
                return@launch
            }
            runCatching {
                application.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            val folderName = runCatching {
                DocumentFile.fromTreeUri(application, treeUri)?.name
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Selected Folder"

            downloadManager.preferencesManager.updateCustomFolder(
                treeUriString = treeUri.toString(),
                displayLabel = "$folderName/"
            )
            _snackbarMessage.value = "Download folder updated to $folderName/"
        }
    }

    private fun buildUniversalRequest(
        info: ExtractedMediaInfo,
        cfg: UniversalDownloadConfig,
        allowDuplicate: Boolean
    ): UniversalDownloadRequest {
        return UniversalDownloadRequest(
            url = info.webpageUrl.ifBlank { _urlInput.value.trim() },
            title = info.title,
            extractorName = info.extractorName,
            thumbnailUrl = info.thumbnailUrl,
            mode = cfg.mode,
            maxHeightPx = if (cfg.mode == DownloadMode.BEST_VIDEO_AUDIO || cfg.mode == DownloadMode.VIDEO_ONLY) cfg.maxHeightPx else null,
            selectedFormatId = if (cfg.mode == DownloadMode.CUSTOM) cfg.customFormatId else null,
            preferredContainer = cfg.preferredContainer,
            audioFormat = cfg.audioFormat,
            audioBitrateKbps = cfg.audioBitrateKbps,
            downloadSubtitles = cfg.downloadSubtitles,
            subtitleLanguage = cfg.subtitleLanguage,
            subtitleFormat = cfg.subtitleFormat,
            embedSubtitles = cfg.embedSubtitles,
            embedMetadata = cfg.embedMetadata,
            embedThumbnail = cfg.embedThumbnail,
            saveDescription = cfg.saveDescription,
            saveThumbnail = cfg.saveThumbnail,
            isLiveRecording = info.isLive,
            liveRecordDurationSec = if (info.isLive) cfg.liveRecordDurationSec else 0,
            trimStartSec = cfg.trimStartSec,
            trimEndSec = cfg.trimEndSec,
            videoCompressCrf = cfg.videoCompressCrf,
            allowDuplicateOverride = allowDuplicate
        )
    }

    private fun parseDefaultQualityHeight(label: String, availableHeights: List<Int>): Int? {
        if (label.equals("Best Available", ignoreCase = true) || availableHeights.isEmpty()) return null
        val target = Regex("(\\d{3,4})p").find(label)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        // Pick exact available height or closest lower available height
        return availableHeights.firstOrNull { it == target }
            ?: availableHeights.firstOrNull { it < target }
            ?: availableHeights.firstOrNull()
    }

    companion object {
        fun factory(application: Application): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val app = application as LoopCastApplication
                return DownloaderViewModel(application, app.container.downloadManager) as T
            }
        }
    }
}
