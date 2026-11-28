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
}

class LoopCastApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
