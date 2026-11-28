package com.example.feature.destinations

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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.common.Formatters
import com.example.domain.model.DestinationRuntime
import com.example.domain.model.DestinationType
import com.example.feature.common.DestinationStateBadge
import com.example.feature.common.PlatformBadge
import com.example.ui.theme.BroadcastCrimson
import com.example.ui.theme.CustomRtmpAccent
import com.example.ui.theme.FacebookBlue
import com.example.ui.theme.StatusErrorRose
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.YouTubeRed

@Composable
fun DestinationsScreen(
    runtimes: List<DestinationRuntime>,
    hasActiveMedia: Boolean,
    onAddYouTube: () -> Unit,
    onAddFacebook: () -> Unit,
    onAddCustomRtmp: () -> Unit,
    onEditDestination: (DestinationType, String) -> Unit,
    onToggleEnabled: (String, Boolean) -> Unit,
    onStartDestination: (String) -> Unit,
    onStopDestination: (String) -> Unit,
    onReconnectDestination: (String) -> Unit,
    onDeleteDestination: (String) -> Unit,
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column {
                    Text(
                        text = "Streaming Destinations",
                        style = MaterialTheme.typography.headlineSmall,
                        color = TextPrimary
                    )
                    Text(
                        text = "Each platform runs an isolated RTMP/RTMPS worker with independent start, stop & reconnect.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }

            // Platform Quick-Add Strip
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onAddYouTube,
                        border = BorderStroke(1.dp, YouTubeRed.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("add_youtube_button")
                    ) {
                        Icon(Icons.Default.LiveTv, contentDescription = null, tint = YouTubeRed, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("YouTube", color = TextPrimary, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onAddFacebook,
                        border = BorderStroke(1.dp, FacebookBlue.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("add_facebook_button")
                    ) {
                        Icon(Icons.Default.Public, contentDescription = null, tint = FacebookBlue, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Facebook", color = TextPrimary, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onAddCustomRtmp,
                        border = BorderStroke(1.dp, CustomRtmpAccent.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("add_custom_rtmp_button")
                    ) {
                        Icon(Icons.Default.Cast, contentDescription = null, tint = CustomRtmpAccent, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("RTMP", color = TextPrimary, maxLines = 1)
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
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(36.dp))
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Add Your First Broadcast Destination",
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Enter your authorized Server URL and Stream Key from YouTube Studio, Facebook Live Producer, or any RTMP/RTMPS ingest server.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                    }
                }
            } else {
                items(runtimes, key = { it.destination.id }) { runtime ->
                    val dest = runtime.destination
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                        border = BorderStroke(1.dp, StudioOutline)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PlatformBadge(type = dest.type)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    DestinationStateBadge(state = runtime.state)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Switch(
                                        checked = dest.enabled,
                                        onCheckedChange = { onToggleEnabled(dest.id, it) },
                                        modifier = Modifier.testTag("dest_enable_switch_${dest.id}")
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = dest.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${dest.serverUrl} • Key ${dest.maskedStreamKey}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "${dest.encodingProfile.resolutionLabel} @ ${dest.encodingProfile.fps}fps • ${Formatters.formatBitrateKbps(dest.encodingProfile.videoBitrateKbps)} video + ${dest.encodingProfile.audioBitrateKbps}k audio",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )

                            if (!runtime.stats.lastError.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = runtime.stats.lastError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StatusErrorRose
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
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
                                            .testTag("dest_stop_${dest.id}")
                                    ) {
                                        Text("STOP")
                                    }
                                    OutlinedButton(
                                        onClick = { onReconnectDestination(dest.id) },
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("dest_reconnect_${dest.id}")
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = "Reconnect", modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Reconnect")
                                    }
                                } else {
                                    Button(
                                        onClick = { onStartDestination(dest.id) },
                                        enabled = hasActiveMedia,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("dest_start_${dest.id}")
                                    ) {
                                        Text("START")
                                    }
                                }

                                IconButton(
                                    onClick = { onEditDestination(dest.type, dest.id) },
                                    modifier = Modifier.testTag("dest_edit_${dest.id}")
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit destination", tint = TextPrimary)
                                }
                                IconButton(
                                    onClick = { onDeleteDestination(dest.id) },
                                    modifier = Modifier.testTag("dest_delete_${dest.id}")
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete destination", tint = StatusErrorRose)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
