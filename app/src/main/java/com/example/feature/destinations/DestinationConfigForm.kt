package com.example.feature.destinations

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.domain.model.DestinationType
import com.example.domain.model.EncodingProfile
import com.example.domain.model.ResolutionPreset
import com.example.domain.model.StreamDestination
import com.example.feature.common.ConnectionTestUiState
import com.example.streamingengine.destination.ValidationIssue
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusErrorRose
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DestinationConfigForm(
    title: String,
    guidanceBanner: String,
    serverUrlHint: String,
    destinationType: DestinationType,
    allowTypeToggleBetweenRtmpAndRtmps: Boolean = false,
    existingDestination: StreamDestination?,
    defaultProfile: EncodingProfile,
    testState: ConnectionTestUiState,
    validateConfig: (DestinationType, String, Boolean, EncodingProfile) -> List<ValidationIssue>,
    onTestConnection: (DestinationType, String?, String, String) -> Unit,
    onSave: (
        id: String?,
        type: DestinationType,
        displayName: String,
        serverUrl: String,
        plainStreamKey: String?,
        profile: EncodingProfile,
        enabled: Boolean
    ) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedType by remember(existingDestination) {
        mutableStateOf(existingDestination?.type ?: destinationType)
    }
    var displayName by remember(existingDestination) {
        mutableStateOf(existingDestination?.displayName ?: destinationType.label)
    }
    var serverUrl by remember(existingDestination) {
        mutableStateOf(existingDestination?.serverUrl.orEmpty())
    }
    var plainStreamKey by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var enabled by remember(existingDestination) {
        mutableStateOf(existingDestination?.enabled ?: true)
    }

    val initialProfile = existingDestination?.encodingProfile ?: defaultProfile
    var preset by remember(existingDestination) { mutableStateOf(initialProfile.preset) }
    var fps by remember(existingDestination) { mutableIntStateOf(initialProfile.fps) }
    var videoBitrateKbps by remember(existingDestination) {
        mutableFloatStateOf(initialProfile.videoBitrateKbps.toFloat())
    }
    var audioBitrateKbps by remember(existingDestination) {
        mutableIntStateOf(initialProfile.audioBitrateKbps)
    }
    var keyframeSec by remember(existingDestination) {
        mutableIntStateOf(initialProfile.keyframeIntervalSec)
    }

    val currentProfile = EncodingProfile(
        preset = preset,
        width = preset.width,
        height = preset.height,
        fps = fps,
        videoBitrateKbps = videoBitrateKbps.toInt(),
        audioBitrateKbps = audioBitrateKbps,
        keyframeIntervalSec = keyframeSec,
        cbrMode = true
    )

    val hasKey = plainStreamKey.isNotBlank() || existingDestination?.encryptedStreamKey?.isNotBlank() == true
    val validationIssues = validateConfig(selectedType, serverUrl, hasKey, currentProfile)
    val hasBlockingErrors = validationIssues.any { it.isBlocking } || displayName.isBlank()

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = StudioBackground,
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("config_back_button")) {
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
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                        Text(
                            text = guidanceBanner,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }

                if (allowTypeToggleBetweenRtmpAndRtmps) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = selectedType == DestinationType.CUSTOM_RTMP,
                            onClick = { selectedType = DestinationType.CUSTOM_RTMP },
                            label = { Text("RTMP (TCP)") }
                        )
                        FilterChip(
                            selected = selectedType == DestinationType.CUSTOM_RTMPS,
                            onClick = { selectedType = DestinationType.CUSTOM_RTMPS },
                            label = { Text("RTMPS (TLS)") }
                        )
                    }
                }

                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text("Destination Display Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("config_display_name_input")
                )

                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = { Text("Server URL ($serverUrlHint)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("config_server_url_input")
                )

                OutlinedTextField(
                    value = plainStreamKey,
                    onValueChange = { plainStreamKey = it },
                    label = {
                        Text(
                            if (existingDestination != null) {
                                "Stream Key (leave blank to keep ${existingDestination.maskedStreamKey})"
                            } else {
                                "Stream Key (Encrypted in Android Keystore)"
                            }
                        )
                    },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                imageVector = if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showKey) "Hide stream key" else "Reveal stream key"
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("config_stream_key_input")
                )

                // Encoding Profile Section
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                    border = BorderStroke(1.dp, StudioOutline)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Output Quality Profile", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(ResolutionPreset.P480, ResolutionPreset.P720, ResolutionPreset.P1080).forEach { p ->
                                FilterChip(
                                    selected = preset == p,
                                    onClick = {
                                        preset = p
                                        videoBitrateKbps = p.recommendedBitrateKbps.toFloat()
                                    },
                                    label = { Text(p.label) }
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Frame Rate:", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            FilterChip(selected = fps == 30, onClick = { fps = 30 }, label = { Text("30 FPS") })
                            FilterChip(selected = fps == 60, onClick = { fps = 60 }, label = { Text("60 FPS") })
                        }

                        Text(
                            text = "Video Bitrate (CBR): ${videoBitrateKbps.toInt()} kbps",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary
                        )
                        Slider(
                            value = videoBitrateKbps,
                            onValueChange = { videoBitrateKbps = it },
                            valueRange = 800f..10000f,
                            steps = 17
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Audio AAC-LC:", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            listOf(96, 128, 192).forEach { br ->
                                FilterChip(
                                    selected = audioBitrateKbps == br,
                                    onClick = { audioBitrateKbps = br },
                                    label = { Text("${br}k") }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Enable for Master Go Live", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                            Switch(checked = enabled, onCheckedChange = { enabled = it })
                        }
                    }
                }

                // Validation Issues
                if (validationIssues.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        validationIssues.forEach { issue ->
                            val color = if (issue.isBlocking) StatusErrorRose else StatusWarningAmber
                            Surface(
                                color = color.copy(alpha = 0.12f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, color.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (issue.isBlocking) Icons.Default.ErrorOutline else Icons.Default.WarningAmber,
                                        contentDescription = null,
                                        tint = color,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(issue.message, style = MaterialTheme.typography.bodySmall, color = color)
                                }
                            }
                        }
                    }
                }

                // Test Connection Result
                when (testState) {
                    ConnectionTestUiState.Idle -> Unit
                    ConnectionTestUiState.Testing -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = ElectricCyan)
                            Text("Testing RTMP/RTMPS handshake & publish...", style = MaterialTheme.typography.bodySmall, color = ElectricCyan)
                        }
                    }
                    is ConnectionTestUiState.Result -> {
                        Surface(
                            color = StatusConnectedGreen.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, StatusConnectedGreen.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = StatusConnectedGreen)
                                Text(
                                    text = "Connected (${testState.testResult.latencyMs}ms): ${testState.testResult.serverDetails}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StatusConnectedGreen
                                )
                            }
                        }
                    }
                    is ConnectionTestUiState.Error -> {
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
                                Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = StatusErrorRose)
                                Text(testState.message, style = MaterialTheme.typography.bodySmall, color = StatusErrorRose)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onTestConnection(selectedType, existingDestination?.id, serverUrl, plainStreamKey)
                        },
                        enabled = serverUrl.isNotBlank() && hasKey && testState !is ConnectionTestUiState.Testing,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("config_test_connection_button")
                    ) {
                        Text("Test Connection")
                    }
                    Button(
                        onClick = {
                            onSave(
                                existingDestination?.id,
                                selectedType,
                                displayName,
                                serverUrl,
                                plainStreamKey.takeIf { it.isNotBlank() },
                                currentProfile,
                                enabled
                            )
                        },
                        enabled = !hasBlockingErrors,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("config_save_button")
                    ) {
                        Text("Save Destination")
                    }
                }
            }
        }
    }
}
