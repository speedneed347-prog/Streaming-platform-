package com.example.feature.downloader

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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.downloader.model.EngineHealthStatus
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.FacebookBlue
import com.example.ui.theme.StatusConnectedContainer
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusErrorContainer
import com.example.ui.theme.StatusErrorRose
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.StatusWarningContainer
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EngineManagementScreen(
    health: EngineHealthStatus,
    isBusy: Boolean,
    onCheckUpdates: () -> Unit,
    onUpdateEngineNow: () -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        containerColor = StudioBackground,
        topBar = {
            TopAppBar(
                title = { Text("Universal Engine & Diagnostics", fontWeight = FontWeight.Bold, color = TextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("engine_mgmt_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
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
            // yt-dlp Engine Status & Updater
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(1.dp, if (health.ytDlpInstalled) StatusConnectedGreen.copy(alpha = 0.6f) else StatusWarningAmber),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(
                                    imageVector = if (health.ytDlpInstalled) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                                    contentDescription = "yt-dlp status",
                                    tint = if (health.ytDlpInstalled) StatusConnectedGreen else StatusWarningAmber
                                )
                                Text("yt-dlp Universal Extractor", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
                            }
                            StatusPill(
                                label = if (health.ytDlpInstalled) "INSTALLED" else "PENDING",
                                containerColor = if (health.ytDlpInstalled) StatusConnectedContainer else StatusWarningContainer,
                                textColor = if (health.ytDlpInstalled) StatusConnectedGreen else StatusWarningAmber
                            )
                        }

                        EngineKeyValueRow("Installed Version", health.ytDlpVersion)
                        EngineKeyValueRow("Latest Compatible Release", health.latestCompatibleVersion ?: "Tap Check for Updates")
                        EngineKeyValueRow(
                            "Update Status",
                            if (health.updateAvailable) "Newer release available" else "Up to date"
                        )
                        EngineKeyValueRow(
                            "Loaded Extractors",
                            if (health.extractorCount > 0) "${health.extractorCount} active extractors" else "Full yt-dlp ecosystem"
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = onCheckUpdates,
                                enabled = !isBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("engine_check_updates")
                            ) {
                                if (isBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = ElectricCyan)
                                } else {
                                    Icon(Icons.Filled.Refresh, contentDescription = "Check Updates", modifier = Modifier.size(18.dp))
                                }
                                Spacer(Modifier.width(6.dp))
                                Text("Check Updates")
                            }
                            Button(
                                onClick = onUpdateEngineNow,
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("engine_update_now")
                            ) {
                                Icon(Icons.Filled.CloudDownload, contentDescription = "Update yt-dlp", modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Update Now")
                            }
                        }
                    }
                }
            }

            // FFmpeg & Embedded Local Server Status
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(1.dp, StudioOutline),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Filled.Build, contentDescription = "Runtime", tint = ElectricCyan)
                            Text("FFmpeg & Local Engine Server", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
                        }
                        EngineKeyValueRow("FFmpeg Status", if (health.ffmpegInstalled) "Bundled & Ready" else "Unavailable")
                        EngineKeyValueRow("FFmpeg Build", health.ffmpegVersion)
                        HorizontalDivider(color = StudioOutline)
                        EngineKeyValueRow("Local API Server", if (health.localServerRunning) "Running (127.0.0.1 Only)" else "Stopped")
                        EngineKeyValueRow("Loopback Address", health.localServerAddress)
                        EngineKeyValueRow("Transport", "Authenticated REST + SSE (/api/events)")
                        if (!health.lastError.isNullOrBlank()) {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = StatusErrorContainer),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(
                                    text = "Last Error: ${health.lastError}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StatusErrorRose,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Engine Logs & Error Reports
            item {
                Text(
                    text = "Engine Logs & Diagnostics (${health.recentLogs.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextSecondary,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (health.recentLogs.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = "No engine logs recorded yet. Analyze or download a URL to inspect live yt-dlp and FFmpeg diagnostics.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            } else {
                items(health.recentLogs.take(40)) { entry ->
                    val badgeColors = when (entry.level.uppercase()) {
                        "ERROR" -> StatusErrorContainer to StatusErrorRose
                        "WARN" -> StatusWarningContainer to StatusWarningAmber
                        else -> StudioSurfaceElevated to ElectricCyan
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                        border = BorderStroke(1.dp, StudioOutline),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    StatusPill(entry.level, badgeColors.first, badgeColors.second)
                                    Text(entry.source, style = MaterialTheme.typography.labelMedium, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                }
                                Text(formatDateTime(entry.timestampMs), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                            }
                            Text(
                                text = entry.message,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = TextSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EngineKeyValueRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextMuted)
        Text(value, style = MaterialTheme.typography.bodySmall, color = TextPrimary, fontWeight = FontWeight.Medium)
    }
}
