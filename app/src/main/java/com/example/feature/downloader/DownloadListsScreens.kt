package com.example.feature.downloader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Queue
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.downloader.model.DownloadStatus
import com.example.downloader.model.DownloadTask
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun DownloadQueueScreen(
    allTasks: List<DownloadTask>,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit,
    onOpen: (DownloadTask) -> Unit,
    onShare: (DownloadTask) -> Unit,
    onUseInLoopStudio: (DownloadTask) -> Unit,
    onDelete: (String) -> Unit,
    onBack: () -> Unit
) {
    val queueItems = allTasks.filter {
        it.status == DownloadStatus.QUEUED ||
            it.status == DownloadStatus.PAUSED ||
            it.status.isActiveTransfer
    }
    DownloadTaskListTemplate(
        title = "Download Queue (${queueItems.size})",
        tasks = queueItems,
        emptyIcon = Icons.Filled.Queue,
        emptyTitle = "Download queue is empty",
        emptySubtitle = "Queued, active, and paused downloads will appear here with real pause, resume, and cancel controls.",
        backTag = "queue_back",
        onPause = onPause,
        onResume = onResume,
        onCancel = onCancel,
        onRetry = onRetry,
        onOpen = onOpen,
        onShare = onShare,
        onUseInLoopStudio = onUseInLoopStudio,
        onDelete = onDelete,
        onBack = onBack
    )
}

@Composable
fun ActiveDownloadsScreen(
    allTasks: List<DownloadTask>,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit,
    onOpen: (DownloadTask) -> Unit,
    onShare: (DownloadTask) -> Unit,
    onUseInLoopStudio: (DownloadTask) -> Unit,
    onDelete: (String) -> Unit,
    onBack: () -> Unit
) {
    val activeItems = allTasks.filter { it.status.isActiveTransfer }
    DownloadTaskListTemplate(
        title = "Active Downloads (${activeItems.size})",
        tasks = activeItems,
        emptyIcon = Icons.Filled.Speed,
        emptyTitle = "No active transfers",
        emptySubtitle = "Active transfers show live speed, progress percentage, downloaded bytes, and remaining ETA.",
        backTag = "active_back",
        onPause = onPause,
        onResume = onResume,
        onCancel = onCancel,
        onRetry = onRetry,
        onOpen = onOpen,
        onShare = onShare,
        onUseInLoopStudio = onUseInLoopStudio,
        onDelete = onDelete,
        onBack = onBack
    )
}

@Composable
fun CompletedDownloadsScreen(
    allTasks: List<DownloadTask>,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit,
    onOpen: (DownloadTask) -> Unit,
    onShare: (DownloadTask) -> Unit,
    onUseInLoopStudio: (DownloadTask) -> Unit,
    onExtractMp3: (DownloadTask) -> Unit,
    onDelete: (String) -> Unit,
    onBack: () -> Unit
) {
    val completedItems = allTasks.filter { it.status == DownloadStatus.COMPLETED }
    DownloadTaskListTemplate(
        title = "Completed Downloads (${completedItems.size})",
        tasks = completedItems,
        emptyIcon = Icons.Filled.CheckCircle,
        emptyTitle = "No completed downloads yet",
        emptySubtitle = "Completed and verified downloads are saved to storage and videos can be sent straight to Loop Studio or converted to MP3 via FFmpeg.",
        backTag = "completed_back",
        onPause = onPause,
        onResume = onResume,
        onCancel = onCancel,
        onRetry = onRetry,
        onOpen = onOpen,
        onShare = onShare,
        onUseInLoopStudio = onUseInLoopStudio,
        onExtractMp3 = onExtractMp3,
        onDelete = onDelete,
        onBack = onBack
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadTaskListTemplate(
    title: String,
    tasks: List<DownloadTask>,
    emptyIcon: ImageVector,
    emptyTitle: String,
    emptySubtitle: String,
    backTag: String,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit,
    onOpen: (DownloadTask) -> Unit,
    onShare: (DownloadTask) -> Unit,
    onUseInLoopStudio: (DownloadTask) -> Unit,
    onExtractMp3: ((DownloadTask) -> Unit)? = null,
    onDelete: (String) -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        containerColor = StudioBackground,
        topBar = {
            TopAppBar(
                title = { Text(title, fontWeight = FontWeight.Bold, color = TextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag(backTag)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = StudioSurface)
            )
        }
    ) { innerPadding ->
        if (tasks.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(emptyIcon, contentDescription = emptyTitle, tint = TextMuted, modifier = Modifier.size(44.dp))
                Text(emptyTitle, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                Text(emptySubtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(tasks, key = { it.id }) { task ->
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
