package com.example.streamingengine.destination

import com.example.core.common.UrlValidationResult
import com.example.core.common.UrlValidator
import com.example.domain.model.DestinationType
import com.example.domain.model.EncodingProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ValidationIssue(
    val message: String,
    val isBlocking: Boolean
)

interface StreamingPlatformAdapter {
    val type: DestinationType
    fun validateConfig(serverUrl: String, hasStreamKey: Boolean, profile: EncodingProfile): List<ValidationIssue>

    suspend fun testConnection(serverUrl: String, streamKey: String): RtmpTestResult = withContext(Dispatchers.IO) {
        val client = RtmpClient()
        client.testConnection(serverUrl, streamKey)
    }
}

class YouTubeLiveAdapter : StreamingPlatformAdapter {
    override val type: DestinationType = DestinationType.YOUTUBE_LIVE

    override fun validateConfig(
        serverUrl: String,
        hasStreamKey: Boolean,
        profile: EncodingProfile
    ): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()
        when (val urlCheck = UrlValidator.validateRtmpUrl(serverUrl)) {
            is UrlValidationResult.Invalid -> issues.add(ValidationIssue(urlCheck.reason, isBlocking = true))
            is UrlValidationResult.Valid -> Unit
        }
        if (!hasStreamKey) {
            issues.add(ValidationIssue("YouTube Studio Stream Key is required.", isBlocking = true))
        }
        if (profile.keyframeIntervalSec !in 1..4) {
            issues.add(ValidationIssue("YouTube Live requires a 2–4 second keyframe interval.", isBlocking = false))
        }
        if (profile.videoBitrateKbps > 12000) {
            issues.add(ValidationIssue("Bitrate exceeds typical 1080p60 YouTube ingest recommendations (9000 kbps).", isBlocking = false))
        }
        return issues
    }
}

class FacebookLiveAdapter : StreamingPlatformAdapter {
    override val type: DestinationType = DestinationType.FACEBOOK_LIVE

    override fun validateConfig(
        serverUrl: String,
        hasStreamKey: Boolean,
        profile: EncodingProfile
    ): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()
        when (val urlCheck = UrlValidator.validateRtmpUrl(serverUrl)) {
            is UrlValidationResult.Invalid -> issues.add(ValidationIssue(urlCheck.reason, isBlocking = true))
            is UrlValidationResult.Valid -> {
                if (!urlCheck.isTls) {
                    issues.add(
                        ValidationIssue(
                            "Facebook Live Producer typically requires encrypted RTMPS (rtmps://).",
                            isBlocking = false
                        )
                    )
                }
            }
        }
        if (!hasStreamKey) {
            issues.add(ValidationIssue("Facebook Live Producer Stream Key is required.", isBlocking = true))
        }
        if (profile.height > 1080 || profile.width > 1920) {
            issues.add(ValidationIssue("Facebook Live caps standard ingest at 1080p.", isBlocking = true))
        }
        if (profile.videoBitrateKbps > 9000) {
            issues.add(ValidationIssue("Facebook Live recommends <= 9000 kbps video bitrate for 1080p60.", isBlocking = false))
        }
        if (profile.keyframeIntervalSec != 2) {
            issues.add(ValidationIssue("Facebook Live requires a 2-second keyframe interval.", isBlocking = false))
        }
        return issues
    }
}

class CustomRtmpAdapter(
    override val type: DestinationType = DestinationType.CUSTOM_RTMP
) : StreamingPlatformAdapter {

    override fun validateConfig(
        serverUrl: String,
        hasStreamKey: Boolean,
        profile: EncodingProfile
    ): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()
        when (val urlCheck = UrlValidator.validateRtmpUrl(serverUrl)) {
            is UrlValidationResult.Invalid -> issues.add(ValidationIssue(urlCheck.reason, isBlocking = true))
            is UrlValidationResult.Valid -> {
                if (type == DestinationType.CUSTOM_RTMPS && !urlCheck.isTls) {
                    issues.add(ValidationIssue("Custom RTMPS destination requires an rtmps:// URL.", isBlocking = true))
                }
            }
        }
        if (!hasStreamKey) {
            issues.add(ValidationIssue("Stream Key is required.", isBlocking = true))
        }
        if (profile.videoBitrateKbps < 300) {
            issues.add(ValidationIssue("Video bitrate should be at least 300 kbps.", isBlocking = true))
        }
        return issues
    }
}

object AdapterRegistry {
    private val youtube = YouTubeLiveAdapter()
    private val facebook = FacebookLiveAdapter()
    private val customRtmp = CustomRtmpAdapter(DestinationType.CUSTOM_RTMP)
    private val customRtmps = CustomRtmpAdapter(DestinationType.CUSTOM_RTMPS)

    fun forType(type: DestinationType): StreamingPlatformAdapter = when (type) {
        DestinationType.YOUTUBE_LIVE -> youtube
        DestinationType.FACEBOOK_LIVE -> facebook
        DestinationType.CUSTOM_RTMP -> customRtmp
        DestinationType.CUSTOM_RTMPS -> customRtmps
    }
}
