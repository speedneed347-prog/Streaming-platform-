package com.example.feature.navigation

import kotlinx.serialization.Serializable

sealed interface LoopCastRoute {
    @Serializable data object Home : LoopCastRoute
    @Serializable data object Library : LoopCastRoute
    @Serializable data object Playlists : LoopCastRoute
    @Serializable data class Preview(val videoId: String? = null) : LoopCastRoute
    @Serializable data object Destinations : LoopCastRoute
    @Serializable data class YouTubeConfig(val destinationId: String? = null) : LoopCastRoute
    @Serializable data class FacebookConfig(val destinationId: String? = null) : LoopCastRoute
    @Serializable data class CustomRtmpConfig(val destinationId: String? = null) : LoopCastRoute
    @Serializable data object LiveDashboard : LoopCastRoute
    @Serializable data object EncoderSettings : LoopCastRoute
    @Serializable data object History : LoopCastRoute
    @Serializable data object AppSettings : LoopCastRoute

    // Independent Video Downloader Module Routes
    @Serializable data object DownloaderHome : LoopCastRoute
    @Serializable data object UrlAnalyzer : LoopCastRoute
    @Serializable data object QualitySelection : LoopCastRoute
    @Serializable data object DownloadQueue : LoopCastRoute
    @Serializable data object ActiveDownloads : LoopCastRoute
    @Serializable data object CompletedDownloads : LoopCastRoute
    @Serializable data object DownloadHistory : LoopCastRoute
    @Serializable data object DownloadSettings : LoopCastRoute
    @Serializable data object PlaylistBatch : LoopCastRoute
    @Serializable data object EngineManagement : LoopCastRoute
}
