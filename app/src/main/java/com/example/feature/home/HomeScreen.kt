package com.example.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.Formatters
import com.example.domain.model.DestinationRuntime
import com.example.domain.model.EngineHealth
import com.example.domain.model.EnginePreferences
import com.example.domain.model.LoopMode
import com.example.domain.model.VideoSource
import com.example.feature.common.BandwidthBudgetCard
import com.example.feature.common.DestinationStateBadge
import com.example.feature.common.LivePulseBadge
import com.example.feature.common.PlatformBadge
import com.example.feature.common.TelemetryStatTile
import com.example.ui.theme.BroadcastCrimson
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun HomeScreen(
    health: EngineHealth,
    preferences: EnginePreferences,
    activeQueue: List<VideoSource>,
    runtimes: List<DestinationRuntime>,
    onLoopModeChange: (LoopMode) -> Unit,
    onStartAllEnabled: () -> Unit,
    onStopAll: () -> Unit,
    onStartDestination: (String) -> Unit,
    onStopDestination: (String) -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenPreview: () -> Unit,
    onOpenDestinations: () -> Unit,
    onOpenDashboard: () -> Unit,
    onOpenEncoderSettings: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Broadcast Studio Hero Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(1.dp, StudioOutline)
                ) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Image(
                            painter = painterResource(id = R.drawable.img_studio_banner),
                            contentDescription = "LoopCast Live studio backdrop",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(168.dp)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(168.dp)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            Color.Black.copy(alpha = 0.25f),
                                            StudioSurface.copy(alpha = 0.94f)
                                        )
                                    )
                                )
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "LOOPCAST LIVE",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = ElectricCyan
                                    )
                                    Text(
                                        text = "Multi-Stream Studio",
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = TextPrimary
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    LivePulseBadge(
                                        isLive = health.activeDestinationCount > 0,
                                        label = if (health.activeDestinationCount > 0) {
                                            "${health.activeDestinationCount} LIVE"
                                        } else {
                                            "STANDBY"
                                        }
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    IconButton(
                                        onClick = onOpenAppSettings,
                                        modifier = Modifier.testTag("home_settings_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Settings,
                                            contentDescription = "App Settings",
                                            tint = TextPrimary
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = onStartAllEnabled,
                                    enabled = activeQueue.isNotEmpty() && runtimes.any { it.destination.enabled && !it.state.isActive },
                                    colors = ButtonDefaults.buttonColors(containerColor = BroadcastCrimson),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("home_start_all_button")
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Go Live")
                                }
                                OutlinedButton(
                                    onClick = if (health.activeDestinationCount > 0) onStopAll else onOpenDashboard,
                                    border = BorderStroke(1.dp, StudioOutline),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("home_monitor_or_stop_button")
                                ) {
                                    Icon(
                                        imageVector = if (health.activeDestinationCount > 0) Icons.Default.Stop else Icons.Default.AllInclusive,
                                        contentDescription = null,
                                        tint = if (health.activeDestinationCount > 0) BroadcastCrimson else ElectricCyan
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (health.activeDestinationCount > 0) "Stop All" else "Live Monitor",
                                        color = TextPrimary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Telemetry Quick Row
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TelemetryStatTile(
                        label = "Duration",
                        value = Formatters.formatLiveDuration(health.totalLiveDurationMs),
                        accent = if (health.activeDestinationCount > 0) BroadcastCrimson else TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    TelemetryStatTile(
                        label = "Loop Cycle",
                        value = if (health.currentLoopIteration > 0) "#${health.currentLoopIteration}" else "Ready",
                        accent = ElectricCyan,
                        modifier = Modifier.weight(1f)
                    )
                    TelemetryStatTile(
                        label = "Total TX",
                        value = Formatters.formatBitrateKbps(health.actualTotalOutputKbps),
                        accent = StatusConnectedGreen,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 3. Active Video Loop Source Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                    border = BorderStroke(1.dp, StudioOutline)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Loop Source",
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = preferences.defaultLoopMode == LoopMode.SINGLE_VIDEO,
                                    onClick = { onLoopModeChange(LoopMode.SINGLE_VIDEO) },
                                    label = { Text("Single") },
                                    modifier = Modifier.testTag("home_loop_single_chip")
                                )
                                FilterChip(
                                    selected = preferences.defaultLoopMode == LoopMode.PLAYLIST_INFINITE,
                                    onClick = { onLoopModeChange(LoopMode.PLAYLIST_INFINITE) },
                                    label = { Text("Playlist") },
                                    modifier = Modifier.testTag("home_loop_playlist_chip")
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        if (activeQueue.isEmpty()) {
                            Text(
                                text = "No video selected yet. Pick a local video or import a direct media URL to begin infinite looping.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary
                            )
                        } else {
                            val current = activeQueue.first()
                            Text(
                                text = current.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = ElectricCyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "${activeQueue.size} video(s) queued • ${current.resolutionLabel} • ${current.fps} FPS • ${Formatters.formatDurationMs(current.durationMs)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                onClick = onOpenLibrary,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("home_library_button")
                            ) {
                                Icon(Icons.Default.VideoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Videos")
                            }
                            FilledTonalButton(
                                onClick = onOpenPlaylists,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("home_playlists_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Playlists")
                            }
                            FilledTonalButton(
                                onClick = onOpenPreview,
                                enabled = activeQueue.isNotEmpty(),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("home_preview_button")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Preview")
                            }
                        }
                    }
                }
            }

            // 4. Bandwidth Budget Card
            item {
                BandwidthBudgetCard(
                    requiredKbps = health.estimatedRequiredKbps,
                    measuredCapacityKbps = health.measuredUploadCapacityKbps,
                    actualOutputKbps = health.actualTotalOutputKbps,
                    isSufficient = health.isBandwidthSufficient
                )
            }

            // 5. Independent Destination Quick Controls
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Streaming Destinations",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                    OutlinedButton(
                        onClick = onOpenDestinations,
                        modifier = Modifier.testTag("home_manage_destinations_button")
                    ) {
                        Text("Manage")
                    }
                }
            }

            if (runtimes.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                        border = BorderStroke(1.dp, StudioOutline)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "No destinations configured",
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Add YouTube Live, Facebook Live, or a Custom RTMP/RTMPS endpoint to stream independently.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(
                                onClick = onOpenDestinations,
                                modifier = Modifier.testTag("home_add_destination_cta")
                            ) {
                                Text("Configure Destinations")
                            }
                        }
                    }
                }
            } else {
                items(runtimes, key = { it.destination.id }) { runtime ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = StudioSurfaceVariant,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, StudioOutline)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                PlatformBadge(type = runtime.destination.type)
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = runtime.destination.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${runtime.destination.encodingProfile.resolutionLabel} • ${Formatters.formatBitrateKbps(runtime.stats.actualBitrateKbps)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                DestinationStateBadge(state = runtime.state)
                                if (runtime.state.isActive) {
                                    FilledTonalButton(
                                        onClick = { onStopDestination(runtime.destination.id) },
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = BroadcastCrimson.copy(alpha = 0.2f),
                                            contentColor = BroadcastCrimson
                                        ),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("home_stop_dest_${runtime.destination.id}")
                                    ) {
                                        Text("Stop")
                                    }
                                } else {
                                    Button(
                                        onClick = { onStartDestination(runtime.destination.id) },
                                        enabled = activeQueue.isNotEmpty(),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("home_start_dest_${runtime.destination.id}")
                                    ) {
                                        Text("Start")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 6. Tools Row (Encoder Settings & History)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenEncoderSettings,
                        border = BorderStroke(1.dp, StudioOutline),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("home_encoder_settings_button")
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Encoder", color = TextPrimary)
                    }
                    OutlinedButton(
                        onClick = onOpenHistory,
                        border = BorderStroke(1.dp, StudioOutline),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("home_history_button")
                    ) {
                        Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("History", color = TextPrimary)
                    }
                }
            }
        }
    }
}
