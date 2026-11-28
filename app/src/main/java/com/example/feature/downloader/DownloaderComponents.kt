package com.example.feature.downloader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.downloader.model.CompatibilityStatus
import com.example.downloader.model.DownloadStatus
import com.example.downloader.model.DownloadTask
import com.example.downloader.model.MediaFormatOption
import com.example.downloader.model.StorageInfo
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.FacebookBlue
import com.example.ui.theme.FacebookBlueSoft
import com.example.ui.theme.StatusConnectedContainer
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusErrorContainer
import com.example.ui.theme.StatusErrorRose
import com.example.ui.theme.StatusOfflineSlate
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.StatusWarningContainer
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatFileSize(bytes: Long): String {
    if (bytes < 0L) return "Unknown size"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
        bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
        else -> "$bytes B"
    }
}

fun formatTransferSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "--"
    return "${formatFileSize(bytesPerSec)}/s"
}

fun formatEta(seconds: Long): String {
    if (seconds < 0L) return "--"
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return when {
        h > 0 -> "${h}h ${m}m"
        m > 0 -> "${m}m ${s}s"
        else -> "${s}s"
    }
}

fun formatDateTime(timestampMs: Long): String {
    val formatter = SimpleDateFormat("MMM dd, yyyy • HH:mm", Locale.US)
    return formatter.format(Date(timestampMs))
}

@Composable
fun DownloadStatusBadge(status: DownloadStatus) {
    val (bg, fg, label) = when (status) {
        DownloadStatus.DOWNLOADING -> Triple(FacebookBlueSoft, ElectricCyan, "DOWNLOADING")
        DownloadStatus.MERGING -> Triple(FacebookBlueSoft, FacebookBlue, "MERGING")
        DownloadStatus.ANALYZING -> Triple(FacebookBlueSoft, ElectricCyan, "ANALYZING")
        DownloadStatus.QUEUED -> Triple(StudioSurfaceElevated, TextSecondary, "QUEUED")
        DownloadStatus.PAUSED -> Triple(StatusWarningContainer, StatusWarningAmber, "PAUSED")
        DownloadStatus.COMPLETED -> Triple(StatusConnectedContainer, StatusConnectedGreen, "COMPLETED")
        DownloadStatus.FAILED -> Triple(StatusErrorContainer, StatusErrorRose, "FAILED")
        DownloadStatus.CANCELLED -> Triple(StudioSurfaceElevated, StatusOfflineSlate, "CANCELLED")
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = label,
            color = fg,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
fun StorageOverviewCard(
    storageInfo: StorageInfo,
    modifier: Modifier = Modifier
) {
    val usedFraction = if (storageInfo.totalBytes > 0L) {
        ((storageInfo.totalBytes - storageInfo.availableBytes).toFloat() / storageInfo.totalBytes.toFloat())
            .coerceIn(0f, 1f)
    } else 0f

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, StudioOutline),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Folder, contentDescription = "Storage Folder", tint = FacebookBlue)
                    Column {
                        Text(
                            text = "Download Storage",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = storageInfo.folderDisplay,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = formatFileSize(storageInfo.totalDownloadedBytes),
                        style = MaterialTheme.typography.titleSmall,
                        color = ElectricCyan,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Downloaded",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )
                }
            }

            LinearProgressIndicator(
                progress = { usedFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = if (usedFraction > 0.9f) StatusErrorRose else FacebookBlue,
                trackColor = StudioSurfaceElevated
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Available: ${formatFileSize(storageInfo.availableBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (storageInfo.availableBytes < 500L * 1024 * 1024) StatusWarningAmber else TextSecondary
                )
                if (storageInfo.totalBytes > 0L) {
                    Text(
                        text = "Total: ${formatFileSize(storageInfo.totalBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadTaskCard(
    task: DownloadTask,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit,
    onOpen: (DownloadTask) -> Unit,
    onShare: (DownloadTask) -> Unit,
    onUseInLoopStudio: (DownloadTask) -> Unit,
    onDelete: (String) -> Unit,
    onExtractMp3: ((DownloadTask) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isAudioTask = task.mimeType.startsWith("audio/", ignoreCase = true)
    Card(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
            .testTag("download_task_card_${task.id}"),
        colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
        border = BorderStroke(
            1.dp,
            when (task.status) {
                DownloadStatus.DOWNLOADING, DownloadStatus.MERGING -> FacebookBlue.copy(alpha = 0.65f)
                DownloadStatus.COMPLETED -> StatusConnectedGreen.copy(alpha = 0.4f)
                DownloadStatus.FAILED -> StatusErrorRose.copy(alpha = 0.5f)
                else -> StudioOutline
            }
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Thumbnail (remote URL or local extracted file) or icon badge
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(StudioSurfaceElevated),
                    contentAlignment = Alignment.Center
                ) {
                    val thumbModel: Any? = when {
                        task.thumbnailPath.isNullOrBlank() -> null
                        task.thumbnailPath.startsWith("http://", true) || task.thumbnailPath.startsWith("https://", true) -> task.thumbnailPath
                        else -> File(task.thumbnailPath).takeIf { it.exists() }
                    }
                    if (thumbModel != null) {
                        AsyncImage(
                            model = thumbModel,
                            contentDescription = "Thumbnail for ${task.title}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(56.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.VideoFile,
                            contentDescription = if (isAudioTask) "Audio file" else "Video file",
                            tint = if (isAudioTask) ElectricCyan else FacebookBlue,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = task.fileName,
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${task.providerName} • ${task.resolutionLabel} • ${task.containerFormat}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DownloadStatusBadge(task.status)
                        if (isAudioTask) {
                            StatusPill("AUDIO", FacebookBlueSoft, ElectricCyan)
                        }
                        if (task.completedAtMs != null) {
                            Text(
                                text = formatDateTime(task.completedAtMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted
                            )
                        }
                    }
                }
            }

            // Progress bar and live telemetry
            if (task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.MERGING || task.status == DownloadStatus.PAUSED || task.status == DownloadStatus.QUEUED) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (task.status == DownloadStatus.MERGING || (task.status == DownloadStatus.DOWNLOADING && task.totalBytes <= 0L)) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = FacebookBlue,
                            trackColor = StudioSurfaceElevated
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { task.progressFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = if (task.status == DownloadStatus.PAUSED) StatusWarningAmber else FacebookBlue,
                            trackColor = StudioSurfaceElevated
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val sizeText = if (task.totalBytes > 0L) {
                            "${formatFileSize(task.downloadedBytes)} / ${formatFileSize(task.totalBytes)} (${task.progressPercent}%)"
                        } else {
                            formatFileSize(task.downloadedBytes)
                        }
                        Text(
                            text = sizeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                        val metricsText = when (task.status) {
                            DownloadStatus.DOWNLOADING -> "${formatTransferSpeed(task.speedBytesPerSec)} • ETA ${formatEta(task.etaSeconds)}"
                            DownloadStatus.MERGING -> "FFmpeg merging..."
                            DownloadStatus.PAUSED -> if (task.supportsRangeResume) "Resumable" else "Restarts from 0%"
                            else -> "Waiting in queue"
                        }
                        Text(
                            text = metricsText,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (task.status == DownloadStatus.DOWNLOADING) ElectricCyan else TextMuted
                        )
                    }
                }
            } else if (task.status == DownloadStatus.COMPLETED) {
                Text(
                    text = "${formatFileSize(task.downloadedBytes)} • Saved to ${task.storageLocationDisplay}",
                    style = MaterialTheme.typography.bodySmall,
                    color = StatusConnectedGreen,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            AnimatedVisibility(visible = !task.rangeResumeNotice.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(StatusWarningContainer.copy(alpha = 0.6f))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Outlined.Info, contentDescription = "Notice", tint = StatusWarningAmber, modifier = Modifier.size(16.dp))
                    Text(
                        text = task.rangeResumeNotice.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusWarningAmber
                    )
                }
            }

            AnimatedVisibility(visible = !task.errorMessage.isNullOrBlank() && task.status == DownloadStatus.FAILED) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(StatusErrorContainer)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Filled.ErrorOutline, contentDescription = "Error", tint = StatusErrorRose, modifier = Modifier.size(16.dp))
                    Text(
                        text = task.errorMessage.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusErrorRose
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                when (task.status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED, DownloadStatus.ANALYZING -> {
                        OutlinedButton(
                            onClick = { onPause(task.id) },
                            modifier = Modifier.testTag("pause_download_${task.id}")
                        ) {
                            Icon(Icons.Filled.Pause, contentDescription = "Pause download", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Pause")
                        }
                        OutlinedButton(
                            onClick = { onCancel(task.id) },
                            modifier = Modifier.testTag("cancel_download_${task.id}")
                        ) {
                            Icon(Icons.Filled.Cancel, contentDescription = "Cancel download", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Cancel")
                        }
                    }
                    DownloadStatus.PAUSED -> {
                        Button(
                            onClick = { onResume(task.id) },
                            colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                            modifier = Modifier.testTag("resume_download_${task.id}")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = "Resume download", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Resume")
                        }
                        OutlinedButton(
                            onClick = { onCancel(task.id) },
                            modifier = Modifier.testTag("cancel_download_${task.id}")
                        ) {
                            Icon(Icons.Filled.Cancel, contentDescription = "Cancel download", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Cancel")
                        }
                    }
                    DownloadStatus.FAILED, DownloadStatus.CANCELLED -> {
                        Button(
                            onClick = { onRetry(task.id) },
                            colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                            modifier = Modifier.testTag("retry_download_${task.id}")
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Retry download", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Retry")
                        }
                        IconButton(
                            onClick = { onDelete(task.id) },
                            modifier = Modifier.testTag("delete_download_${task.id}")
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete download record", tint = StatusErrorRose)
                        }
                    }
                    DownloadStatus.COMPLETED -> {
                        if (!isAudioTask) {
                            Button(
                                onClick = { onUseInLoopStudio(task) },
                                colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                                modifier = Modifier.testTag("use_in_studio_${task.id}")
                            ) {
                                Icon(Icons.Filled.Cast, contentDescription = "Use in Loop Studio", modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Loop Studio")
                            }
                            if (onExtractMp3 != null) {
                                OutlinedButton(
                                    onClick = { onExtractMp3(task) },
                                    modifier = Modifier.testTag("extract_mp3_${task.id}")
                                ) {
                                    Text("Extract MP3")
                                }
                            }
                        }
                        OutlinedButton(
                            onClick = { onOpen(task) },
                            modifier = Modifier.testTag("open_download_${task.id}")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = "Open downloaded media", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Open")
                        }
                        IconButton(
                            onClick = { onShare(task) },
                            modifier = Modifier.testTag("share_download_${task.id}")
                        ) {
                            Icon(Icons.Filled.Share, contentDescription = "Share downloaded media", tint = TextPrimary)
                        }
                        IconButton(
                            onClick = { onDelete(task.id) },
                            modifier = Modifier.testTag("delete_download_${task.id}")
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete download", tint = StatusErrorRose)
                        }
                    }
                    DownloadStatus.MERGING -> {
                        Text(
                            text = "FFmpeg merging / converting media tracks...",
                            style = MaterialTheme.typography.labelMedium,
                            color = ElectricCyan
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FormatOptionCard(
    option: MediaFormatOption,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .testTag("format_option_${option.qualityTier.name}"),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) FacebookBlueSoft else StudioSurfaceVariant
        ),
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) FacebookBlue else StudioOutline
        ),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (selected) ElectricCyan else StudioOutline)
                    )
                    Text(
                        text = option.resolutionLabel,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = if (option.estimatedSizeBytes > 0L) formatFileSize(option.estimatedSizeBytes) else "Size unknown",
                    style = MaterialTheme.typography.titleSmall,
                    color = ElectricCyan,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "${option.containerFormat} • ${option.videoCodec}" + if (option.fps > 0) " • ${option.fps} FPS" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    modifier = Modifier.weight(1f)
                )
                val estSec = option.estimatedDownloadSeconds()
                if (estSec != null) {
                    Text(
                        text = "~${formatEta(estSec)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val audioLabel = when {
                    option.isSeparateAudioStream -> "Audio: Separate (Auto-Mux)"
                    option.hasAudio -> "Audio: ${option.audioCodec}"
                    else -> "Video Only"
                }
                StatusPill(
                    label = audioLabel,
                    containerColor = StudioSurfaceElevated,
                    textColor = TextSecondary
                )
                StatusPill(
                    label = option.compatibilityStatus.label,
                    containerColor = when (option.compatibilityStatus) {
                        CompatibilityStatus.COMPATIBLE -> StatusConnectedContainer
                        CompatibilityStatus.NEEDS_MUXING -> FacebookBlueSoft
                        CompatibilityStatus.LIMITED -> StatusWarningContainer
                    },
                    textColor = when (option.compatibilityStatus) {
                        CompatibilityStatus.COMPATIBLE -> StatusConnectedGreen
                        CompatibilityStatus.NEEDS_MUXING -> ElectricCyan
                        CompatibilityStatus.LIMITED -> StatusWarningAmber
                    }
                )
                if (option.supportsRangeResume) {
                    StatusPill(
                        label = "Resumable",
                        containerColor = StatusConnectedContainer,
                        textColor = StatusConnectedGreen
                    )
                }
            }
        }
    }
}

@Composable
fun StatusPill(
    label: String,
    containerColor: Color,
    textColor: Color
) {
    Surface(color = containerColor, shape = RoundedCornerShape(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
fun DownloaderDialogs(
    pendingDuplicate: PendingDuplicatePrompt?,
    pendingMobileData: PendingMobileDataPrompt?,
    onConfirmDuplicate: () -> Unit,
    onDismissDuplicate: () -> Unit,
    onConfirmMobileData: () -> Unit,
    onDismissMobileData: () -> Unit
) {
    if (pendingDuplicate != null) {
        AlertDialog(
            onDismissRequest = onDismissDuplicate,
            containerColor = StudioSurface,
            title = { Text("Duplicate Download Detected", color = TextPrimary) },
            text = {
                Text(
                    text = "${pendingDuplicate.message}\n\nDo you want to download another copy anyway?",
                    color = TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = onConfirmDuplicate,
                    colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                    modifier = Modifier.testTag("confirm_duplicate_download")
                ) {
                    Text("Download Anyway")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissDuplicate) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }

    if (pendingMobileData != null) {
        AlertDialog(
            onDismissRequest = onDismissMobileData,
            containerColor = StudioSurface,
            title = { Text("Mobile Data Warning", color = TextPrimary) },
            text = {
                Text(
                    text = "You are currently on a metered mobile network. Downloading '${pendingMobileData.title}' may consume cellular data.",
                    color = TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = onConfirmMobileData,
                    colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                    modifier = Modifier.testTag("confirm_mobile_data_download")
                ) {
                    Text("Continue on Mobile Data")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissMobileData) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }
}
