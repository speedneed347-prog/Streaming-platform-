package com.example.feature.downloader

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.downloader.model.AudioOutputFormat
import com.example.downloader.model.DownloadMode
import com.example.downloader.model.ExtractedMediaInfo
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.FacebookBlue
import com.example.ui.theme.FacebookBlueSoft
import com.example.ui.theme.StatusErrorContainer
import com.example.ui.theme.StatusErrorRose
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlaylistAndBatchScreen(
    playlistUrlInput: String,
    playlistInfo: ExtractedMediaInfo?,
    playlistLoading: Boolean,
    playlistError: String?,
    selectedItemIds: Set<String>,
    batchUrlsInput: String,
    onPlaylistUrlChange: (String) -> Unit,
    onAnalyzePlaylist: () -> Unit,
    onToggleItem: (String) -> Unit,
    onSelectAllItems: (Boolean) -> Unit,
    onEnqueuePlaylist: (downloadAll: Boolean, mode: DownloadMode, maxHeightPx: Int?, audioFormat: AudioOutputFormat) -> Unit,
    onBatchUrlsChange: (String) -> Unit,
    onEnqueueBatch: (mode: DownloadMode, maxHeightPx: Int?, audioFormat: AudioOutputFormat) -> Unit,
    onBack: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var activeTab by remember { mutableIntStateOf(0) }
    var selectedMode by remember { mutableStateOf(DownloadMode.BEST_VIDEO_AUDIO) }
    var selectedHeight by remember { mutableStateOf<Int?>(1080) }
    var selectedAudioFmt by remember { mutableStateOf(AudioOutputFormat.MP3) }

    Scaffold(
        containerColor = StudioBackground,
        topBar = {
            TopAppBar(
                title = { Text("Playlist & Batch Downloader", fontWeight = FontWeight.Bold, color = TextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("playlist_batch_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = StudioSurface)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            TabRow(
                selectedTabIndex = activeTab,
                containerColor = StudioSurface,
                contentColor = ElectricCyan
            ) {
                Tab(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    text = { Text("Playlist Downloader") },
                    modifier = Modifier.testTag("tab_playlist_downloader")
                )
                Tab(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    text = { Text("Batch Multi-URL") },
                    modifier = Modifier.testTag("tab_batch_downloader")
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Shared Quality / Audio Mode Picker for Batch & Playlist jobs
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = StudioSurface),
                        border = BorderStroke(1.dp, StudioOutline),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Target Format for Queued Items", style = MaterialTheme.typography.titleSmall, color = FacebookBlue, fontWeight = FontWeight.Bold)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(DownloadMode.BEST_VIDEO_AUDIO, DownloadMode.AUDIO_ONLY, DownloadMode.VIDEO_ONLY).forEach { mode ->
                                    FilterChip(
                                        selected = selectedMode == mode,
                                        onClick = { selectedMode = mode },
                                        label = { Text(mode.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = FacebookBlueSoft,
                                            selectedLabelColor = FacebookBlue
                                        )
                                    )
                                }
                            }
                            if (selectedMode == DownloadMode.AUDIO_ONLY) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AudioOutputFormat.entries.forEach { fmt ->
                                        FilterChip(
                                            selected = selectedAudioFmt == fmt,
                                            onClick = { selectedAudioFmt = fmt },
                                            label = { Text(fmt.label) }
                                        )
                                    }
                                }
                            } else {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(null to "Best", 2160 to "4K", 1080 to "1080p", 720 to "720p", 480 to "480p").forEach { (h, label) ->
                                        FilterChip(
                                            selected = selectedHeight == h,
                                            onClick = { selectedHeight = h },
                                            label = { Text(label) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (activeTab == 0) {
                    // Playlist Tab
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = StudioSurface),
                            border = BorderStroke(1.dp, StudioOutline),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Analyze Playlist or Channel URL", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                OutlinedTextField(
                                    value = playlistUrlInput,
                                    onValueChange = onPlaylistUrlChange,
                                    placeholder = { Text("https://youtube.com/playlist?list=... or SoundCloud set", color = TextMuted) },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("playlist_url_input")
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    OutlinedButton(
                                        onClick = { clipboard.getText()?.text?.let(onPlaylistUrlChange) },
                                        modifier = Modifier.weight(1f).height(46.dp)
                                    ) {
                                        Icon(Icons.Filled.ContentPaste, contentDescription = "Paste", modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Paste")
                                    }
                                    Button(
                                        onClick = onAnalyzePlaylist,
                                        enabled = !playlistLoading,
                                        colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(46.dp)
                                            .testTag("playlist_fetch_button")
                                    ) {
                                        if (playlistLoading) {
                                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = TextPrimary)
                                            Spacer(Modifier.width(8.dp))
                                            Text("Loading...")
                                        } else {
                                            Icon(Icons.Filled.Search, contentDescription = "Fetch Playlist", modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Load Items")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (!playlistError.isNullOrBlank()) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = StatusErrorContainer),
                                border = BorderStroke(1.dp, StatusErrorRose),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.ErrorOutline, contentDescription = "Error", tint = StatusErrorRose)
                                    Text(playlistError, style = MaterialTheme.typography.bodySmall, color = StatusErrorRose)
                                }
                            }
                        }
                    }

                    if (playlistInfo != null && playlistInfo.playlistEntries.isNotEmpty()) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                                border = BorderStroke(1.dp, FacebookBlue),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Icon(Icons.Filled.PlaylistPlay, contentDescription = "Playlist", tint = ElectricCyan)
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = playlistInfo.playlistTitle ?: playlistInfo.title,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = TextPrimary,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${playlistInfo.extractorName} • ${selectedItemIds.size} of ${playlistInfo.playlistEntries.size} selected",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = TextSecondary
                                            )
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedButton(
                                            onClick = { onSelectAllItems(selectedItemIds.size < playlistInfo.playlistEntries.size) },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(if (selectedItemIds.size < playlistInfo.playlistEntries.size) "Select All" else "Clear All")
                                        }
                                        Button(
                                            onClick = { onEnqueuePlaylist(false, selectedMode, selectedHeight, selectedAudioFmt) },
                                            enabled = selectedItemIds.isNotEmpty(),
                                            colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("playlist_download_selected")
                                        ) {
                                            Icon(Icons.Filled.Download, contentDescription = "Download Selected", modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Queue (${selectedItemIds.size})")
                                        }
                                    }
                                }
                            }
                        }

                        items(playlistInfo.playlistEntries, key = { "${it.index}_${it.id}" }) { entry ->
                            val isChecked = entry.id in selectedItemIds
                            Card(
                                onClick = { onToggleItem(entry.id) },
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isChecked) FacebookBlueSoft.copy(alpha = 0.45f) else StudioSurface
                                ),
                                border = BorderStroke(1.dp, if (isChecked) FacebookBlue else StudioOutline),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Checkbox(checked = isChecked, onCheckedChange = { onToggleItem(entry.id) })
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${entry.index}. ${entry.title}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = TextPrimary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val meta = listOfNotNull(
                                            entry.uploader?.takeIf { it.isNotBlank() },
                                            entry.durationSec.takeIf { it > 0L }?.let { formatEta(it) }
                                        ).joinToString(" • ")
                                        if (meta.isNotBlank()) {
                                            Text(meta, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // Batch Multi-URL Tab
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = StudioSurface),
                            border = BorderStroke(1.dp, StudioOutline),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(
                                    text = "Multi-Website Batch URL Queue",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Paste multiple video or audio URLs across YouTube, Facebook, Instagram, TikTok, Vimeo, X, Reddit, or direct links (one URL per line). Duplicate links are skipped automatically.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                                OutlinedTextField(
                                    value = batchUrlsInput,
                                    onValueChange = onBatchUrlsChange,
                                    placeholder = {
                                        Text(
                                            "https://youtube.com/watch?v=...\nhttps://vimeo.com/...\nhttps://instagram.com/reel/...",
                                            color = TextMuted
                                        )
                                    },
                                    minLines = 6,
                                    maxLines = 12,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("batch_urls_input")
                                )
                                val parsedCount = batchUrlsInput.lines()
                                    .map { it.trim() }
                                    .filter { it.startsWith("http://", true) || it.startsWith("https://", true) }
                                    .distinct().size
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    OutlinedButton(
                                        onClick = {
                                            val clip = clipboard.getText()?.text.orEmpty()
                                            if (clip.isNotBlank()) {
                                                val merged = if (batchUrlsInput.isBlank()) clip else "$batchUrlsInput\n$clip"
                                                onBatchUrlsChange(merged)
                                            }
                                        },
                                        modifier = Modifier.weight(1f).height(48.dp)
                                    ) {
                                        Icon(Icons.Filled.ContentPaste, contentDescription = "Paste URLs", modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Append Clip")
                                    }
                                    Button(
                                        onClick = { onEnqueueBatch(selectedMode, selectedHeight, selectedAudioFmt) },
                                        enabled = parsedCount > 0,
                                        colors = ButtonDefaults.buttonColors(containerColor = FacebookBlue),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("batch_enqueue_button")
                                    ) {
                                        Icon(Icons.Filled.Download, contentDescription = "Queue Batch", modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Queue ($parsedCount)")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
