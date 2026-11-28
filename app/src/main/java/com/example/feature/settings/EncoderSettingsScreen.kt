package com.example.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.EncodingProfile
import com.example.domain.model.ResolutionPreset
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EncoderSettingsScreen(
    currentProfile: EncodingProfile,
    onSaveProfile: (EncodingProfile) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var preset by remember(currentProfile) { mutableStateOf(currentProfile.preset) }
    var fps by remember(currentProfile) { mutableIntStateOf(currentProfile.fps) }
    var videoBitrate by remember(currentProfile) { mutableFloatStateOf(currentProfile.videoBitrateKbps.toFloat()) }
    var audioBitrate by remember(currentProfile) { mutableIntStateOf(currentProfile.audioBitrateKbps) }
    var keyframeSec by remember(currentProfile) { mutableIntStateOf(currentProfile.keyframeIntervalSec) }
    var cbrMode by remember(currentProfile) { mutableStateOf(currentProfile.cbrMode) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = StudioBackground,
        topBar = {
            TopAppBar(
                title = { Text("Encoder Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("encoder_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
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
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                    border = BorderStroke(1.dp, StudioOutline)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Shared Video Pipeline (H.264/AVC)", style = MaterialTheme.typography.titleMedium, color = ElectricCyan)
                        Text("Resolution Preset", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(ResolutionPreset.P480, ResolutionPreset.P720, ResolutionPreset.P1080).forEach { p ->
                                FilterChip(
                                    selected = preset == p,
                                    onClick = {
                                        preset = p
                                        videoBitrate = p.recommendedBitrateKbps.toFloat()
                                    },
                                    label = { Text("${p.label} (${p.width}x${p.height})") }
                                )
                            }
                        }

                        Text("Frame Rate", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = fps == 30, onClick = { fps = 30 }, label = { Text("30 FPS") })
                            FilterChip(selected = fps == 60, onClick = { fps = 60 }, label = { Text("60 FPS") })
                        }

                        Text(
                            text = "Target Video Bitrate: ${videoBitrate.toInt()} kbps",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary
                        )
                        Slider(
                            value = videoBitrate,
                            onValueChange = { videoBitrate = it },
                            valueRange = 800f..10000f,
                            steps = 17
                        )

                        Text("Keyframe Interval (GOP)", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1, 2, 3, 4).forEach { sec ->
                                FilterChip(
                                    selected = keyframeSec == sec,
                                    onClick = { keyframeSec = sec },
                                    label = { Text("${sec}s") }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Constant Bitrate (CBR)", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                            Switch(checked = cbrMode, onCheckedChange = { cbrMode = it })
                        }
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                    border = BorderStroke(1.dp, StudioOutline)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Audio Encoder (AAC-LC • 44.1kHz Stereo)", style = MaterialTheme.typography.titleMedium, color = ElectricCyan)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(64, 96, 128, 192).forEach { br ->
                                FilterChip(
                                    selected = audioBitrate == br,
                                    onClick = { audioBitrate = br },
                                    label = { Text("$br kbps") }
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = {
                        onSaveProfile(
                            EncodingProfile(
                                preset = preset,
                                width = preset.width,
                                height = preset.height,
                                fps = fps,
                                videoBitrateKbps = videoBitrate.toInt(),
                                audioBitrateKbps = audioBitrate,
                                keyframeIntervalSec = keyframeSec,
                                cbrMode = cbrMode
                            )
                        )
                        onBack()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("encoder_save_button")
                ) {
                    Text("Save Default Encoder Profile")
                }
            }
        }
    }
}
