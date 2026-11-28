package com.example

import android.app.Application
import com.example.core.database.LoopCastDatabase
import com.example.core.datastore.PreferencesManager
import com.example.core.network.RemoteMediaValidator
import com.example.core.security.AndroidKeystoreCredentialCipher
import com.example.core.security.CredentialCipher
import com.example.data.local.MediaMetadataExtractor
import com.example.data.repository.DestinationRepositoryImpl
import com.example.data.repository.PlaylistRepositoryImpl
import com.example.data.repository.SettingsRepositoryImpl
import com.example.data.repository.StreamingHistoryRepositoryImpl
import com.example.data.repository.VideoLibraryRepositoryImpl
import com.example.domain.repository.DestinationRepository
import com.example.domain.repository.PlaylistRepository
import com.example.domain.repository.SettingsRepository
import com.example.domain.repository.StreamingHistoryRepository
import com.example.domain.repository.VideoLibraryRepository
import com.example.downloader.analyzer.ProviderRegistry
import com.example.downloader.analyzer.UrlAnalyzer
import com.example.downloader.data.DownloadPreferencesManager
import com.example.downloader.data.DownloaderRepositoryImpl
import com.example.downloader.engine.DownloadManager
import com.example.downloader.security.DownloadSecurityValidator
import com.example.downloader.storage.DownloadStorageManager
import com.example.streamingengine.monitor.SystemTelemetryMonitor
import com.example.streamingengine.router.StreamRouter

class AppContainer(application: Application) {
    private val database: LoopCastDatabase = LoopCastDatabase.create(application)
    private val preferencesManager = PreferencesManager(application)
    val credentialCipher: CredentialCipher = AndroidKeystoreCredentialCipher()

    val videoLibraryRepository: VideoLibraryRepository =
        VideoLibraryRepositoryImpl(database.videoItemDao())

    val playlistRepository: PlaylistRepository =
        PlaylistRepositoryImpl(database.playlistDao(), database.videoItemDao())

    val destinationRepository: DestinationRepository =
        DestinationRepositoryImpl(database.destinationDao(), credentialCipher)

    val streamingHistoryRepository: StreamingHistoryRepository =
        StreamingHistoryRepositoryImpl(database.streamingSessionDao())

    val settingsRepository: SettingsRepository =
        SettingsRepositoryImpl(preferencesManager)

    val metadataExtractor = MediaMetadataExtractor(application)
    val remoteMediaValidator = RemoteMediaValidator()
    val telemetryMonitor = SystemTelemetryMonitor(application)

    val streamRouter = StreamRouter(
        context = application,
        destinationRepository = destinationRepository,
        historyRepository = streamingHistoryRepository,
        settingsRepository = settingsRepository
    )

    // Independent Video Downloader Module
    val downloadPreferencesManager = DownloadPreferencesManager(application, credentialCipher)
    val downloadSecurityValidator = DownloadSecurityValidator()
    val downloaderRepository = DownloaderRepositoryImpl(
        dao = database.downloadTaskDao(),
        prefs = downloadPreferencesManager
    )
    val downloadStorageManager = DownloadStorageManager(
        context = application,
        securityValidator = downloadSecurityValidator
    )
    private val authorizedTokenProvider = object : com.example.downloader.analyzer.AuthorizedTokenProvider {
        override suspend fun getFacebookGraphToken(): String? = downloadPreferencesManager.getFacebookGraphToken()
        override suspend fun getCustomBearerToken(): String? = downloadPreferencesManager.getCustomBearerToken()
    }
    val urlAnalyzer = UrlAnalyzer(
        securityValidator = downloadSecurityValidator,
        providerRegistry = ProviderRegistry(
            ProviderRegistry.defaultAdapters(tokenProvider = authorizedTokenProvider)
        )
    )
    val engineLogBuffer = com.example.downloader.engine.EngineLogBuffer()
    val ffmpegProcessor = com.example.downloader.engine.FfmpegMediaProcessor(application, engineLogBuffer)
    val ytDlpEngine = com.example.downloader.engine.AndroidYtDlpEngine(
        context = application,
        securityValidator = downloadSecurityValidator,
        logBuffer = engineLogBuffer,
        ffmpegProcessor = ffmpegProcessor
    )
    val downloadManager = DownloadManager(
        context = application,
        repository = downloaderRepository,
        historyRepository = downloaderRepository,
        preferencesManager = downloadPreferencesManager,
        storageManager = downloadStorageManager,
        urlAnalyzer = urlAnalyzer,
        securityValidator = downloadSecurityValidator,
        videoLibraryRepository = videoLibraryRepository,
        metadataExtractor = metadataExtractor,
        engineLogBuffer = engineLogBuffer,
        ffmpegProcessor = ffmpegProcessor,
        ytDlpEngine = ytDlpEngine
    )
}

class LoopCastApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
