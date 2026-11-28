package com.example.feature.downloader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Queue
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.downloader.model.DownloadStatus
import com.example.downloader.model.DownloadTask
import com.example.downloader.model.EngineHealthStatus
import com.example.downloader.model.StorageInfo
import com.example.ui.theme.BroadcastCrimson
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.FacebookBlue
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusErrorContainer
import com.example.ui.theme.StatusErrorRose
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloaderHomeScreen(
    urlInput: String,
    analysisState: UniversalAnalysisUiState,
    engineHealth: EngineHealthStatus,
    allTasks: List<DownloadTask>,
    storageInfo: StorageInfo,
    snackbarMessage: String?,
    onUrlInputChange: (String) -> Unit,
    onPasteUrl: (String?) -> Unit,
    onAnalyzeClick: () -> Unit,
    onQuickDownloadClick: () -> Unit,
    onOpenAnalyzerScreen: () -> Unit,
    onOpenQualityScreen: () -> Unit,
    onOpenPlaylistBatch: () -> Unit,
    onOpenEngineManagement: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenActive: () -> Unit,
    onOpenCompleted: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit,
    onOpen: (DownloadTask) -> Unit,
    onShare: (DownloadTask) -> Unit,
    onUseInLoopStudio: (DownloadTask) -> Unit,
    onExtractMp3: (DownloadTask) -> Unit,
    onDelete: (String) -> Unit,
    onClearSnackbar: () -> Unit
) {
    val clipboardManager = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(snackbarMessage) {
        if (!snackbarMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(snackbarMessage)
            onClearSnackbar()
        }
    }

    val activeTasks = remember(allTasks) { allTasks.filter { it.status.isActiveTransfer } }
    val queuedTasks = remember(allTasks) { allTasks.filter { it.status == DownloadStatus.QUEUED } }
    val pausedTasks = remember(allTasks) { allTasks.filter { it.status == DownloadStatus.PAUSED } }
    val completedTasks = remember(allTasks) { allTasks.filter { it.status == DownloadStatus.COMPLETED } }

    Scaffold(
        containerColor = StudioBackground,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Universal Downloader", fontWeight = FontWeight.Bold, color = TextPrimary)
                        Text(
                            text = "yt-dlp + FFmpeg • Local Engine",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenEngineManagement,
                        modifier = Modifier.testTag("downloader_open_engine")
                    ) {
                        Icon(Icons.Filled.Build, contentDescription = "Engine Management", tint = TextPrimary)
                    }
                    IconButton(
                        onClick = onOpenHistory,
                        modifier = Modifier.testTag("downloader_open_history")
                    ) {
                        Icon(Icons.Filled.History, contentDescription = "Download History", tint = TextPrimary)
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("downloader_open_settings")
                    ) {
                        Icon(Icons.Filled.Settings, contentDescription = "Downloader Settings", tint = TextPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = StudioSurface)
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Compact Engine Health Strip (yt-dlp + FFmpeg + 127.0.0.1)
            item {
                Card(
                    onClick = onOpenEngineManagement,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("downloader_engine_banner"),
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(
                        1.dp,
                        if (engineHealth.healthy) StatusConnectedGreen.copy(alpha = 0.5f) else StudioOutline
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(if (engineHealth.healthy) StatusConnectedGreen else StatusWarningAmber)
                            )
                            Column {
                                val ffShort = when {
                                    engineHealth.ffmpegInstalled -> "Ready"
                                    engineHealth.initPhase == com.example.downloader.model.EngineInitPhase.INITIALIZING.name -> "Initializing"
                                    else -> "Unavailable"
                                }
                                Text(
                                    text = "yt-dlp ${engineHealth.ytDlpVersion} • FFmpeg $ffShort",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (engineHealth.localServerRunning) {
                                        val tail = if (engineHealth.extractorCount > 0) {
                                            "${engineHealth.extractorCount} extractors"
                                        } else {
                                            engineHealth.initStatusDetail.ifBlank { "Tap to inspect diagnostics" }
                                        }
                                        "Local API ${engineHealth.localServerAddress} • $tail"
                                    } else {
                                        "Starting local loopback server..."
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (engineHealth.updateAvailable) {
                            StatusPill("UPDATE", FacebookBlue, TextPrimary)
                        } else {
                            Text("Manage", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
                        }
                    }
                }
            }

            // Universal URL Input + Paste + Analyze + Download Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(1.dp, StudioOutline),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Paste Any Video or Playlist URL",
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            OutlinedButton(
                                onClick = { onPasteUrl(clipboardManager.getText()?.text) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("downloader_paste_button")
                            ) {
                                Icon(Icons.Filled.ContentPaste, contentDescription = "Paste URL", modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Paste")
                            }
                        }

                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = onUrlInputChange,
                            placeholder = {
                                Text(
                                    "YouTube, Facebook, Instagram, TikTok, X, Reddit, Vimeo, Twitch...",
                                    color = TextMuted
                                )
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("downloader_url_input")
                        )

                        Text(
                            text = "Powered by yt-dlp's full extractor ecosystem: social videos, playlists, live streams, audio extraction (MP3/FLAC/M4A), subtitles, and direct links.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onAnalyzeClick,
                                enabled = analysisState !is UniversalAnalysisUiState.Analyzing,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("downloader_analyze_button")
                            ) {
                                if (analysisState is UniversalAnalysisUiState.Analyzing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = ElectricCyan
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Extracting...")
                                } else {
                                    Icon(Icons.Filled.Search, contentDescription = "Analyze URL", modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Analyze")
                                }
                            }

                            Button(
                                onClick = onQuickDownloadClick,
                                enabled = analysisState !is UniversalAnalysisUiState.Analyzing,
                                colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("downloader_download_button")
                            ) {
                                Icon(Icons.Filled.Download, contentDescription = "Download media", modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Download")
                            }
                        }

                        AnimatedVisibility(visible = analysisState !is UniversalAnalysisUiState.Idle && analysisState !is UniversalAnalysisUiState.Analyzing) {
                            when (analysisState) {
                                is UniversalAnalysisUiState.Ready -> {
                                    val info = analysisState.info
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                                        border = BorderStroke(1.dp, FacebookBlue),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(
                                                    text = info.title,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = TextPrimary,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                    Text(
                                                        text = "${info.extractorName} • ${if (info.isPlaylist) "${info.playlistCount} items" else "${info.formats.size} formats"}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = ElectricCyan
                                                    )
                                                    if (info.isLive) {
                                                        StatusPill("LIVE", BroadcastCrimson, TextPrimary)
                                                    }
                                                }
                                            }
                                            Button(
                                                onClick = {
                                                    if (info.isPlaylist && info.playlistEntries.isNotEmpty()) {
                                                        onOpenPlaylistBatch()
                                                    } else {
                                                        onOpenQualityScreen()
                                                    }
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                                                modifier = Modifier.testTag("downloader_choose_quality_button")
                                            ) {
                                                Text(if (info.isPlaylist) "Select Items" else "Formats")
                                            }
                                        }
                                    }
                                }
                                is UniversalAnalysisUiState.Error -> {
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = StatusErrorContainer),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Filled.ErrorOutline, contentDescription = "Error", tint = StatusErrorRose)
                                            Text(
                                                text = analysisState.message,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = StatusErrorRose
                                            )
                                        }
                                    }
                                }
                                else -> Unit
                            }
                        }
                    }
                }
            }

            // Storage Overview Card
            item {
                StorageOverviewCard(storageInfo = storageInfo)
            }

            // 6-Tile Dashboard Grid
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        DashboardMetricTile(
                            title = "Active",
                            count = activeTasks.size,
                            icon = Icons.Filled.Speed,
                            accent = ElectricCyan,
                            onClick = onOpenActive,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tile_active_downloads")
                        )
                        DashboardMetricTile(
                            title = "Queue",
                            count = queuedTasks.size + pausedTasks.size,
                            icon = Icons.Filled.Queue,
                            accent = FacebookBlue,
                            onClick = onOpenQueue,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tile_download_queue")
                        )
                        DashboardMetricTile(
                            title = "Completed",
                            count = completedTasks.size,
                            icon = Icons.Filled.CheckCircle,
                            accent = StatusConnectedGreen,
                            onClick = onOpenCompleted,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tile_completed_downloads")
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        DashboardMetricTile(
                            title = "Playlist & Batch",
                            count = null,
                            subtitle = "Multi-URL",
                            icon = Icons.Filled.PlaylistPlay,
                            accent = FacebookBlue,
                            onClick = onOpenPlaylistBatch,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tile_playlist_batch")
                        )
                        DashboardMetricTile(
                            title = "URL Inspector",
                            count = null,
                            subtitle = "Deep Probe",
                            icon = Icons.Filled.Search,
                            accent = ElectricCyan,
                            onClick = onOpenAnalyzerScreen,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tile_url_analyzer")
                        )
                        DashboardMetricTile(
                            title = "Engine",
                            count = null,
                            subtitle = if (engineHealth.updateAvailable) "Update" else "yt-dlp",
                            icon = Icons.Filled.Build,
                            accent = if (engineHealth.healthy) StatusConnectedGreen else StatusWarningAmber,
                            onClick = onOpenEngineManagement,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tile_engine_management")
                        )
                    }
                }
            }

            // Recent Downloads Feed
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (activeTasks.isNotEmpty()) "Active & Recent Transfers" else "Recent Downloads",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (allTasks.isNotEmpty()) {
                        OutlinedButton(
                            onClick = onOpenHistory,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Text("View All")
                        }
                    }
                }
            }

            if (allTasks.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = StudioSurface),
                        border = BorderStroke(1.dp, StudioOutline),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Download,
                                contentDescription = "No downloads yet",
                                tint = TextMuted,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = "Ready for Universal Downloads",
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary
                            )
                            Text(
                                text = "Paste any yt-dlp supported website, social media link, playlist, live stream, or direct media URL above to inspect real formats, extract audio, download subtitles, and send videos to Loop Studio.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                    }
                }
            } else {
                items(allTasks.take(10), key = { it.id }) { task ->
                    DownloadTaskCard(
                        task = task,
                        onPause = onPause,
                        onResume = onResume,
                        onCancel = onCancel,
                        onRetry = onRetry,
                        onOpen = onOpen,
                        onShare = onShare,
                        onUseInLoopStudio = onUseInLoopStudio,
                        onExtractMp3 = onExtractMp3,
                        onDelete = onDelete
                    )
                }
            }
        }
    }
}

@Composable
private fun DashboardMetricTile(
    title: String,
    count: Int?,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null
) {
    Card(
        onClick = onClick,
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, StudioOutline),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(20.dp))
            if (count != null) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.headlineSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )
            } else if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                maxLines = 1
            )
        }
    }
}
