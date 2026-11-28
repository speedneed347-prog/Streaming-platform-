package com.example.feature.downloader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PauseCircle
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.downloader.model.DownloadStatus
import com.example.downloader.model.DownloadTask
import com.example.downloader.model.StorageInfo
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.FacebookBlue
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusErrorContainer
import com.example.ui.theme.StatusErrorRose
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.StatusWarningContainer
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
    analysisState: AnalysisUiState,
    allTasks: List<DownloadTask>,
    storageInfo: StorageInfo,
    snackbarMessage: String?,
    onUrlInputChange: (String) -> Unit,
    onPasteUrl: (String?) -> Unit,
    onAnalyzeClick: () -> Unit,
    onQuickDownloadClick: () -> Unit,
    onOpenAnalyzerScreen: () -> Unit,
    onOpenQualityScreen: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenActive: () -> Unit,
    onOpenCompleted: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onImportFromDevice: () -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit,
    onOpen: (DownloadTask) -> Unit,
    onShare: (DownloadTask) -> Unit,
    onUseInLoopStudio: (DownloadTask) -> Unit,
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
    val failedTasks = remember(allTasks) { allTasks.filter { it.status == DownloadStatus.FAILED } }

    Scaffold(
        containerColor = StudioBackground,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Video Downloader", fontWeight = FontWeight.Bold, color = TextPrimary)
                        Text(
                            text = "LoopCast Live Media Acquisition",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                },
                actions = {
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // URL Input + Paste + Analyze + Download Card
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
                                text = "Paste Authorized Media URL",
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
                                Text("Paste URL")
                            }
                        }

                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = onUrlInputChange,
                            placeholder = {
                                Text(
                                    "https://.../video.mp4, .webm, or authorized .m3u8",
                                    color = TextMuted
                                )
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("downloader_url_input")
                        )

                        Text(
                            text = "Supports direct MP4/WebM/MOV/MKV URLs, authorized unencrypted HLS (.m3u8), and user-owned cloud media links.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onAnalyzeClick,
                                enabled = analysisState !is AnalysisUiState.Analyzing,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("downloader_analyze_button")
                            ) {
                                if (analysisState is AnalysisUiState.Analyzing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = ElectricCyan
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Analyzing...")
                                } else {
                                    Icon(Icons.Filled.Search, contentDescription = "Analyze URL", modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Analyze")
                                }
                            }

                            Button(
                                onClick = onQuickDownloadClick,
                                enabled = analysisState !is AnalysisUiState.Analyzing,
                                colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("downloader_download_button")
                            ) {
                                Icon(Icons.Filled.Download, contentDescription = "Download video", modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Download")
                            }
                        }

                        // Inline analysis result preview / guidance
                        AnimatedVisibility(visible = analysisState !is AnalysisUiState.Idle && analysisState !is AnalysisUiState.Analyzing) {
                            when (analysisState) {
                                is AnalysisUiState.Ready -> {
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
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = analysisState.result.title,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = TextPrimary,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1
                                                )
                                                Text(
                                                    text = "${analysisState.result.providerName} • ${analysisState.result.formats.size} format(s) ready",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = ElectricCyan
                                                )
                                            }
                                            Button(
                                                onClick = onOpenQualityScreen,
                                                colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                                                modifier = Modifier.testTag("downloader_choose_quality_button")
                                            ) {
                                                Text("Select Quality")
                                            }
                                        }
                                    }
                                }
                                is AnalysisUiState.Unsupported -> {
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = StatusWarningContainer),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(
                                                text = "${analysisState.result.providerName}: Authorization Required",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = StatusWarningAmber,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = analysisState.result.reason,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = TextPrimary
                                            )
                                            Text(
                                                text = analysisState.result.guidance,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = TextSecondary
                                            )
                                            if (analysisState.result.providerName.equals("Facebook", ignoreCase = true)) {
                                                Button(
                                                    onClick = onOpenSettings,
                                                    colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                                                    modifier = Modifier.testTag("unsupported_configure_fb_token")
                                                ) {
                                                    Text("Configure Facebook Graph API Token")
                                                }
                                            } else {
                                                OutlinedButton(
                                                    onClick = onImportFromDevice,
                                                    modifier = Modifier.testTag("unsupported_import_device_video")
                                                ) {
                                                    Text("Import Exported Video from Device")
                                                }
                                            }
                                        }
                                    }
                                }
                                is AnalysisUiState.Error -> {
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

            // Dashboard Status Grid (Active, Queue, Completed, Paused, Failed)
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
                            title = "Paused",
                            count = pausedTasks.size,
                            icon = Icons.Filled.PauseCircle,
                            accent = StatusWarningAmber,
                            onClick = onOpenQueue,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tile_paused_downloads")
                        )
                        DashboardMetricTile(
                            title = "Failed",
                            count = failedTasks.size,
                            icon = Icons.Filled.ErrorOutline,
                            accent = StatusErrorRose,
                            onClick = onOpenHistory,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tile_failed_downloads")
                        )
                        DashboardMetricTile(
                            title = "Analyzer",
                            count = null,
                            subtitle = "Inspect URL",
                            icon = Icons.Filled.Search,
                            accent = ElectricCyan,
                            onClick = onOpenAnalyzerScreen,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tile_url_analyzer")
                        )
                    }
                }
            }

            // Active & Recent Downloads Feed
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
                                text = "No downloads yet",
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary
                            )
                            Text(
                                text = "Paste a direct MP4, WebM, or authorized HLS link above to analyze formats and save videos directly into Loop Studio.",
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
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )
        }
    }
}
