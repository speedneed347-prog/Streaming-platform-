package com.example.feature.downloader

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.downloader.model.AudioOutputFormat
import com.example.downloader.model.DownloaderSettings
import com.example.downloader.model.EngineHealthStatus
import com.example.downloader.model.StorageInfo
import com.example.downloader.model.SubtitleFormat
import com.example.ui.theme.FacebookBlue
import com.example.ui.theme.FacebookBlueSoft
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DownloadSettingsScreen(
    settings: DownloaderSettings,
    storageInfo: StorageInfo,
    engineHealth: EngineHealthStatus,
    onMaxConcurrentChange: (Int) -> Unit,
    onMaxQueueSizeChange: (Int) -> Unit,
    onDefaultQualityChange: (String) -> Unit,
    onDefaultAudioFormatChange: (AudioOutputFormat) -> Unit,
    onDefaultAudioBitrateChange: (Int) -> Unit,
    onAutoFormatSelectionChange: (Boolean) -> Unit,
    onAutoMergeChange: (Boolean) -> Unit,
    onFilenameTemplateSave: (String) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onMobileDataWarningChange: (Boolean) -> Unit,
    onBackgroundDownloadingChange: (Boolean) -> Unit,
    onAutoRetryCountChange: (Int) -> Unit,
    onNotificationsEnabledChange: (Boolean) -> Unit,
    onPickCustomFolder: (Uri?) -> Unit,
    onDuplicateDetectionChange: (Boolean) -> Unit,
    onAutoImportLibraryChange: (Boolean) -> Unit,
    onAutoThumbnailChange: (Boolean) -> Unit,
    onSubtitlesByDefaultChange: (Boolean) -> Unit,
    onPreferredSubLangChange: (String) -> Unit,
    onPreferredSubFormatChange: (SubtitleFormat) -> Unit,
    onEmbedSubtitlesChange: (Boolean) -> Unit,
    onEmbedMetadataChange: (Boolean) -> Unit,
    onEmbedThumbnailChange: (Boolean) -> Unit,
    onSaveDescriptionChange: (Boolean) -> Unit,
    onOpenEngineManagement: () -> Unit,
    onBack: () -> Unit
) {
    var templateDraft by remember(settings.filenameTemplate) { mutableStateOf(settings.filenameTemplate) }
    var subLangDraft by remember(settings.preferredSubtitleLanguage) { mutableStateOf(settings.preferredSubtitleLanguage) }
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) onPickCustomFolder(uri)
    }

    val qualityOptions = listOf(
        "Best Available",
        "4320p 8K",
        "2160p 4K",
        "1440p 2K",
        "1080p Full HD",
        "720p HD",
        "480p",
        "360p"
    )

    Scaffold(
        containerColor = StudioBackground,
        topBar = {
            TopAppBar(
                title = { Text("Download Settings", fontWeight = FontWeight.Bold, color = TextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("download_settings_back")) {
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
            // Engine Status & Updates Shortcut
            item {
                SettingsSectionCard(title = "Universal Engine (yt-dlp & FFmpeg)") {
                    Text(
                        text = "yt-dlp: ${engineHealth.ytDlpVersion} • FFmpeg: ${if (engineHealth.ffmpegInstalled) "Ready" else "Pending"}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimary
                    )
                    Text(
                        text = "Local Engine Server: ${engineHealth.localServerAddress}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Button(
                        onClick = onOpenEngineManagement,
                        colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_open_engine_mgmt")
                    ) {
                        Icon(Icons.Filled.Build, contentDescription = "Manage Engine")
                        Spacer(Modifier.width(8.dp))
                        Text("Check Engine Updates & Logs")
                    }
                }
            }

            // 1. Default Video & Audio Quality + Auto Format + Auto Merge
            item {
                SettingsSectionCard(title = "Quality, Audio & FFmpeg Merging") {
                    Text("Default Video Quality", style = MaterialTheme.typography.bodyMedium, color = TextPrimary, fontWeight = FontWeight.Medium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        qualityOptions.forEach { label ->
                            FilterChip(
                                selected = settings.defaultQualityLabel == label,
                                onClick = { onDefaultQualityChange(label) },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = FacebookBlueSoft,
                                    selectedLabelColor = FacebookBlue
                                ),
                                modifier = Modifier.testTag("setting_quality_${label.replace(" ", "_").lowercase()}")
                            )
                        }
                    }

                    HorizontalDivider(color = StudioOutline)
                    Text("Default Audio Format & Bitrate", style = MaterialTheme.typography.bodyMedium, color = TextPrimary, fontWeight = FontWeight.Medium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AudioOutputFormat.entries.forEach { fmt ->
                            FilterChip(
                                selected = settings.defaultAudioFormat == fmt.name,
                                onClick = { onDefaultAudioFormatChange(fmt) },
                                label = { Text(fmt.label) }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(128, 192, 256, 320).forEach { kbps ->
                            FilterChip(
                                selected = settings.defaultAudioBitrateKbps == kbps,
                                onClick = { onDefaultAudioBitrateChange(kbps) },
                                label = { Text("${kbps}k") }
                            )
                        }
                    }

                    HorizontalDivider(color = StudioOutline)
                    SettingsToggleRow(
                        title = "Automatic Format Selection",
                        subtitle = "Quick Download immediately starts your preferred quality without pausing on the selector screen.",
                        checked = settings.autoFormatSelection,
                        onCheckedChange = onAutoFormatSelectionChange,
                        testTag = "setting_auto_format"
                    )
                    HorizontalDivider(color = StudioOutline)
                    SettingsToggleRow(
                        title = "Auto-Merge Video & Audio (FFmpeg)",
                        subtitle = "Automatically combine adaptive high-res video and audio streams into a single playable file.",
                        checked = settings.autoMergeVideoAudio,
                        onCheckedChange = onAutoMergeChange,
                        testTag = "setting_auto_merge"
                    )
                }
            }

            // 2. Queue, Concurrency & Retry
            item {
                SettingsSectionCard(title = "Queue Limits & Auto-Retry") {
                    Text("Maximum Simultaneous Downloads (${settings.maxConcurrentDownloads})", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (1..5).forEach { count ->
                            FilterChip(
                                selected = settings.maxConcurrentDownloads == count,
                                onClick = { onMaxConcurrentChange(count) },
                                label = { Text("$count") },
                                modifier = Modifier.testTag("setting_max_concurrent_$count")
                            )
                        }
                    }

                    HorizontalDivider(color = StudioOutline)
                    Text("Maximum Queue Size (${settings.maxQueueSize})", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(10, 25, 50, 100).forEach { size ->
                            FilterChip(
                                selected = settings.maxQueueSize == size,
                                onClick = { onMaxQueueSizeChange(size) },
                                label = { Text("$size") }
                            )
                        }
                    }

                    HorizontalDivider(color = StudioOutline)
                    Text("Auto-Retry Attempts (${settings.autoRetryCount})", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (1..5).forEach { retries ->
                            FilterChip(
                                selected = settings.autoRetryCount == retries,
                                onClick = { onAutoRetryCountChange(retries) },
                                label = { Text("$retries") }
                            )
                        }
                    }
                }
            }

            // 3. Storage Location & Filename Template
            item {
                SettingsSectionCard(title = "Storage Folder & Filename Template") {
                    Text("Active folder: ${settings.storageFolderDisplay}", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    Text(
                        text = "Available: ${formatFileSize(storageInfo.availableBytes)} • Downloaded: ${formatFileSize(storageInfo.totalDownloadedBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { folderPickerLauncher.launch(null) },
                            colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                            modifier = Modifier.weight(1f).testTag("setting_choose_folder")
                        ) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = "Choose Folder")
                            Spacer(Modifier.width(6.dp))
                            Text("Choose Folder")
                        }
                        if (settings.customFolderUri != null) {
                            OutlinedButton(
                                onClick = { onPickCustomFolder(null) },
                                modifier = Modifier.testTag("setting_reset_folder")
                            ) {
                                Icon(Icons.Filled.RestartAlt, contentDescription = "Reset Folder")
                                Spacer(Modifier.width(4.dp))
                                Text("Default")
                            }
                        }
                    }

                    HorizontalDivider(color = StudioOutline)
                    Text("Filename Template (yt-dlp)", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    OutlinedTextField(
                        value = templateDraft,
                        onValueChange = { templateDraft = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("setting_filename_template")
                    )
                    OutlinedButton(
                        onClick = { onFilenameTemplateSave(templateDraft) },
                        modifier = Modifier.testTag("setting_save_template")
                    ) {
                        Text("Save Template")
                    }
                }
            }

            // 4. Network, Background & Notifications
            item {
                SettingsSectionCard(title = "Network, Background & Notifications") {
                    SettingsToggleRow(
                        title = "Wi-Fi Only Downloads",
                        subtitle = "Defer queued downloads via WorkManager until an unmetered Wi-Fi connection is available.",
                        checked = settings.wifiOnly,
                        onCheckedChange = onWifiOnlyChange,
                        testTag = "setting_wifi_only"
                    )
                    HorizontalDivider(color = StudioOutline)
                    SettingsToggleRow(
                        title = "Mobile Data Warning",
                        subtitle = "Ask for confirmation before starting downloads over metered cellular networks.",
                        checked = settings.mobileDataWarning,
                        onCheckedChange = onMobileDataWarningChange,
                        testTag = "setting_mobile_warning"
                    )
                    HorizontalDivider(color = StudioOutline)
                    SettingsToggleRow(
                        title = "Background Downloading",
                        subtitle = "Keep active downloads running in a dedicated Foreground Service when switching apps.",
                        checked = settings.backgroundDownloadingEnabled,
                        onCheckedChange = onBackgroundDownloadingChange,
                        testTag = "setting_background_dl"
                    )
                    HorizontalDivider(color = StudioOutline)
                    SettingsToggleRow(
                        title = "Download Progress Notifications",
                        subtitle = "Show live transfer progress with Pause All and Cancel All controls.",
                        checked = settings.notificationsEnabled,
                        onCheckedChange = onNotificationsEnabledChange,
                        testTag = "setting_notifications"
                    )
                }
            }

            // 5. Subtitles & Metadata Defaults
            item {
                SettingsSectionCard(title = "Subtitles & Metadata Defaults") {
                    SettingsToggleRow(
                        title = "Download Subtitles by Default",
                        subtitle = "Automatically enable subtitles when available on extracted videos.",
                        checked = settings.downloadSubtitlesByDefault,
                        onCheckedChange = onSubtitlesByDefaultChange,
                        testTag = "setting_subtitles_default"
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = subLangDraft,
                            onValueChange = {
                                subLangDraft = it
                                onPreferredSubLangChange(it)
                            },
                            label = { Text("Preferred Language (e.g. en, es)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SubtitleFormat.entries.forEach { sf ->
                            FilterChip(
                                selected = settings.preferredSubtitleFormat == sf.name,
                                onClick = { onPreferredSubFormatChange(sf) },
                                label = { Text(sf.label) }
                            )
                        }
                    }
                    SettingsToggleRow(
                        title = "Embed Subtitles",
                        subtitle = "Embed downloaded subtitle tracks inside MP4/MKV files.",
                        checked = settings.embedSubtitles,
                        onCheckedChange = onEmbedSubtitlesChange,
                        testTag = "setting_embed_subs"
                    )
                    SettingsToggleRow(
                        title = "Embed Metadata",
                        subtitle = "Write title, uploader, date, and chapters into media tags.",
                        checked = settings.embedMetadata,
                        onCheckedChange = onEmbedMetadataChange,
                        testTag = "setting_embed_metadata"
                    )
                    SettingsToggleRow(
                        title = "Embed Thumbnail Cover Art",
                        subtitle = "Attach source thumbnail image to downloaded audio/video files.",
                        checked = settings.embedThumbnail,
                        onCheckedChange = onEmbedThumbnailChange,
                        testTag = "setting_embed_thumbnail"
                    )
                    SettingsToggleRow(
                        title = "Save Description & Info JSON",
                        subtitle = "Export description and metadata JSON sidecar files alongside downloads.",
                        checked = settings.saveDescription,
                        onCheckedChange = onSaveDescriptionChange,
                        testTag = "setting_save_desc"
                    )
                }
            }

            // 6. Loop Studio & Duplicate Handling
            item {
                SettingsSectionCard(title = "Media Library & Automation") {
                    SettingsToggleRow(
                        title = "Duplicate Detection",
                        subtitle = "Warn before re-downloading a media URL that already exists in your queue or history.",
                        checked = settings.duplicateDetectionEnabled,
                        onCheckedChange = onDuplicateDetectionChange,
                        testTag = "setting_duplicate_detection"
                    )
                    HorizontalDivider(color = StudioOutline)
                    SettingsToggleRow(
                        title = "Auto-Import Videos to Loop Studio",
                        subtitle = "Automatically register verified video downloads in LoopCast Live's Media Library.",
                        checked = settings.autoImportToLibrary,
                        onCheckedChange = onAutoImportLibraryChange,
                        testTag = "setting_auto_import"
                    )
                    HorizontalDivider(color = StudioOutline)
                    SettingsToggleRow(
                        title = "Auto-Generate Local Thumbnails",
                        subtitle = "Extract preview thumbnails locally for completed video files.",
                        checked = settings.autoGenerateThumbnail,
                        onCheckedChange = onAutoThumbnailChange,
                        testTag = "setting_auto_thumbnail"
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, StudioOutline),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = FacebookBlue,
                fontWeight = FontWeight.Bold
            )
            content()
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
