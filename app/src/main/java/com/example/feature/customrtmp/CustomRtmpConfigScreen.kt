package com.example.feature.customrtmp

import androidx.compose.runtime.Composable
import com.example.domain.model.DestinationType
import com.example.domain.model.EncodingProfile
import com.example.domain.model.StreamDestination
import com.example.feature.common.ConnectionTestUiState
import com.example.feature.destinations.DestinationConfigForm
import com.example.streamingengine.destination.ValidationIssue

@Composable
fun CustomRtmpConfigScreen(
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
    onBack: () -> Unit
) {
    DestinationConfigForm(
        title = "Custom RTMP / RTMPS",
        guidanceBanner = "Configure any compatible RTMP or TLS-encrypted RTMPS server (e.g. Nginx-RTMP, SRS, MediaMTX, Twitch, Kick, or custom studio ingest).",
        serverUrlHint = "rtmp:// or rtmps://",
        destinationType = existingDestination?.type ?: DestinationType.CUSTOM_RTMP,
        allowTypeToggleBetweenRtmpAndRtmps = true,
        existingDestination = existingDestination,
        defaultProfile = defaultProfile,
        testState = testState,
        validateConfig = validateConfig,
        onTestConnection = onTestConnection,
        onSave = onSave,
        onBack = onBack
    )
}
