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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.downloader.model.DownloaderSettings
import com.example.downloader.model.StorageInfo
import com.example.ui.theme.FacebookBlue
import com.example.ui.theme.FacebookBlueSoft
import com.example.ui.theme.StatusConnectedGreen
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
    onMaxConcurrentChange: (Int) -> Unit,
    onDefaultQualityChange: (String) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onMobileDataWarningChange: (Boolean) -> Unit,
    onNotificationsEnabledChange: (Boolean) -> Unit,
    onPickCustomFolder: (Uri?) -> Unit,
    onDuplicateDetectionChange: (Boolean) -> Unit,
    onAutoImportLibraryChange: (Boolean) -> Unit,
    onAutoThumbnailChange: (Boolean) -> Unit,
    onSaveFacebookGraphToken: (String?) -> Unit,
    onSaveCustomBearerToken: (String?) -> Unit,
    onBack: () -> Unit
) {
    var fbTokenDraft by remember { mutableStateOf("") }
    var customBearerDraft by remember { mutableStateOf("") }
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            onPickCustomFolder(uri)
        }
    }

    val qualityOptions = listOf(
        "Best Available",
        "2160p 4K",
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
            // Concurrency & Quality
            item {
                SettingsSectionCard(title = "Queue & Quality Preferences") {
                    Text(
                        text = "Maximum Simultaneous Downloads (${settings.maxConcurrentDownloads})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Medium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (1..5).forEach { count ->
                            FilterChip(
                                selected = settings.maxConcurrentDownloads == count,
                                onClick = { onMaxConcurrentChange(count) },
                                label = { Text("$count") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = FacebookBlueSoft,
                                    selectedLabelColor = FacebookBlue
                                ),
                                modifier = Modifier.testTag("setting_max_concurrent_$count")
                            )
                        }
                    }

                    HorizontalDivider(color = StudioOutline)

                    Text(
                        text = "Default Preferred Quality",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Medium
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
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
                }
            }

            // Network & Notifications
            item {
                SettingsSectionCard(title = "Network & Notifications") {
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
                        title = "Download Progress Notifications",
                        subtitle = "Display foreground transfer notification with Pause All and Cancel All controls.",
                        checked = settings.notificationsEnabled,
                        onCheckedChange = onNotificationsEnabledChange,
                        testTag = "setting_notifications"
                    )
                }
            }

            // Storage Folder (SAF + Default MediaStore Movies/LoopCast Live/)
            item {
                SettingsSectionCard(title = "Download Storage Location") {
                    Text(
                        text = "Active folder: ${settings.storageFolderDisplay}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Available space: ${formatFileSize(storageInfo.availableBytes)} • Downloaded: ${formatFileSize(storageInfo.totalDownloadedBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { folderPickerLauncher.launch(null) },
                            colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("setting_choose_folder")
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
                    Text(
                        text = "Uses Android MediaStore (Movies/LoopCast Live/) by default or Storage Access Framework — zero broad storage permissions required.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )
                }
            }

            // Automation & Loop Studio Integration
            item {
                SettingsSectionCard(title = "Media Library & Automation") {
                    SettingsToggleRow(
                        title = "Duplicate Detection",
                        subtitle = "Warn before re-downloading a media URL or completed filename that already exists.",
                        checked = settings.duplicateDetectionEnabled,
                        onCheckedChange = onDuplicateDetectionChange,
                        testTag = "setting_duplicate_detection"
                    )
                    HorizontalDivider(color = StudioOutline)
                    SettingsToggleRow(
                        title = "Auto-Import to Media Library",
                        subtitle = "Automatically register verified downloads as ready-to-stream sources in Loop Studio.",
                        checked = settings.autoImportToLibrary,
                        onCheckedChange = onAutoImportLibraryChange,
                        testTag = "setting_auto_import"
                    )
                    HorizontalDivider(color = StudioOutline)
                    SettingsToggleRow(
                        title = "Auto-Generate Thumbnails",
                        subtitle = "Extract preview thumbnails locally from completed video files.",
                        checked = settings.autoGenerateThumbnail,
                        onCheckedChange = onAutoThumbnailChange,
                        testTag = "setting_auto_thumbnail"
                    )
                }
            }

            // Authorized Provider Access (Official Meta Graph API & Owner HTTPS Bearer Token)
            item {
                SettingsSectionCard(title = "Authorized Provider Access (Owned Media)") {
                    Text(
                        text = "Facebook Graph API Access Token",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = if (settings.hasFacebookGraphToken) {
                            "Status: Configured (encrypted with Android Keystore). Used only with official graph.facebook.com for videos you own or Pages you manage."
                        } else {
                            "Optional: Add your official Meta Graph API User/Page Access Token to download Facebook videos you own or administer without scraping."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (settings.hasFacebookGraphToken) StatusConnectedGreen else TextSecondary
                    )
                    OutlinedTextField(
                        value = fbTokenDraft,
                        onValueChange = { fbTokenDraft = it },
                        placeholder = { Text("Paste Meta Graph API Access Token", color = TextMuted) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("setting_fb_graph_token_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                if (fbTokenDraft.isNotBlank()) {
                                    onSaveFacebookGraphToken(fbTokenDraft)
                                    fbTokenDraft = ""
                                }
                            },
                            enabled = fbTokenDraft.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("setting_save_fb_token")
                        ) {
                            Text("Save Token")
                        }
                        if (settings.hasFacebookGraphToken) {
                            OutlinedButton(
                                onClick = { onSaveFacebookGraphToken(null) },
                                modifier = Modifier.testTag("setting_clear_fb_token")
                            ) {
                                Text("Clear")
                            }
                        }
                    }

                    HorizontalDivider(color = StudioOutline)

                    Text(
                        text = "Custom Authorized Media Bearer Token",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = if (settings.hasCustomBearerToken) {
                            "Status: Configured (encrypted with Android Keystore). Sent strictly over HTTPS to the initial host and stripped on cross-origin redirects."
                        } else {
                            "Optional: Bearer token for your own private HTTPS media server, CMS, or authorized cloud endpoint."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (settings.hasCustomBearerToken) StatusConnectedGreen else TextSecondary
                    )
                    OutlinedTextField(
                        value = customBearerDraft,
                        onValueChange = { customBearerDraft = it },
                        placeholder = { Text("Paste HTTPS Bearer Token", color = TextMuted) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("setting_custom_bearer_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                if (customBearerDraft.isNotBlank()) {
                                    onSaveCustomBearerToken(customBearerDraft)
                                    customBearerDraft = ""
                                }
                            },
                            enabled = customBearerDraft.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("setting_save_custom_bearer")
                        ) {
                            Text("Save Token")
                        }
                        if (settings.hasCustomBearerToken) {
                            OutlinedButton(
                                onClick = { onSaveCustomBearerToken(null) },
                                modifier = Modifier.testTag("setting_clear_custom_bearer")
                            ) {
                                Text("Clear")
                            }
                        }
                    }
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
