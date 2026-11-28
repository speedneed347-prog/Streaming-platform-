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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.downloader.model.DiagnosticStatus
import com.example.downloader.model.DiagnosticsReport
import com.example.downloader.model.EngineHealthStatus
import com.example.downloader.model.EngineInitPhase
import com.example.downloader.model.ServerHealthResponse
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
    serverHealth: ServerHealthResponse?,
    diagnosticsReport: DiagnosticsReport,
    isBusy: Boolean,
    diagnosticsRunning: Boolean,
    sampleTestStatus: String?,
    snackbarMessage: String?,
    onCheckUpdates: () -> Unit,
    onUpdateEngineNow: () -> Unit,
    onReinitializeEngine: () -> Unit,
    onRunDiagnostics: () -> Unit,
    onRunSampleTest: () -> Unit,
    onBuildCopyableDiagnostics: () -> String,
    onCopiedDiagnostics: () -> Unit,
    onClearSnackbar: () -> Unit,
    onBack: () -> Unit
) {
    val clipboardManager = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(snackbarMessage) {
        if (!snackbarMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(snackbarMessage)
            onClearSnackbar()
        }
    }

    val phase = runCatching { EngineInitPhase.valueOf(health.initPhase) }
        .getOrDefault(EngineInitPhase.NOT_STARTED)

    val ytBadge = when {
        health.ytDlpInstalled -> Triple("VERIFIED", StatusConnectedContainer, StatusConnectedGreen)
        phase == EngineInitPhase.INITIALIZING -> Triple("INITIALIZING", StudioSurfaceElevated, ElectricCyan)
        phase == EngineInitPhase.FAILED -> Triple("FAILED", StatusErrorContainer, StatusErrorRose)
        else -> Triple("PENDING", StatusWarningContainer, StatusWarningAmber)
    }

    val ffBadge = when {
        health.ffmpegInstalled -> Triple("VERIFIED", StatusConnectedContainer, StatusConnectedGreen)
        phase == EngineInitPhase.INITIALIZING -> Triple("INITIALIZING", StudioSurfaceElevated, ElectricCyan)
        else -> Triple("UNAVAILABLE", StatusErrorContainer, StatusErrorRose)
    }

    Scaffold(
        containerColor = StudioBackground,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Universal Engine & Diagnostics", fontWeight = FontWeight.Bold, color = TextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("engine_mgmt_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            clipboardManager.setText(AnnotatedString(onBuildCopyableDiagnostics()))
                            onCopiedDiagnostics()
                        },
                        modifier = Modifier.testTag("engine_copy_diagnostics_icon")
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = "Copy Diagnostics", tint = ElectricCyan)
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
            // 1. yt-dlp Engine Status & Updater
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(
                        1.dp,
                        when {
                            health.ytDlpInstalled -> StatusConnectedGreen.copy(alpha = 0.6f)
                            phase == EngineInitPhase.FAILED -> StatusErrorRose.copy(alpha = 0.7f)
                            else -> StatusWarningAmber
                        }
                    ),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (health.ytDlpInstalled) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                                    contentDescription = "yt-dlp status",
                                    tint = ytBadge.third
                                )
                                Text("yt-dlp Universal Extractor", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
                            }
                            StatusPill(
                                label = ytBadge.first,
                                containerColor = ytBadge.second,
                                textColor = ytBadge.third
                            )
                        }

                        if (health.initStatusDetail.isNotBlank()) {
                            Text(
                                text = health.initStatusDetail,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }

                        EngineKeyValueRow("Executed Version", health.ytDlpVersion)
                        EngineKeyValueRow("CPU Architecture", health.deviceAbi.ifBlank { "Detecting..." })
                        EngineKeyValueRow(
                            "Loaded Extractors",
                            if (health.extractorCount > 0) "${health.extractorCount} active extractors" else "Not verified yet"
                        )
                        EngineKeyValueRow("Latest GitHub Release", health.latestCompatibleVersion ?: "Tap Check Updates")
                        EngineKeyValueRow(
                            "Persistent Storage",
                            health.runtimeStoragePath.ifBlank { "App noBackupFilesDir" }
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
                                Text("Check Updates", maxLines = 1)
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
                                Text("Update Now", maxLines = 1)
                            }
                        }

                        OutlinedButton(
                            onClick = onReinitializeEngine,
                            enabled = !isBusy && !diagnosticsRunning,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("engine_reinit_button")
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Re-initialize Engines", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Re-initialize & Verify yt-dlp + FFmpeg")
                        }
                    }
                }
            }

            // 2. FFmpeg & Embedded Local Server Status
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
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
                                Icon(Icons.Filled.Build, contentDescription = "Runtime", tint = ElectricCyan)
                                Text("FFmpeg & Local Engine Server", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
                            }
                            StatusPill(ffBadge.first, ffBadge.second, ffBadge.third)
                        }
                        EngineKeyValueRow("FFmpeg Status", if (health.ffmpegInstalled) "Verified & Executable" else "Unavailable")
                        EngineKeyValueRow("FFmpeg Version", health.ffmpegVersion)
                        EngineKeyValueRow(
                            "Merge & Convert",
                            if (health.ffmpegCapabilitiesVerified) "Verified (PASS)" else "Run Diagnostics to verify"
                        )
                        if (health.ffmpegPath.isNotBlank()) {
                            EngineKeyValueRow("FFmpeg Binary", health.ffmpegPath)
                        }
                        HorizontalDivider(color = StudioOutline)
                        EngineKeyValueRow("Local API Server", if (health.localServerRunning) "Running (127.0.0.1 Only)" else "Stopped")
                        EngineKeyValueRow("Loopback Address", health.localServerAddress)
                        EngineKeyValueRow(
                            "Health Endpoint",
                            if (serverHealth?.serverRunning == true) {
                                "GET /api/health OK (${serverHealth.uptimeMs / 1000}s uptime, ${serverHealth.sseClientsConnected} SSE)"
                            } else {
                                "GET /api/health (Bearer Auth)"
                            }
                        )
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

            // 3. Real 8-Check Engine Diagnostics Suite + Authorized Sample Media Test
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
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
                                Icon(Icons.Filled.VerifiedUser, contentDescription = "Diagnostics", tint = ElectricCyan)
                                Text("Real Engine Diagnostics", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
                            }
                            Text(
                                text = "${diagnosticsReport.passedCount} PASS • ${diagnosticsReport.failedCount} FAIL",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (diagnosticsReport.failedCount > 0) StatusErrorRose else if (diagnosticsReport.passedCount > 0) StatusConnectedGreen else TextMuted
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = onRunDiagnostics,
                                enabled = !diagnosticsRunning && !isBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("engine_run_diagnostics")
                            ) {
                                if (diagnosticsRunning) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = TextPrimary)
                                } else {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = "Run Diagnostics", modifier = Modifier.size(18.dp))
                                }
                                Spacer(Modifier.width(6.dp))
                                Text("Run All 8 Tests", maxLines = 1)
                            }

                            OutlinedButton(
                                onClick = onRunSampleTest,
                                enabled = !diagnosticsRunning && !isBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("engine_sample_media_test")
                            ) {
                                Icon(Icons.Filled.CloudDownload, contentDescription = "Sample Media Test", modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Test Sample URL", maxLines = 1)
                            }
                        }

                        if (!sampleTestStatus.isNullOrBlank()) {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = if (sampleTestStatus.startsWith("FAIL")) StatusErrorContainer else StudioSurfaceVariant
                                ),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(
                                    text = sampleTestStatus,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (sampleTestStatus.startsWith("FAIL")) StatusErrorRose else ElectricCyan,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }

                        HorizontalDivider(color = StudioOutline)

                        val checks = diagnosticsReport.checks.ifEmpty { health.diagnostics }
                        checks.forEach { check ->
                            val (pillBg, pillFg) = when (check.status) {
                                DiagnosticStatus.PASS -> StatusConnectedContainer to StatusConnectedGreen
                                DiagnosticStatus.FAIL -> StatusErrorContainer to StatusErrorRose
                                DiagnosticStatus.RUNNING -> StudioSurfaceElevated to ElectricCyan
                                DiagnosticStatus.PENDING -> StatusWarningContainer to StatusWarningAmber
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
                                        Text(
                                            text = check.name,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = TextPrimary,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            if (check.durationMs > 0L) {
                                                Text("${check.durationMs}ms", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                                            }
                                            StatusPill(check.status.label, pillBg, pillFg)
                                        }
                                    }
                                    Text(
                                        text = check.summary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                    if (check.detail.isNotBlank()) {
                                        Text(
                                            text = check.detail,
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                            color = if (check.status == DiagnosticStatus.FAIL) StatusErrorRose else TextMuted
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. Engine Logs & Error Reports + Copy Diagnostics button
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Engine Logs & Error Reports (${health.recentLogs.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextSecondary,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedButton(
                        onClick = {
                            clipboardManager.setText(AnnotatedString(onBuildCopyableDiagnostics()))
                            onCopiedDiagnostics()
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("engine_copy_diagnostics_button")
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = "Copy Diagnostics", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy Diagnostics")
                    }
                }
            }

            if (health.recentLogs.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = "No engine logs recorded yet. Tap Re-initialize or Run All 8 Tests to capture live yt-dlp, FFmpeg, and local HTTP server diagnostics.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            } else {
                items(health.recentLogs.take(60)) { entry ->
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
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
