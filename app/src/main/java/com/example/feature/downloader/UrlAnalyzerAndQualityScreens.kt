package com.example.feature.downloader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.downloader.model.AudioOutputFormat
import com.example.downloader.model.ContainerFormatChoice
import com.example.downloader.model.DownloadMode
import com.example.downloader.model.ExtractedFormat
import com.example.downloader.model.QualityTier
import com.example.downloader.model.StorageInfo
import com.example.downloader.model.SubtitleFormat
import com.example.ui.theme.BroadcastCrimson
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.FacebookBlue
import com.example.ui.theme.FacebookBlueSoft
import com.example.ui.theme.StatusConnectedContainer
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusErrorContainer
import com.example.ui.theme.StatusErrorRose
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun UrlAnalyzerScreen(
    urlInput: String,
    analysisState: UniversalAnalysisUiState,
    onUrlInputChange: (String) -> Unit,
    onPasteUrl: (String?) -> Unit,
    onAnalyze: () -> Unit,
    onProceedToQualitySelection: () -> Unit,
    onProceedToPlaylistSelection: () -> Unit,
    onBack: () -> Unit
) {
    val clipboard = LocalClipboardManager.current

    Scaffold(
        containerColor = StudioBackground,
        topBar = {
            TopAppBar(
                title = { Text("Universal URL Analyzer", fontWeight = FontWeight.Bold, color = TextPrimary) },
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
                            text = "Extract Real Media Metadata (yt-dlp)",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = onUrlInputChange,
                            placeholder = { Text("https://youtube.com/watch?v=... or any website URL", color = TextMuted) },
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
                                enabled = analysisState !is UniversalAnalysisUiState.Analyzing,
                                colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("analyzer_run_button")
                            ) {
                                if (analysisState is UniversalAnalysisUiState.Analyzing) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = TextPrimary)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Extracting...")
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
                    is UniversalAnalysisUiState.Idle -> {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                            border = BorderStroke(1.dp, StudioOutline),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Universal Extractor Ecosystem", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text("• YouTube (videos, shorts, playlists, live streams, 4K/8K, subtitles, chapters)", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                Text("• Facebook, Instagram, TikTok, X/Twitter, Reddit, Vimeo, Dailymotion", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                Text("• Twitch VODs/live, SoundCloud, Pinterest, Bilibili, and 1,000+ yt-dlp extractors", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                Text("• Direct MP4, WebM, MOV, MKV, HLS (.m3u8), and DASH media links", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            }
                        }
                    }
                    is UniversalAnalysisUiState.Analyzing -> {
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
                                    Text("Running yt-dlp extractor...", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = "Fetching authentic title, thumbnail, resolutions, codecs, FPS, audio tracks, subtitles, and chapters.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                }
                            }
                        }
                    }
                    is UniversalAnalysisUiState.Ready -> {
                        val info = analysisState.info
                        Card(
                            colors = CardDefaults.cardColors(containerColor = StudioSurface),
                            border = BorderStroke(1.dp, StatusConnectedGreen),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (!info.thumbnailUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = info.thumbnailUrl,
                                        contentDescription = "Thumbnail for ${info.title}",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(16f / 9f)
                                            .clip(RoundedCornerShape(12.dp))
                                    )
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Filled.CheckCircle, contentDescription = "Extracted", tint = StatusConnectedGreen)
                                    Text(
                                        text = info.extractorName,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = ElectricCyan,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (info.isLive) {
                                        StatusPill("LIVE STREAM", BroadcastCrimson, TextPrimary)
                                    }
                                    if (info.isPlaylist) {
                                        StatusPill("PLAYLIST (${info.playlistCount})", FacebookBlueSoft, FacebookBlue)
                                    }
                                }

                                Text(
                                    text = info.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold
                                )

                                if (info.uploader.isNotBlank()) {
                                    AnalyzerDetailRow("Uploader / Channel", info.uploader)
                                }
                                if (info.durationSec > 0L) {
                                    AnalyzerDetailRow("Duration", formatEta(info.durationSec))
                                }
                                if (info.viewCount >= 0L) {
                                    AnalyzerDetailRow("Views", "%,d".format(info.viewCount))
                                }
                                AnalyzerDetailRow(
                                    "Detected Resolutions",
                                    if (info.availableHeights.isNotEmpty()) info.availableHeights.joinToString(", ") { "${it}p" } else "Original / Audio"
                                )
                                AnalyzerDetailRow("Available Streams", "${info.formats.size} format(s)")
                                AnalyzerDetailRow("Subtitles / Captions", "${info.subtitles.size} language(s)")
                                if (info.chapters.isNotEmpty()) {
                                    AnalyzerDetailRow("Chapters", "${info.chapters.size} chapter(s)")
                                }

                                if (info.description.isNotBlank()) {
                                    HorizontalDivider(color = StudioOutline)
                                    Text(
                                        text = info.description.take(280) + if (info.description.length > 280) "..." else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                }

                                if (info.tags.isNotEmpty()) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        info.tags.take(8).forEach { tag ->
                                            StatusPill("#$tag", StudioSurfaceElevated, TextMuted)
                                        }
                                    }
                                }

                                Spacer(Modifier.height(4.dp))
                                if (info.isPlaylist && info.playlistEntries.isNotEmpty()) {
                                    Button(
                                        onClick = onProceedToPlaylistSelection,
                                        colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("analyzer_proceed_playlist")
                                    ) {
                                        Icon(Icons.Filled.PlaylistPlay, contentDescription = "Open Playlist")
                                        Spacer(Modifier.width(8.dp))
                                        Text("Select Playlist Videos (${info.playlistEntries.size})")
                                    }
                                } else {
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
                                        Text("Configure Quality, Audio & Subtitles")
                                    }
                                }
                            }
                        }
                    }
                    is UniversalAnalysisUiState.Error -> {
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
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun QualitySelectionScreen(
    analysisState: UniversalAnalysisUiState,
    config: UniversalDownloadConfig,
    storageInfo: StorageInfo,
    onUpdateConfig: ((UniversalDownloadConfig) -> UniversalDownloadConfig) -> Unit,
    onStartDownload: () -> Unit,
    onBack: () -> Unit
) {
    val ready = analysisState as? UniversalAnalysisUiState.Ready
    var trimStartText by remember(config.trimStartSec) { mutableStateOf(config.trimStartSec?.toString().orEmpty()) }
    var trimEndText by remember(config.trimEndSec) { mutableStateOf(config.trimEndSec?.toString().orEmpty()) }

    Scaffold(
        containerColor = StudioBackground,
        topBar = {
            TopAppBar(
                title = { Text("Format, Audio & Options", fontWeight = FontWeight.Bold, color = TextPrimary) },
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
                Text("No extracted media selected.", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onBack) { Text("Go Back to Analyzer") }
            }
            return@Scaffold
        }

        val info = ready.info
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Media Summary Header
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(1.dp, StudioOutline),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!info.thumbnailUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = info.thumbnailUrl,
                                contentDescription = info.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(width = 88.dp, height = 58.dp)
                                    .clip(RoundedCornerShape(10.dp))
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = info.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${info.extractorName}" +
                                    if (info.uploader.isNotBlank()) " • ${info.uploader}" else "" +
                                    if (info.durationSec > 0) " • ${formatEta(info.durationSec)}" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                            Text(
                                text = "Free: ${formatFileSize(storageInfo.availableBytes)} • ${storageInfo.folderDisplay}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }
                    }
                }
            }

            // 1. Download Mode Selector
            item {
                ConfigCard(title = "Download Mode") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DownloadMode.entries.forEach { mode ->
                            FilterChip(
                                selected = config.mode == mode,
                                onClick = { onUpdateConfig { it.copy(mode = mode) } },
                                label = { Text(mode.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = FacebookBlueSoft,
                                    selectedLabelColor = FacebookBlue
                                ),
                                modifier = Modifier.testTag("mode_chip_${mode.name.lowercase()}")
                            )
                        }
                    }
                }
            }

            // 2. Quality & Container (for Video modes)
            if (config.mode == DownloadMode.BEST_VIDEO_AUDIO || config.mode == DownloadMode.VIDEO_ONLY) {
                item {
                    ConfigCard(title = "Video Quality (Detected From Source)") {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = config.maxHeightPx == null,
                                onClick = { onUpdateConfig { it.copy(maxHeightPx = null) } },
                                label = { Text("Best Available") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = FacebookBlueSoft,
                                    selectedLabelColor = FacebookBlue
                                ),
                                modifier = Modifier.testTag("quality_chip_best")
                            )
                            info.availableHeights.forEach { h ->
                                val tierLabel = QualityTier.fromHeight(h).displayLabel
                                FilterChip(
                                    selected = config.maxHeightPx == h,
                                    onClick = { onUpdateConfig { it.copy(maxHeightPx = h) } },
                                    label = { Text(tierLabel) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = FacebookBlueSoft,
                                        selectedLabelColor = FacebookBlue
                                    ),
                                    modifier = Modifier.testTag("quality_chip_${h}p")
                                )
                            }
                        }

                        if (config.mode == DownloadMode.BEST_VIDEO_AUDIO) {
                            HorizontalDivider(color = StudioOutline)
                            Text("Output Container (FFmpeg Merge)", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ContainerFormatChoice.entries.forEach { c ->
                                    FilterChip(
                                        selected = config.preferredContainer == c,
                                        onClick = { onUpdateConfig { it.copy(preferredContainer = c) } },
                                        label = { Text(c.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = FacebookBlueSoft,
                                            selectedLabelColor = FacebookBlue
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. Audio Downloader Options (Audio Only)
            if (config.mode == DownloadMode.AUDIO_ONLY) {
                item {
                    ConfigCard(title = "Audio Format & Bitrate (FFmpeg)") {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Filled.AudioFile, contentDescription = "Audio", tint = ElectricCyan)
                            Text("Extracts and converts audio cleanly via bundled Android FFmpeg.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AudioOutputFormat.entries.forEach { fmt ->
                                FilterChip(
                                    selected = config.audioFormat == fmt,
                                    onClick = { onUpdateConfig { it.copy(audioFormat = fmt) } },
                                    label = { Text(fmt.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = FacebookBlueSoft,
                                        selectedLabelColor = FacebookBlue
                                    ),
                                    modifier = Modifier.testTag("audio_fmt_${fmt.name.lowercase()}")
                                )
                            }
                        }
                        if (config.audioFormat != AudioOutputFormat.ORIGINAL && config.audioFormat != AudioOutputFormat.WAV && config.audioFormat != AudioOutputFormat.FLAC) {
                            HorizontalDivider(color = StudioOutline)
                            Text("Target Audio Bitrate", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(128, 192, 256, 320).forEach { kbps ->
                                    FilterChip(
                                        selected = config.audioBitrateKbps == kbps,
                                        onClick = { onUpdateConfig { it.copy(audioBitrateKbps = kbps) } },
                                        label = { Text("${kbps} kbps") },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = FacebookBlueSoft,
                                            selectedLabelColor = FacebookBlue
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 4. Custom Format Stream Picker
            if (config.mode == DownloadMode.CUSTOM && info.formats.isNotEmpty()) {
                item {
                    Text(
                        text = "Raw Extracted Formats (${info.formats.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextSecondary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                items(info.formats, key = { it.formatId }) { fmt ->
                    ExtractedFormatRow(
                        format = fmt,
                        selected = config.customFormatId == fmt.formatId,
                        onClick = { onUpdateConfig { it.copy(customFormatId = fmt.formatId) } }
                    )
                }
            }

            // 5. Live Stream Recording Controls (when source is LIVE)
            if (info.isLive) {
                item {
                    ConfigCard(title = "Live Stream Recording") {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusPill("LIVE", BroadcastCrimson, TextPrimary)
                            Text("Detected active live broadcast. Choose recording limit or record until stopped.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val durations = listOf(0 to "Until Stopped", 300 to "5 min", 900 to "15 min", 1800 to "30 min", 3600 to "60 min")
                            durations.forEach { (sec, label) ->
                                FilterChip(
                                    selected = config.liveRecordDurationSec == sec,
                                    onClick = { onUpdateConfig { it.copy(liveRecordDurationSec = sec) } },
                                    label = { Text(label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = FacebookBlueSoft,
                                        selectedLabelColor = FacebookBlue
                                    )
                                )
                            }
                        }
                    }
                }
            }

            // 6. Subtitles & Metadata Options
            item {
                ConfigCard(title = "Subtitles & Metadata") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Filled.Subtitles, contentDescription = "Subtitles", tint = ElectricCyan)
                            Column {
                                Text("Download Subtitles", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                                Text(
                                    text = if (info.subtitles.isNotEmpty()) "${info.subtitles.size} track(s) available" else "Manual / auto captions if available",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextMuted
                                )
                            }
                        }
                        Switch(
                            checked = config.downloadSubtitles,
                            onCheckedChange = { checked -> onUpdateConfig { it.copy(downloadSubtitles = checked) } },
                            modifier = Modifier.testTag("toggle_download_subtitles")
                        )
                    }

                    if (config.downloadSubtitles) {
                        if (info.subtitles.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                info.subtitles.take(10).forEach { track ->
                                    FilterChip(
                                        selected = config.subtitleLanguage == track.languageCode,
                                        onClick = { onUpdateConfig { it.copy(subtitleLanguage = track.languageCode) } },
                                        label = { Text("${track.languageCode}${if (track.isAutoGenerated) " (auto)" else ""}") }
                                    )
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SubtitleFormat.entries.forEach { sf ->
                                FilterChip(
                                    selected = config.subtitleFormat == sf,
                                    onClick = { onUpdateConfig { it.copy(subtitleFormat = sf) } },
                                    label = { Text(sf.label) }
                                )
                            }
                        }
                        CompactToggle("Embed Subtitles into Video", config.embedSubtitles) { v ->
                            onUpdateConfig { it.copy(embedSubtitles = v) }
                        }
                    }

                    HorizontalDivider(color = StudioOutline)
                    CompactToggle("Embed Media Metadata (title, uploader, chapters)", config.embedMetadata) { v ->
                        onUpdateConfig { it.copy(embedMetadata = v) }
                    }
                    CompactToggle("Embed Thumbnail Cover Art", config.embedThumbnail) { v ->
                        onUpdateConfig { it.copy(embedThumbnail = v) }
                    }
                    CompactToggle("Save Description & Info JSON Sidecar", config.saveDescription) { v ->
                        onUpdateConfig { it.copy(saveDescription = v) }
                    }
                }
            }

            // 7. Optional FFmpeg Trimming & Compression
            if (config.mode != DownloadMode.AUDIO_ONLY && !info.isLive) {
                item {
                    ConfigCard(title = "FFmpeg Trim & Compression (Optional)") {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = trimStartText,
                                onValueChange = { txt ->
                                    trimStartText = txt.filter { it.isDigit() }
                                    onUpdateConfig { it.copy(trimStartSec = trimStartText.toIntOrNull()) }
                                },
                                label = { Text("Start (sec)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = trimEndText,
                                onValueChange = { txt ->
                                    trimEndText = txt.filter { it.isDigit() }
                                    onUpdateConfig { it.copy(trimEndSec = trimEndText.toIntOrNull()) }
                                },
                                label = { Text("End (sec)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Text("FFmpeg Re-Encode Compression", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(null to "None (Original)", 23 to "Balanced (CRF 23)", 28 to "Compact (CRF 28)", 32 to "Small (CRF 32)").forEach { (crf, label) ->
                                FilterChip(
                                    selected = config.videoCompressCrf == crf,
                                    onClick = { onUpdateConfig { it.copy(videoCompressCrf = crf) } },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }
            }

            // Primary Start Download CTA
            item {
                Button(
                    onClick = onStartDownload,
                    colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("quality_start_download")
                ) {
                    Icon(Icons.Filled.Download, contentDescription = "Start Download")
                    Spacer(Modifier.width(8.dp))
                    val ctaText = when {
                        info.isLive -> "Start Live Recording"
                        config.mode == DownloadMode.AUDIO_ONLY -> "Download ${config.audioFormat.label} Audio"
                        config.maxHeightPx != null -> "Download ${QualityTier.fromHeight(config.maxHeightPx).displayLabel}"
                        else -> "Start Download (${config.mode.label})"
                    }
                    Text(ctaText, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun ExtractedFormatRow(
    format: ExtractedFormat,
    selected: Boolean,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("raw_format_${format.formatId}"),
        colors = CardDefaults.cardColors(containerColor = if (selected) FacebookBlueSoft else StudioSurfaceVariant),
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) FacebookBlue else StudioOutline),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "${format.resolutionLabel} • #${format.formatId}",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${format.ext.uppercase()} • V:${format.vcodec} • A:${format.acodec}" + if (format.fps > 0) " • ${format.fps}fps" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = if (format.filesizeBytes > 0L) formatFileSize(format.filesizeBytes) else if (format.tbrKbps > 0) "${format.tbrKbps.toInt()} kbps" else "Stream",
                    style = MaterialTheme.typography.labelLarge,
                    color = ElectricCyan,
                    fontWeight = FontWeight.SemiBold
                )
                StatusPill(
                    label = when {
                        format.hasVideo && format.hasAudio -> "A+V"
                        format.hasVideo -> "Video Only"
                        else -> "Audio Only"
                    },
                    containerColor = StatusConnectedContainer,
                    textColor = StatusConnectedGreen
                )
            }
        }
    }
}

@Composable
private fun ConfigCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, StudioOutline),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = FacebookBlue, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun CompactToggle(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextPrimary, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
