package com.example.feature.library

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.core.common.Formatters
import com.example.domain.model.PlaylistWithVideos
import com.example.domain.model.VideoSource
import com.example.feature.common.ImportStatus
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusErrorRose
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.io.File

@Composable
fun LibraryScreen(
    videos: List<VideoSource>,
    playlists: List<PlaylistWithVideos>,
    activeSingleVideoId: String?,
    importStatus: ImportStatus,
    onImportLocalVideos: (List<Uri>, Boolean) -> Unit,
    onImportRemoteUrl: (String) -> Unit,
    onClearImportStatus: () -> Unit,
    onSelectForSingleLoop: (String) -> Unit,
    onPreviewVideo: (String) -> Unit,
    onAddToPlaylist: (String, String) -> Unit,
    onDeleteVideo: (String) -> Unit,
    onOpenPlaylists: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showUrlDialog by remember { mutableStateOf(false) }
    var remoteUrlInput by remember { mutableStateOf("") }

    // Zero-permission Android Photo Picker (multi-select video)
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 10)
    ) { uris ->
        if (uris.isNotEmpty()) {
            onImportLocalVideos(uris, true)
        }
    }

    // Storage Access Framework persistent video picker
    val safPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onImportLocalVideos(uris, true)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBackground),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Video Library",
                            style = MaterialTheme.typography.headlineSmall,
                            color = TextPrimary
                        )
                        Text(
                            text = "${videos.size} source${if (videos.size == 1) "" else "s"} ready for loop broadcast",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenPlaylists,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("library_open_playlists_button")
                    ) {
                        Text("Playlists (${playlists.size})")
                    }
                }
            }

            // Import Actions Row
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("library_photo_picker_button")
                    ) {
                        Icon(Icons.Default.VideoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Pick Video")
                    }
                    FilledTonalButton(
                        onClick = { safPickerLauncher.launch(arrayOf("video/*")) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("library_saf_picker_button")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Files")
                    }
                    OutlinedButton(
                        onClick = { showUrlDialog = true },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("library_import_url_button")
                    ) {
                        Icon(Icons.Default.AddLink, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("URL")
                    }
                }
            }

            if (importStatus !is ImportStatus.Idle) {
                item {
                    val (bg, fg, text) = when (importStatus) {
                        is ImportStatus.InProgress -> Triple(StudioSurfaceVariant, ElectricCyan, importStatus.message)
                        is ImportStatus.Success -> Triple(StudioSurfaceVariant, StatusConnectedGreen, importStatus.message)
                        is ImportStatus.Error -> Triple(StudioSurfaceVariant, StatusErrorRose, importStatus.message)
                        ImportStatus.Idle -> Triple(StudioSurfaceVariant, TextPrimary, "")
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = bg,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, fg.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (importStatus is ImportStatus.InProgress) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = fg
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                }
                                Text(text = text, style = MaterialTheme.typography.bodyMedium, color = fg)
                            }
                            if (importStatus !is ImportStatus.InProgress) {
                                TextButton(onClick = onClearImportStatus) {
                                    Text("Dismiss")
                                }
                            }
                        }
                    }
                }
            }

            if (videos.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                        border = BorderStroke(1.dp, StudioOutline)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Default.AllInclusive,
                                contentDescription = null,
                                tint = ElectricCyan,
                                modifier = Modifier.size(44.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "Your Broadcast Library is Empty",
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Use Android Photo Picker, Files (SAF), or direct HTTPS media URLs to load videos for infinite looping.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                    }
                }
            } else {
                items(videos, key = { it.id }) { video ->
                    VideoSourceCard(
                        video = video,
                        isSelectedForLoop = video.id == activeSingleVideoId,
                        playlists = playlists,
                        onSelectForLoop = { onSelectForSingleLoop(video.id) },
                        onPreview = { onPreviewVideo(video.id) },
                        onAddToPlaylist = { playlistId -> onAddToPlaylist(playlistId, video.id) },
                        onDelete = { onDeleteVideo(video.id) }
                    )
                }
            }
        }
    }

    if (showUrlDialog) {
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            title = { Text("Import Direct Media URL") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Enter a direct HTTP/HTTPS video file or HLS stream URL (e.g. .mp4, .mov, .m3u8). Webpage links are rejected.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    OutlinedTextField(
                        value = remoteUrlInput,
                        onValueChange = { remoteUrlInput = it },
                        label = { Text("https://example.com/loop.mp4") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("import_url_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onImportRemoteUrl(remoteUrlInput)
                        showUrlDialog = false
                        remoteUrlInput = ""
                    },
                    enabled = remoteUrlInput.isNotBlank(),
                    modifier = Modifier.testTag("import_url_confirm_button")
                ) {
                    Text("Validate & Add")
                }
            },
            dismissButton = {
                TextButton(onClick = { showUrlDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun VideoSourceCard(
    video: VideoSource,
    isSelectedForLoop: Boolean,
    playlists: List<PlaylistWithVideos>,
    onSelectForLoop: () -> Unit,
    onPreview: () -> Unit,
    onAddToPlaylist: (String) -> Unit,
    onDelete: () -> Unit
) {
    var showPlaylistMenu by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
        border = BorderStroke(
            width = if (isSelectedForLoop) 1.5.dp else 1.dp,
            color = if (isSelectedForLoop) ElectricCyan else StudioOutline
        )
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 96.dp, height = 60.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(StudioSurfaceElevated),
                    contentAlignment = Alignment.Center
                ) {
                    if (video.thumbnailPath != null && File(video.thumbnailPath).exists()) {
                        AsyncImage(
                            model = File(video.thumbnailPath),
                            contentDescription = "Thumbnail for ${video.title}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.PlayCircle,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = video.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "${video.resolutionLabel} • ${video.fps} FPS • ${Formatters.formatDurationMs(video.durationMs)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Text(
                        text = "${if (video.isRemote) "Remote HTTPS" else "Local"} • ${video.codec} • ${Formatters.formatBytes(video.fileSizeBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (video.isRemote) ElectricCyan else TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = onSelectForLoop,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("video_select_loop_${video.id}")
                ) {
                    if (isSelectedForLoop) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp), tint = ElectricCyan)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Active Loop")
                    } else {
                        Text("Use Loop")
                    }
                }
                OutlinedButton(
                    onClick = onPreview,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("video_preview_${video.id}")
                ) {
                    Text("Preview")
                }
                Box {
                    IconButton(
                        onClick = { showPlaylistMenu = true },
                        modifier = Modifier.testTag("video_add_to_playlist_${video.id}")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "Add to playlist", tint = TextPrimary)
                    }
                    DropdownMenu(
                        expanded = showPlaylistMenu,
                        onDismissRequest = { showPlaylistMenu = false }
                    ) {
                        if (playlists.isEmpty()) {
                            DropdownMenuItem(
                                text = { Text("Create a playlist first") },
                                onClick = { showPlaylistMenu = false },
                                enabled = false
                            )
                        } else {
                            playlists.forEach { pl ->
                                DropdownMenuItem(
                                    text = { Text("Add to ${pl.playlist.name}") },
                                    onClick = {
                                        onAddToPlaylist(pl.playlist.id)
                                        showPlaylistMenu = false
                                    }
                                )
                            }
                        }
                    }
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("video_delete_${video.id}")
                ) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Remove video", tint = StatusErrorRose)
                }
            }
        }
    }
}
