package com.example

import com.example.core.security.SoftwareAesGcmCipher
import com.example.domain.model.DestinationState
import com.example.domain.model.DestinationType
import com.example.domain.model.EncodingProfile
import com.example.domain.model.RetryPolicy
import com.example.domain.model.StreamDestination
import com.example.domain.model.StreamingSessionRecord
import com.example.streamingengine.destination.DestinationOutputWorker
import com.example.streamingengine.destination.RtmpClient
import com.example.streamingengine.destination.RtmpTestResult
import com.example.streamingengine.packet.EncodedPacket
import com.example.streamingengine.packet.PacketKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class StreamRouterIsolationTest {

    private class FakeSuccessRtmpClient : RtmpClient() {
        var closed = false
        var sentPackets = 0

        override fun connectAndPublish(serverUrl: String, streamKey: String): RtmpTestResult {
            return RtmpTestResult(true, 12L, "Publishing live")
        }

        override fun sendMetadata(timestampMs: Int, amfPayload: ByteArray) {}
        override fun sendAudio(timestampMs: Int, flvAudioPayload: ByteArray): Long {
            sentPackets++
            return 1L
        }

        override fun sendVideo(timestampMs: Int, flvVideoPayload: ByteArray): Long {
            sentPackets++
            return 1L
        }

        override fun closeGracefully() {
            closed = true
        }
    }

    private class FakeFailingRtmpClient : RtmpClient() {
        override fun connectAndPublish(serverUrl: String, streamKey: String): RtmpTestResult {
            throw IOException("Simulated server rejection (NetStream.Publish.BadName)")
        }
    }

    @Test
    fun `stopping or failing one destination does not affect healthy destinations`() = runBlocking {
        val cipher = SoftwareAesGcmCipher()
        val ytDest = StreamDestination(
            id = "yt-1",
            type = DestinationType.YOUTUBE_LIVE,
            displayName = "YouTube",
            serverUrl = "rtmps://a.rtmps.youtube.com/live2",
            encryptedStreamKey = cipher.encrypt("yt-key-1234"),
            maskedStreamKey = "••••••••1234",
            encodingProfile = EncodingProfile(),
            retryPolicy = RetryPolicy(maxRetries = 0)
        )
        val fbDest = StreamDestination(
            id = "fb-1",
            type = DestinationType.FACEBOOK_LIVE,
            displayName = "Facebook",
            serverUrl = "rtmps://live-api-s.facebook.com:443/rtmp/",
            encryptedStreamKey = cipher.encrypt("fb-key-5678"),
            maskedStreamKey = "••••••••5678",
            encodingProfile = EncodingProfile(),
            retryPolicy = RetryPolicy(maxRetries = 0)
        )

        val recorded = mutableListOf<StreamingSessionRecord>()
        val healthyClient = FakeSuccessRtmpClient()

        val ytWorker = DestinationOutputWorker(
            initialDestination = ytDest,
            decryptKey = { cipher.decrypt(ytDest.encryptedStreamKey) },
            getCachedConfigs = { null to null },
            requestKeyFrame = {},
            onSessionFinished = { recorded.add(it) },
            rtmpClientFactory = { FakeFailingRtmpClient() }
        )

        val fbWorker = DestinationOutputWorker(
            initialDestination = fbDest,
            decryptKey = { cipher.decrypt(fbDest.encryptedStreamKey) },
            getCachedConfigs = { null to null },
            requestKeyFrame = {},
            onSessionFinished = { recorded.add(it) },
            rtmpClientFactory = { healthyClient }
        )

        ytWorker.start(autoReconnect = false)
        fbWorker.start(autoReconnect = false)
        delay(150)

        // YouTube failed, Facebook must still be STREAMING
        assertEquals(DestinationState.FAILED, ytWorker.runtime.value.state)
        assertEquals(DestinationState.STREAMING, fbWorker.runtime.value.state)

        // Feed packets to Facebook worker after YouTube failure
        fbWorker.offerPacket(EncodedPacket(PacketKind.VIDEO_CONFIG, 0, 0, true, byteArrayOf(1, 0x42, 0xC0.toByte(), 0x1F)))
        fbWorker.offerPacket(EncodedPacket(PacketKind.VIDEO_FRAME, 33_000, 33_000, true, byteArrayOf(0, 0, 0, 2, 0x65, 1)))
        delay(100)

        assertTrue(healthyClient.sentPackets > 0)
        assertEquals(DestinationState.STREAMING, fbWorker.runtime.value.state)

        fbWorker.stop()
        delay(100)
        assertEquals(DestinationState.DISCONNECTED, fbWorker.runtime.value.state)
        assertTrue(recorded.size >= 2)
    }
}
