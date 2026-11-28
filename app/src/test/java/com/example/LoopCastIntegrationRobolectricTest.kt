package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.database.LoopCastDatabase
import com.example.core.security.SoftwareAesGcmCipher
import com.example.data.repository.DestinationRepositoryImpl
import com.example.data.repository.PlaylistRepositoryImpl
import com.example.data.repository.StreamingHistoryRepositoryImpl
import com.example.data.repository.VideoLibraryRepositoryImpl
import com.example.domain.model.DestinationType
import com.example.domain.model.EncodingProfile
import com.example.domain.model.StreamingResult
import com.example.domain.model.StreamingSessionRecord
import com.example.domain.model.VideoSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LoopCastIntegrationRobolectricTest {

    private lateinit var db: LoopCastDatabase

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LoopCastDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun `video library and playlist reordering persist accurately`() = runTest {
        val videoRepo = VideoLibraryRepositoryImpl(db.videoItemDao())
        val playlistRepo = PlaylistRepositoryImpl(db.playlistDao(), db.videoItemDao())

        val v1 = VideoSource("v1", "Intro Loop.mp4", "content://media/1", false, 15000, 1280, 720, 30, 3000000, "video/mp4", "H.264", 1024)
        val v2 = VideoSource("v2", "Main Visual.mp4", "content://media/2", false, 30000, 1280, 720, 30, 3000000, "video/mp4", "H.264", 2048)
        videoRepo.upsertVideo(v1)
        videoRepo.upsertVideo(v2)

        val pl = playlistRepo.createPlaylist("24/7 Lofi Visuals")
        playlistRepo.addVideoToPlaylist(pl.id, v1.id)
        playlistRepo.addVideoToPlaylist(pl.id, v2.id)
        playlistRepo.reorderPlaylist(pl.id, listOf(v2.id, v1.id))

        val loaded = playlistRepo.playlists.first().first()
        assertEquals(2, loaded.videos.size)
        assertEquals("v2", loaded.videos[0].id)
        assertEquals("v1", loaded.videos[1].id)
    }

    @Test
    fun `destination repository encrypts stream keys and records per-destination history`() = runTest {
        val cipher = SoftwareAesGcmCipher()
        val destRepo = DestinationRepositoryImpl(db.destinationDao(), cipher)
        val historyRepo = StreamingHistoryRepositoryImpl(db.streamingSessionDao())

        val yt = destRepo.saveDestination(
            id = null,
            type = DestinationType.YOUTUBE_LIVE,
            displayName = "My YouTube Channel",
            serverUrl = "rtmps://a.rtmps.youtube.com/live2",
            plainStreamKey = "yt-secret-key-9999",
            encodingProfile = EncodingProfile(),
            enabled = true
        )
        val fb = destRepo.saveDestination(
            id = null,
            type = DestinationType.FACEBOOK_LIVE,
            displayName = "My Facebook Page",
            serverUrl = "rtmps://live-api-s.facebook.com:443/rtmp/",
            plainStreamKey = "fb-secret-key-8888",
            encodingProfile = EncodingProfile(),
            enabled = true
        )

        assertFalse(yt.encryptedStreamKey.contains("9999"))
        assertEquals("••••••••9999", yt.maskedStreamKey)
        assertEquals("yt-secret-key-9999", destRepo.decryptStreamKey(yt.id))
        assertEquals("fb-secret-key-8888", destRepo.decryptStreamKey(fb.id))

        historyRepo.recordSession(
            StreamingSessionRecord(
                destinationId = yt.id,
                destinationName = yt.displayName,
                destinationType = yt.type,
                startedAtMs = 1000L,
                endedAtMs = 61000L,
                durationMs = 60000L,
                resolutionLabel = "1280x720",
                fps = 30,
                avgBitrateKbps = 4050,
                maxBitrateKbps = 4320,
                reconnectCount = 0,
                droppedPackets = 0,
                errorHistory = emptyList(),
                result = StreamingResult.STOPPED_BY_USER
            )
        )
        val sessions = historyRepo.sessions.first()
        assertEquals(1, sessions.size)
        assertEquals(DestinationType.YOUTUBE_LIVE, sessions.first().destinationType)
    }
}
