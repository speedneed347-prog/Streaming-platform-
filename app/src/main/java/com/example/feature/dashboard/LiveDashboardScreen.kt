package com.example.feature.dashboard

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
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.common.Formatters
import com.example.domain.model.DestinationRuntime
import com.example.domain.model.DestinationState
import com.example.domain.model.EngineHealth
import com.example.domain.model.ThermalLevel
import com.example.domain.model.VideoSource
import com.example.feature.common.BandwidthBudgetCard
import com.example.feature.common.DestinationStateBadge
import com.example.feature.common.LivePulseBadge
import com.example.feature.common.Media3LoopPreviewPlayer
import com.example.feature.common.PlatformBadge
import com.example.feature.common.TelemetryStatTile
import com.example.ui.theme.BroadcastCrimson
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusErrorRose
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun LiveDashboardScreen(
    health: EngineHealth,
    activeQueue: List<VideoSource>,
    runtimes: List<DestinationRuntime>,
    onStartDestination: (String) -> Unit,
    onStopDestination: (String) -> Unit,
    onReconnectDestination: (String) -> Unit,
    onStopAll: () -> Unit,
    onOpenEncoderSettings: () -> Unit,
    onOpenHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showStopAllConfirm by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBackground),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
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
                            text = "Multi-Stream Monitor",
                            style = MaterialTheme.typography.headlineSmall,
                            color = TextPrimary
                        )
                        Text(
                            text = "${health.activeDestinationCount} active • ${health.loopMode.name.replace('_', ' ')}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LivePulseBadge(isLive = health.activeDestinationCount > 0)
                        IconButton(onClick = onOpenEncoderSettings, modifier = Modifier.testTag("dashboard_encoder_button")) {
                            Icon(Icons.Default.Tune, contentDescription = "Encoder Settings", tint = TextPrimary)
                        }
                        IconButton(onClick = onOpenHistory, modifier = Modifier.testTag("dashboard_history_button")) {
                            Icon(Icons.Default.History, contentDescription = "Streaming History", tint = TextPrimary)
                        }
                    }
                }
            }

            // Shared Video Preview
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                    border = BorderStroke(1.dp, StudioOutline)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Media3LoopPreviewPlayer(
                            sources = activeQueue,
                            loopMode = health.loopMode,
                            muted = true,
                            useController = false
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = health.currentVideoTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Loop #${health.currentLoopIteration} • ${health.activeVideoCodec} + ${health.activeAudioCodec}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan
                                )
                            }
                            Text(
                                text = Formatters.formatLiveDuration(health.totalLiveDurationMs),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (health.activeDestinationCount > 0) BroadcastCrimson else TextSecondary
                            )
                        }
                    }
                }
            }

            if (!health.encoderError.isNullOrBlank()) {
                item {
                    Surface(
                        color = StatusErrorRose.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, StatusErrorRose.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.WarningAmber, contentDescription = null, tint = StatusErrorRose)
                            Text(health.encoderError, style = MaterialTheme.typography.bodySmall, color = StatusErrorRose)
                        }
                    }
                }
            }

            // System Telemetry Strip
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TelemetryStatTile(
                        label = "CPU",
                        value = Formatters.formatPercent(health.cpuUsagePercent),
                        accent = if (health.cpuUsagePercent > 80f) StatusWarningAmber else TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    TelemetryStatTile(
                        label = "RAM",
                        value = "${health.memoryUsedMb} MB",
                        modifier = Modifier.weight(1f)
                    )
                    TelemetryStatTile(
                        label = "Thermal",
                        value = health.thermalLevel.name,
                        accent = when (health.thermalLevel) {
                            ThermalLevel.NOMINAL -> StatusConnectedGreen
                            ThermalLevel.MODERATE -> StatusWarningAmber
                            else -> StatusErrorRose
                        },
                        modifier = Modifier.weight(1f)
                    )
                    TelemetryStatTile(
                        label = "Battery",
                        value = "${health.batteryPercent}%",
                        accent = if (!health.isCharging && health.batteryPercent <= 20) StatusWarningAmber else TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Bandwidth Budget
            item {
                BandwidthBudgetCard(
                    requiredKbps = health.estimatedRequiredKbps,
                    measuredCapacityKbps = health.measuredUploadCapacityKbps,
                    actualOutputKbps = health.actualTotalOutputKbps,
                    isSufficient = health.isBandwidthSufficient
                )
            }

            // Master Stop All Button
            if (health.activeDestinationCount > 0) {
                item {
                    Button(
                        onClick = { showStopAllConfirm = true },
                        colors = ButtonDefaults.buttonColors(containerColor = BroadcastCrimson),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("dashboard_stop_all_button")
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("STOP ALL DESTINATIONS (${health.activeDestinationCount})")
                    }
                }
            }

            // Per-Destination Telemetry Cards
            items(runtimes, key = { it.destination.id }) { runtime ->
                val dest = runtime.destination
                val stats = runtime.stats
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                    border = BorderStroke(
                        1.dp,
                        if (runtime.state == DestinationState.STREAMING) BroadcastCrimson.copy(alpha = 0.6f) else StudioOutline
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                PlatformBadge(type = dest.type)
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = dest.displayName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TextPrimary
                                )
                            }
                            DestinationStateBadge(state = runtime.state)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TelemetryStatTile(
                                label = "Duration",
                                value = Formatters.formatLiveDuration(stats.liveDurationMs),
                                modifier = Modifier.weight(1f)
                            )
                            TelemetryStatTile(
                                label = "Bitrate",
                                value = Formatters.formatBitrateKbps(stats.actualBitrateKbps),
                                accent = if (runtime.state == DestinationState.STREAMING) StatusConnectedGreen else TextSecondary,
                                modifier = Modifier.weight(1f)
                            )
                            TelemetryStatTile(
                                label = "Latency",
                                value = "${stats.latencyMs} ms",
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${dest.encodingProfile.resolutionLabel} @ ${dest.encodingProfile.fps}fps",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                            Text(
                                text = "Drops: ${stats.droppedPackets} • Reconnects: ${stats.reconnectCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (stats.droppedPackets > 0) StatusWarningAmber else TextSecondary
                            )
                        }

                        if (!stats.lastError.isNullOrBlank()) {
                            Surface(
                                color = StudioSurfaceElevated,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = stats.lastError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StatusErrorRose,
                                    modifier = Modifier.padding(8.dp)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (runtime.state.isActive) {
                                FilledTonalButton(
                                    onClick = { onStopDestination(dest.id) },
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = BroadcastCrimson.copy(alpha = 0.2f),
                                        contentColor = BroadcastCrimson
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("monitor_stop_${dest.id}")
                                ) {
                                    Text("Stop")
                                }
                            } else {
                                Button(
                                    onClick = { onStartDestination(dest.id) },
                                    enabled = activeQueue.isNotEmpty(),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("monitor_start_${dest.id}")
                                ) {
                                    Text("Start")
                                }
                            }
                            OutlinedButton(
                                onClick = { onReconnectDestination(dest.id) },
                                enabled = activeQueue.isNotEmpty(),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("monitor_reconnect_${dest.id}")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Reconnect")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showStopAllConfirm) {
        AlertDialog(
            onDismissRequest = { showStopAllConfirm = false },
            title = { Text("Stop All Live Streams?") },
            text = {
                Text("This will stop all ${health.activeDestinationCount} active RTMP/RTMPS outputs and shut down the shared hardware encoder.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onStopAll()
                        showStopAllConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BroadcastCrimson),
                    modifier = Modifier.testTag("confirm_stop_all_button")
                ) {
                    Text("Stop All")
                }
            },
            dismissButton = {
                TextButton(onClick = { showStopAllConfirm = false }) {
                    Text("Keep Streaming")
                }
            }
        )
    }
}
