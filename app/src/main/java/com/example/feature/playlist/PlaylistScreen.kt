package com.example.feature.playlist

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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.common.Formatters
import com.example.domain.model.PlaylistWithVideos
import com.example.domain.model.VideoSource
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.StatusErrorRose
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistScreen(
    playlists: List<PlaylistWithVideos>,
    libraryVideos: List<VideoSource>,
    activePlaylistId: String?,
    onBack: () -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onDeletePlaylist: (String) -> Unit,
    onSelectPlaylistForLoop: (String) -> Unit,
    onAddVideoToPlaylist: (String, String) -> Unit,
    onRemoveVideoFromPlaylist: (String, Int) -> Unit,
    onMoveVideoInPlaylist: (String, Int, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var addPickerPlaylistId by remember { mutableStateOf<String?>(null) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = StudioBackground,
        topBar = {
            TopAppBar(
                title = { Text("Playlist Manager") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("playlist_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showCreateDialog = true },
                        modifier = Modifier.testTag("playlist_create_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Create playlist", tint = ElectricCyan)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = StudioSurface,
                    titleContentColor = TextPrimary,
                    navigationIconContentColor = TextPrimary
                )
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (playlists.isEmpty()) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                            border = BorderStroke(1.dp, StudioOutline)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "No Infinite Playlists Yet",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TextPrimary
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Create playlists to loop multiple videos sequentially without black frames or audio glitches.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                                Spacer(modifier = Modifier.height(14.dp))
                                Button(
                                    onClick = { showCreateDialog = true },
                                    modifier = Modifier.testTag("playlist_empty_create_button")
                                ) {
                                    Text("Create Playlist")
                                }
                            }
                        }
                    }
                } else {
                    items(playlists, key = { it.playlist.id }) { pl ->
                        val isActive = pl.playlist.id == activePlaylistId
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                            border = BorderStroke(
                                width = if (isActive) 1.5.dp else 1.dp,
                                color = if (isActive) ElectricCyan else StudioOutline
                            )
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = pl.playlist.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${pl.videos.size} clips • Total ${Formatters.formatDurationMs(pl.totalDurationMs)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TextSecondary
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        FilledTonalButton(
                                            onClick = { onSelectPlaylistForLoop(pl.playlist.id) },
                                            modifier = Modifier
                                                .height(48.dp)
                                                .testTag("playlist_activate_${pl.playlist.id}")
                                        ) {
                                            if (isActive) {
                                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Active")
                                            } else {
                                                Text("Use Loop")
                                            }
                                        }
                                        IconButton(
                                            onClick = { onDeletePlaylist(pl.playlist.id) },
                                            modifier = Modifier.testTag("playlist_delete_${pl.playlist.id}")
                                        ) {
                                            Icon(Icons.Default.DeleteOutline, contentDescription = "Delete playlist", tint = StatusErrorRose)
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))
                                if (pl.videos.isEmpty()) {
                                    Text(
                                        text = "No videos in this playlist yet.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        pl.videos.forEachIndexed { idx, video ->
                                            Surface(
                                                color = StudioSurfaceElevated,
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = "${idx + 1}.",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = ElectricCyan,
                                                        modifier = Modifier.width(24.dp)
                                                    )
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = video.title,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            color = TextPrimary,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = "${video.resolutionLabel} • ${Formatters.formatDurationMs(video.durationMs)}",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = TextSecondary
                                                        )
                                                    }
                                                    IconButton(
                                                        onClick = { onMoveVideoInPlaylist(pl.playlist.id, idx, idx - 1) },
                                                        enabled = idx > 0
                                                    ) {
                                                        Icon(Icons.Default.ArrowUpward, contentDescription = "Move up")
                                                    }
                                                    IconButton(
                                                        onClick = { onMoveVideoInPlaylist(pl.playlist.id, idx, idx + 1) },
                                                        enabled = idx < pl.videos.lastIndex
                                                    ) {
                                                        Icon(Icons.Default.ArrowDownward, contentDescription = "Move down")
                                                    }
                                                    IconButton(
                                                        onClick = { onRemoveVideoFromPlaylist(pl.playlist.id, idx) }
                                                    ) {
                                                        Icon(Icons.Default.Close, contentDescription = "Remove from playlist", tint = StatusErrorRose)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))
                                TextButton(
                                    onClick = { addPickerPlaylistId = pl.playlist.id },
                                    modifier = Modifier.testTag("playlist_add_video_${pl.playlist.id}")
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Add Video from Library")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Create Playlist") },
            text = {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    label = { Text("Playlist Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("playlist_name_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCreatePlaylist(newPlaylistName)
                        newPlaylistName = ""
                        showCreateDialog = false
                    },
                    enabled = newPlaylistName.isNotBlank(),
                    modifier = Modifier.testTag("playlist_create_confirm_button")
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            }
        )
    }

    val targetPlaylistId = addPickerPlaylistId
    if (targetPlaylistId != null) {
        AlertDialog(
            onDismissRequest = { addPickerPlaylistId = null },
            title = { Text("Select Video to Add") },
            text = {
                if (libraryVideos.isEmpty()) {
                    Text("Your Video Library is empty. Import a video first.")
                } else {
                    LazyColumn(
                        modifier = Modifier.height(260.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(libraryVideos, key = { it.id }) { vid ->
                            Surface(
                                onClick = {
                                    onAddVideoToPlaylist(targetPlaylistId, vid.id)
                                    addPickerPlaylistId = null
                                },
                                color = StudioSurfaceElevated,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(vid.title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                    Text(
                                        "${vid.resolutionLabel} • ${Formatters.formatDurationMs(vid.durationMs)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { addPickerPlaylistId = null }) { Text("Close") }
            }
        )
    }
}
