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
import com.example.downloader.engine.EnqueueDownloadResult
import com.example.downloader.model.DownloadStatus
import com.example.downloader.model.DownloadTask
import com.example.downloader.model.DownloaderSettings
import com.example.downloader.model.HistoryFilter
import com.example.downloader.model.MediaFormatOption
import com.example.downloader.model.StorageInfo
import com.example.downloader.model.UrlAnalysisResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed class AnalysisUiState {
    data object Idle : AnalysisUiState()
    data class Analyzing(val url: String) : AnalysisUiState()
    data class Ready(val result: UrlAnalysisResult.Success) : AnalysisUiState()
    data class Unsupported(val result: UrlAnalysisResult.Unsupported) : AnalysisUiState()
    data class Error(val message: String) : AnalysisUiState()
}

data class PendingDuplicatePrompt(
    val analysis: UrlAnalysisResult.Success,
    val format: MediaFormatOption,
    val message: String
)

data class PendingMobileDataPrompt(
    val analysis: UrlAnalysisResult.Success,
    val format: MediaFormatOption,
    val allowDuplicateOverride: Boolean
)

class DownloaderViewModel(
    private val application: Application,
    private val downloadManager: DownloadManager
) : ViewModel() {

    private val _urlInput = MutableStateFlow("")
    val urlInput: StateFlow<String> = _urlInput.asStateFlow()

    private val _analysisState = MutableStateFlow<AnalysisUiState>(AnalysisUiState.Idle)
    val analysisState: StateFlow<AnalysisUiState> = _analysisState.asStateFlow()

    private val _selectedFormatId = MutableStateFlow<String?>(null)
    val selectedFormatId: StateFlow<String?> = _selectedFormatId.asStateFlow()

    private val _historyFilter = MutableStateFlow(HistoryFilter.ALL)
    val historyFilter: StateFlow<HistoryFilter> = _historyFilter.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _pendingDuplicate = MutableStateFlow<PendingDuplicatePrompt?>(null)
    val pendingDuplicate: StateFlow<PendingDuplicatePrompt?> = _pendingDuplicate.asStateFlow()

    private val _pendingMobileData = MutableStateFlow<PendingMobileDataPrompt?>(null)
    val pendingMobileData: StateFlow<PendingMobileDataPrompt?> = _pendingMobileData.asStateFlow()

    val settings: StateFlow<DownloaderSettings> = downloadManager.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DownloaderSettings())

    // Merge Room task rows with live high-frequency transfer metrics for smooth real-time progress
    val allTasks: StateFlow<List<DownloadTask>> = combine(
        downloadManager.allTasks,
        downloadManager.liveMetrics
    ) { tasks, metrics ->
        tasks.map { task ->
            val live = metrics[task.id]
            if (live != null && task.status.isActiveTransfer) {
                task.copy(
                    downloadedBytes = live.downloadedBytes,
                    totalBytes = if (live.totalBytes > 0L) live.totalBytes else task.totalBytes,
                    speedBytesPerSec = live.speedBytesPerSec,
                    etaSeconds = live.etaSeconds,
                    supportsRangeResume = live.supportsRangeResume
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

    fun analyzeCurrentUrl(onSuccessNavigate: (() -> Unit)? = null) {
        val target = _urlInput.value.trim()
        if (target.isEmpty()) {
            _analysisState.value = AnalysisUiState.Error("Paste or enter a valid HTTP/HTTPS media URL first.")
            return
        }
        viewModelScope.launch {
            _analysisState.value = AnalysisUiState.Analyzing(target)
            when (val result = downloadManager.analyzeUrl(target)) {
                is UrlAnalysisResult.Success -> {
                    _analysisState.value = AnalysisUiState.Ready(result)
                    val preferred = pickPreferredFormat(result.formats, settings.value.defaultQualityLabel)
                    _selectedFormatId.value = preferred?.id
                    onSuccessNavigate?.invoke()
                }
                is UrlAnalysisResult.Unsupported -> {
                    _analysisState.value = AnalysisUiState.Unsupported(result)
                }
                is UrlAnalysisResult.Error -> {
                    _analysisState.value = AnalysisUiState.Error(result.reason)
                }
            }
        }
    }

    /**
     * Quick Download action from the Downloader Dashboard:
     * Analyzes the URL and starts the preferred available format immediately (or routes to Quality Selection if multiple exist).
     */
    fun quickAnalyzeAndDownload(
        onMultipleFormatsNavigate: () -> Unit,
        onStartedNavigate: () -> Unit
    ) {
        val target = _urlInput.value.trim()
        if (target.isEmpty()) {
            _snackbarMessage.value = "Enter or paste a valid media URL first."
            return
        }
        viewModelScope.launch {
            _analysisState.value = AnalysisUiState.Analyzing(target)
            when (val result = downloadManager.analyzeUrl(target)) {
                is UrlAnalysisResult.Success -> {
                    _analysisState.value = AnalysisUiState.Ready(result)
                    val preferred = pickPreferredFormat(result.formats, settings.value.defaultQualityLabel)
                    _selectedFormatId.value = preferred?.id
                    if (result.formats.size > 1) {
                        onMultipleFormatsNavigate()
                    } else if (preferred != null) {
                        requestStartDownload(result, preferred, allowDuplicateOverride = false, onStarted = onStartedNavigate)
                    }
                }
                is UrlAnalysisResult.Unsupported -> {
                    _analysisState.value = AnalysisUiState.Unsupported(result)
                    _snackbarMessage.value = result.reason
                }
                is UrlAnalysisResult.Error -> {
                    _analysisState.value = AnalysisUiState.Error(result.reason)
                    _snackbarMessage.value = result.reason
                }
            }
        }
    }

    fun selectFormat(formatId: String) {
        _selectedFormatId.value = formatId
    }

    fun startSelectedDownload(onStarted: () -> Unit = {}) {
        val ready = _analysisState.value as? AnalysisUiState.Ready ?: return
        val format = ready.result.formats.firstOrNull { it.id == _selectedFormatId.value }
            ?: ready.result.formats.firstOrNull()
            ?: return
        requestStartDownload(ready.result, format, allowDuplicateOverride = false, onStarted = onStarted)
    }

    private fun requestStartDownload(
        analysis: UrlAnalysisResult.Success,
        format: MediaFormatOption,
        allowDuplicateOverride: Boolean,
        onStarted: () -> Unit = {}
    ) {
        val currentSettings = settings.value
        if (currentSettings.mobileDataWarning && !currentSettings.wifiOnly && downloadManager.isOnMeteredNetwork()) {
            _pendingMobileData.value = PendingMobileDataPrompt(
                analysis = analysis,
                format = format,
                allowDuplicateOverride = allowDuplicateOverride
            )
            return
        }
        enqueueNow(analysis, format, allowDuplicateOverride, onStarted)
    }

    fun confirmMobileDataDownload(onStarted: () -> Unit = {}) {
        val pending = _pendingMobileData.value ?: return
        _pendingMobileData.value = null
        enqueueNow(pending.analysis, pending.format, pending.allowDuplicateOverride, onStarted)
    }

    fun dismissMobileDataPrompt() {
        _pendingMobileData.value = null
    }

    fun confirmDuplicateDownload(onStarted: () -> Unit = {}) {
        val pending = _pendingDuplicate.value ?: return
        _pendingDuplicate.value = null
        enqueueNow(pending.analysis, pending.format, allowDuplicateOverride = true, onStarted = onStarted)
    }

    fun dismissDuplicatePrompt() {
        _pendingDuplicate.value = null
    }

    private fun enqueueNow(
        analysis: UrlAnalysisResult.Success,
        format: MediaFormatOption,
        allowDuplicateOverride: Boolean,
        onStarted: () -> Unit
    ) {
        viewModelScope.launch {
            when (val res = downloadManager.enqueueDownload(analysis, format, allowDuplicateOverride)) {
                is EnqueueDownloadResult.Enqueued -> {
                    _snackbarMessage.value = "Queued '${res.task.fileName}' for download."
                    onStarted()
                }
                is EnqueueDownloadResult.DuplicateDetected -> {
                    _pendingDuplicate.value = PendingDuplicatePrompt(analysis, format, res.message)
                }
                is EnqueueDownloadResult.InsufficientStorage -> {
                    _snackbarMessage.value = res.message
                }
                is EnqueueDownloadResult.Rejected -> {
                    _snackbarMessage.value = res.message
                }
            }
        }
    }

    fun pauseDownload(taskId: String) {
        viewModelScope.launch { downloadManager.pauseDownload(taskId) }
    }

    fun resumeDownload(taskId: String) {
        viewModelScope.launch { downloadManager.resumeDownload(taskId) }
    }

    fun cancelDownload(taskId: String) {
        viewModelScope.launch { downloadManager.cancelDownload(taskId) }
    }

    fun retryDownload(taskId: String) {
        viewModelScope.launch { downloadManager.retryDownload(taskId) }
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
            _snackbarMessage.value = "No external video player found or file is no longer accessible."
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
                _snackbarMessage.value = "Downloaded file could not be imported into Media Library."
            }
        }
    }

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

    // Settings updates (persisted via DataStore)
    fun updateMaxConcurrent(value: Int) {
        viewModelScope.launch { downloadManager.preferencesManager.updateMaxConcurrent(value) }
    }

    fun updateDefaultQuality(label: String) {
        viewModelScope.launch { downloadManager.preferencesManager.updateDefaultQuality(label) }
    }

    fun updateWifiOnly(enabled: Boolean) {
        viewModelScope.launch { downloadManager.preferencesManager.updateWifiOnly(enabled) }
    }

    fun updateMobileDataWarning(enabled: Boolean) {
        viewModelScope.launch { downloadManager.preferencesManager.updateMobileDataWarning(enabled) }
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

    fun saveFacebookGraphToken(rawToken: String?) {
        viewModelScope.launch {
            downloadManager.preferencesManager.saveFacebookGraphToken(rawToken)
            _snackbarMessage.value = if (rawToken.isNullOrBlank()) {
                "Facebook Graph API token cleared."
            } else {
                "Facebook Graph API token saved (encrypted with Android Keystore)."
            }
        }
    }

    fun saveCustomBearerToken(rawToken: String?) {
        viewModelScope.launch {
            downloadManager.preferencesManager.saveCustomBearerToken(rawToken)
            _snackbarMessage.value = if (rawToken.isNullOrBlank()) {
                "Custom Bearer token cleared."
            } else {
                "Custom HTTPS Bearer token saved (encrypted with Android Keystore)."
            }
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

    private fun pickPreferredFormat(formats: List<MediaFormatOption>, preferredLabel: String): MediaFormatOption? {
        if (formats.isEmpty()) return null
        if (preferredLabel == "Best Available") return formats.first()
        val exact = formats.firstOrNull {
            it.qualityTier.displayLabel.equals(preferredLabel, ignoreCase = true) ||
                it.resolutionLabel.contains(preferredLabel, ignoreCase = true)
        }
        return exact ?: formats.first()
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
