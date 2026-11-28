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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
fun UrlAnalyzerScreen(
    urlInput: String,
    analysisState: AnalysisUiState,
    onUrlInputChange: (String) -> Unit,
    onPasteUrl: (String?) -> Unit,
    onAnalyze: () -> Unit,
    onProceedToQualitySelection: () -> Unit,
    onOpenSettings: () -> Unit,
    onImportFromDevice: () -> Unit,
    onBack: () -> Unit
) {
    val clipboard = LocalClipboardManager.current

    Scaffold(
        containerColor = StudioBackground,
        topBar = {
            TopAppBar(
                title = { Text("Smart URL Analyzer", fontWeight = FontWeight.Bold, color = TextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("analyzer_back")) {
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(1.dp, StudioOutline),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Inspect Media Source",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = onUrlInputChange,
                            placeholder = { Text("https://example.com/media/video.mp4", color = TextMuted) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("analyzer_url_input")
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { onPasteUrl(clipboard.getText()?.text) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("analyzer_paste_button")
                            ) {
                                Icon(Icons.Filled.ContentPaste, contentDescription = "Paste URL", modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Paste")
                            }
                            Button(
                                onClick = onAnalyze,
                                enabled = analysisState !is AnalysisUiState.Analyzing,
                                colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("analyzer_run_button")
                            ) {
                                if (analysisState is AnalysisUiState.Analyzing) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = TextPrimary)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Inspecting...")
                                } else {
                                    Icon(Icons.Filled.Search, contentDescription = "Analyze", modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Analyze URL")
                                }
                            }
                        }
                    }
                }
            }

            item {
                when (analysisState) {
                    is AnalysisUiState.Idle -> {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                            border = BorderStroke(1.dp, StudioOutline),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Supported Authorized Sources", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text("• Direct MP4, WebM, MOV, MKV video URLs (including HTTPS Bearer-protected servers)", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                Text("• Facebook videos you own or manage via official Meta Graph API Access Token", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                Text("• Owner-shared Google Drive & Dropbox video links", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                Text("• Unencrypted authorized HLS (.m3u8) VOD playlists & cloud storage (GCS, S3, Wikimedia, Archive.org)", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                Text("• For YouTube / Instagram / TikTok videos you own, export via the platform's official export (e.g. YouTube Studio / Takeout) and import into Media Library.", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                            }
                        }
                    }
                    is AnalysisUiState.Analyzing -> {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = StudioSurface),
                            border = BorderStroke(1.dp, FacebookBlue),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(20.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(color = ElectricCyan)
                                Column {
                                    Text("Probing remote media headers & tracks...", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = "Checking authorization, container format, resolution, codecs, and Range resume support.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                }
                            }
                        }
                    }
                    is AnalysisUiState.Ready -> {
                        val res = analysisState.result
                        Card(
                            colors = CardDefaults.cardColors(containerColor = StudioSurface),
                            border = BorderStroke(1.dp, StatusConnectedGreen),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Filled.CheckCircle, contentDescription = "Verified", tint = StatusConnectedGreen)
                                    Text(
                                        text = "Media Verified & Ready",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = StatusConnectedGreen,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                AnalyzerDetailRow("Title", res.title)
                                AnalyzerDetailRow("Provider", res.providerName)
                                AnalyzerDetailRow("URL Type", res.urlType.label)
                                AnalyzerDetailRow("Available Formats", "${res.formats.size} option(s)")
                                AnalyzerDetailRow(
                                    "HTTP Range Resume",
                                    if (res.supportsRangeResume) "Supported (Pausable & Resumable)" else "Not advertised (restarts from 0%)"
                                )
                                if (res.durationMs > 0L) {
                                    AnalyzerDetailRow("Duration", formatEta(res.durationMs / 1000L))
                                }
                                if (!res.notes.isNullOrBlank()) {
                                    Text(
                                        text = res.notes,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Button(
                                    onClick = onProceedToQualitySelection,
                                    colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("analyzer_proceed_quality")
                                ) {
                                    Icon(Icons.Filled.Download, contentDescription = "Choose Quality")
                                    Spacer(Modifier.width(8.dp))
                                    Text("Choose Video Quality (${res.formats.size})")
                                }
                            }
                        }
                    }
                    is AnalysisUiState.Unsupported -> {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = StatusWarningContainer),
                            border = BorderStroke(1.dp, StatusWarningAmber),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Filled.Warning, contentDescription = "Unsupported", tint = StatusWarningAmber)
                                    Text(
                                        text = "${analysisState.result.providerName} — Not Supported",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = StatusWarningAmber,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Text(analysisState.result.reason, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                                Text(analysisState.result.guidance, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                if (analysisState.result.providerName.equals("Facebook", ignoreCase = true)) {
                                    Button(
                                        onClick = onOpenSettings,
                                        colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue)
                                    ) {
                                        Text("Configure Facebook Graph API Token")
                                    }
                                } else {
                                    OutlinedButton(onClick = onImportFromDevice) {
                                        Text("Import Exported Video from Device")
                                    }
                                }
                            }
                        }
                    }
                    is AnalysisUiState.Error -> {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = StatusErrorContainer),
                            border = BorderStroke(1.dp, StatusErrorRose),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.ErrorOutline, contentDescription = "Error", tint = StatusErrorRose)
                                Text(analysisState.message, style = MaterialTheme.typography.bodyMedium, color = StatusErrorRose)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnalyzerDetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextMuted)
        Text(value, style = MaterialTheme.typography.bodySmall, color = TextPrimary, fontWeight = FontWeight.Medium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QualitySelectionScreen(
    analysisState: AnalysisUiState,
    selectedFormatId: String?,
    storageInfo: StorageInfo,
    onSelectFormat: (String) -> Unit,
    onStartDownload: () -> Unit,
    onBack: () -> Unit
) {
    val ready = analysisState as? AnalysisUiState.Ready
    val selectedFormat = ready?.result?.formats?.firstOrNull { it.id == selectedFormatId }
        ?: ready?.result?.formats?.firstOrNull()
    val insufficientSpace = selectedFormat != null &&
        selectedFormat.estimatedSizeBytes > 0L &&
        storageInfo.availableBytes < (selectedFormat.estimatedSizeBytes + 50L * 1024L * 1024L)

    Scaffold(
        containerColor = StudioBackground,
        topBar = {
            TopAppBar(
                title = { Text("Select Video Quality", fontWeight = FontWeight.Bold, color = TextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("quality_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = StudioSurface)
            )
        }
    ) { innerPadding ->
        if (ready == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("No analyzed media selected.", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onBack) { Text("Go Back to Analyzer") }
            }
            return@Scaffold
        }

        val result = ready.result
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(1.dp, StudioOutline),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(result.title, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
                        Text(
                            text = "${result.providerName} • ${result.urlType.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ElectricCyan
                        )
                        Text(
                            text = "Available storage: ${formatFileSize(storageInfo.availableBytes)} • Folder: ${storageInfo.folderDisplay}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }
            }

            if (insufficientSpace) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = StatusErrorContainer),
                        border = BorderStroke(1.dp, StatusErrorRose),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.Warning, contentDescription = "Low storage", tint = StatusErrorRose)
                            Text(
                                text = "Low device storage: selected file (${formatFileSize(selectedFormat!!.estimatedSizeBytes)}) exceeds free space (${formatFileSize(storageInfo.availableBytes)}).",
                                style = MaterialTheme.typography.bodySmall,
                                color = StatusErrorRose
                            )
                        }
                    }
                }
            }

            item {
                Text(
                    text = "Available Formats (${result.formats.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextSecondary,
                    fontWeight = FontWeight.SemiBold
                )
            }

            items(result.formats, key = { it.id }) { option ->
                FormatOptionCard(
                    option = option,
                    selected = option.id == selectedFormat?.id,
                    onClick = { onSelectFormat(option.id) }
                )
            }

            item {
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = onStartDownload,
                    enabled = selectedFormat != null && !insufficientSpace,
                    colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("quality_start_download")
                ) {
                    Icon(Icons.Filled.Download, contentDescription = "Start Download")
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (selectedFormat != null) {
                            "Download ${selectedFormat.resolutionLabel}"
                        } else {
                            "Start Download"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
