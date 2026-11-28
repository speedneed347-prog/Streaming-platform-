package com.example.feature.common

import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.example.core.common.Formatters
import com.example.domain.model.DestinationState
import com.example.domain.model.DestinationType
import com.example.domain.model.LoopMode
import com.example.domain.model.VideoSource
import com.example.ui.theme.BroadcastCrimson
import com.example.ui.theme.CustomRtmpAccent
import com.example.ui.theme.CustomRtmpSoft
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.FacebookBlue
import com.example.ui.theme.FacebookBlueSoft
import com.example.ui.theme.StatusConnectedContainer
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusErrorContainer
import com.example.ui.theme.StatusErrorRose
import com.example.ui.theme.StatusOfflineSlate
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.StatusWarningContainer
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.YouTubeRed
import com.example.ui.theme.YouTubeRedSoft

@Composable
fun LivePulseBadge(
    isLive: Boolean,
    label: String = if (isLive) "LIVE" else "OFFLINE",
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "live_pulse")
    val pulseAlpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(750),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )
    val bgColor = if (isLive) BroadcastCrimson else StatusOfflineSlate.copy(alpha = 0.25f)
    val dotColor = if (isLive) TextPrimary else StatusOfflineSlate
    val textColor = if (isLive) TextPrimary else TextSecondary

    Surface(
        modifier = modifier,
        color = bgColor,
        shape = RoundedCornerShape(6.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .alpha(if (isLive) pulseAlpha else 1f)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = textColor,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun DestinationStateBadge(state: DestinationState, modifier: Modifier = Modifier) {
    val (bg, fg, text) = when (state) {
        DestinationState.STREAMING -> Triple(BroadcastCrimson, TextPrimary, "LIVE")
        DestinationState.CONNECTED -> Triple(StatusConnectedContainer, StatusConnectedGreen, "CONNECTED")
        DestinationState.CONNECTING -> Triple(StatusWarningContainer, StatusWarningAmber, "CONNECTING")
        DestinationState.RECONNECTING -> Triple(StatusWarningContainer, StatusWarningAmber, "RECONNECTING")
        DestinationState.FAILED -> Triple(StatusErrorContainer, StatusErrorRose, "FAILED")
        DestinationState.STOPPING -> Triple(StudioSurfaceElevated, TextSecondary, "STOPPING")
        DestinationState.DISCONNECTED -> Triple(StudioSurfaceElevated, TextSecondary, "OFFLINE")
    }
    val animatedBg by animateColorAsState(bg, label = "state_bg")
    Surface(
        modifier = modifier,
        color = animatedBg,
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = text,
            color = fg,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

fun platformVisuals(type: DestinationType): Triple<Color, Color, ImageVector> = when (type) {
    DestinationType.YOUTUBE_LIVE -> Triple(YouTubeRed, YouTubeRedSoft, Icons.Default.LiveTv)
    DestinationType.FACEBOOK_LIVE -> Triple(FacebookBlue, FacebookBlueSoft, Icons.Default.Public)
    DestinationType.CUSTOM_RTMP -> Triple(CustomRtmpAccent, CustomRtmpSoft, Icons.Default.Cast)
    DestinationType.CUSTOM_RTMPS -> Triple(ElectricCyan, Color(0xFF0A323D), Icons.Default.Security)
}

@Composable
fun PlatformBadge(type: DestinationType, modifier: Modifier = Modifier) {
    val (accent, softBg, icon) = platformVisuals(type)
    Surface(
        modifier = modifier,
        color = softBg,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = type.label,
                tint = accent,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = type.label,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun TelemetryStatTile(
    label: String,
    value: String,
    accent: Color = TextPrimary,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = StudioSurfaceVariant,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, StudioOutline.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge.copy(fontFamily = MaterialTheme.typography.labelMedium.fontFamily),
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun BandwidthBudgetCard(
    requiredKbps: Int,
    measuredCapacityKbps: Int,
    actualOutputKbps: Int,
    isSufficient: Boolean,
    modifier: Modifier = Modifier
) {
    val ratio = if (measuredCapacityKbps > 0) {
        (requiredKbps.toFloat() / measuredCapacityKbps.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val indicatorColor = when {
        !isSufficient -> StatusErrorRose
        ratio > 0.75f -> StatusWarningAmber
        else -> StatusConnectedGreen
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
        border = BorderStroke(1.dp, if (isSufficient) StudioOutline else StatusErrorRose.copy(alpha = 0.6f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Upload Bandwidth Budget",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary
                )
                Text(
                    text = if (measuredCapacityKbps > 0) {
                        "${Formatters.formatBitrateKbps(requiredKbps)} / ${Formatters.formatBitrateKbps(measuredCapacityKbps)}"
                    } else {
                        "Req: ${Formatters.formatBitrateKbps(requiredKbps)}"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = indicatorColor
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { if (measuredCapacityKbps > 0) ratio else 0.15f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = indicatorColor,
                trackColor = StudioSurfaceElevated
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Actual TX: ${Formatters.formatBitrateKbps(actualOutputKbps)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                if (!isSufficient) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = "Low upload bandwidth",
                            tint = StatusWarningAmber,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Insufficient upload headroom",
                            style = MaterialTheme.typography.bodySmall,
                            color = StatusWarningAmber
                        )
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
fun Media3LoopPreviewPlayer(
    sources: List<VideoSource>,
    loopMode: LoopMode,
    muted: Boolean = true,
    useController: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            volume = if (muted) 0f else 1f
            playWhenReady = true
        }
    }

    LaunchedEffect(sources, loopMode, muted) {
        player.volume = if (muted) 0f else 1f
        player.repeatMode = when (loopMode) {
            LoopMode.SINGLE_VIDEO -> Player.REPEAT_MODE_ONE
            LoopMode.PLAYLIST_INFINITE -> Player.REPEAT_MODE_ALL
        }
        val mediaItems = sources.map { MediaItem.fromUri(Uri.parse(it.uriString)) }
        if (mediaItems.isNotEmpty()) {
            player.setMediaItems(mediaItems, true)
            player.prepare()
            player.playWhenReady = true
        } else {
            player.stop()
            player.clearMediaItems()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            player.release()
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black)
    ) {
        if (sources.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Select a video or playlist to preview loop",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            }
        } else {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = player
                        this.useController = useController
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                },
                update = { view ->
                    view.player = player
                    view.useController = useController
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
