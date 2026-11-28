package com.example.feature.youtube

import androidx.compose.runtime.Composable
import com.example.domain.model.DestinationType
import com.example.domain.model.EncodingProfile
import com.example.domain.model.StreamDestination
import com.example.feature.common.ConnectionTestUiState
import com.example.feature.destinations.DestinationConfigForm
import com.example.streamingengine.destination.ValidationIssue

@Composable
fun YouTubeConfigScreen(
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
        title = "YouTube Live Configuration",
        guidanceBanner = "Copy the Stream URL and Stream Key from YouTube Studio Live Control Room. Manage the final Go Live action inside YouTube Live Control Room.",
        serverUrlHint = "rtmp://... or rtmps://...",
        destinationType = DestinationType.YOUTUBE_LIVE,
        existingDestination = existingDestination,
        defaultProfile = defaultProfile,
        testState = testState,
        validateConfig = validateConfig,
        onTestConnection = onTestConnection,
        onSave = onSave,
        onBack = onBack
    )
}
