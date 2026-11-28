package com.example

import com.example.core.common.UrlValidationResult
import com.example.core.common.UrlValidator
import com.example.core.network.RemoteMediaCheckResult
import com.example.core.network.RemoteMediaValidator
import com.example.core.security.SoftwareAesGcmCipher
import com.example.core.security.StreamKeyMasker
import com.example.domain.model.DestinationType
import com.example.domain.model.EncodingProfile
import com.example.mediaengine.synchronization.LoopTimestampCoordinator
import com.example.streamingengine.destination.AdapterRegistry
import com.example.streamingengine.destination.RtmpClient
import com.example.streamingengine.muxer.Amf0Writer
import com.example.streamingengine.muxer.FlvTagMuxer
import com.example.streamingengine.packet.AvcConfigParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.nio.ByteBuffer
import kotlin.concurrent.thread

class RtmpLoopEngineUnitTest {

    @Test
    fun `url validation accepts rtmp and rtmps and rejects invalid schemes and embedded creds`() {
        assertTrue(UrlValidator.validateRtmpUrl("rtmp://a.rtmp.youtube.com/live2") is UrlValidationResult.Valid)
        assertTrue(UrlValidator.validateRtmpUrl("rtmps://live-api-s.facebook.com:443/rtmp/") is UrlValidationResult.Valid)
        assertTrue(UrlValidator.validateRtmpUrl("https://youtube.com/live") is UrlValidationResult.Invalid)
        assertTrue(UrlValidator.validateRtmpUrl("rtmp://user:pass@example.com/live") is UrlValidationResult.Invalid)
        assertTrue(UrlValidator.validateRtmpUrl("rtmp://example.com") is UrlValidationResult.Invalid)
    }

    @Test
    fun `remote media validator rejects html webpages and localhost SSRF hosts`() {
        val validator = RemoteMediaValidator()
        val htmlCheck = validator.evaluateResponse("https://example.com/watch?v=123", "text/html; charset=utf-8", 12000L)
        assertTrue(htmlCheck is RemoteMediaCheckResult.Rejected)

        val mp4Check = validator.evaluateResponse("https://cdn.example.com/loop.mp4", "video/mp4", 1048576L)
        assertTrue(mp4Check is RemoteMediaCheckResult.AccessibleVideo)

        assertTrue(UrlValidator.validateMediaHttpUrl("http://127.0.0.1/video.mp4") is UrlValidationResult.Invalid)
        assertTrue(UrlValidator.validateMediaHttpUrl("http://169.254.169.254/latest") is UrlValidationResult.Invalid)
    }

    @Test
    fun `credential encryption round-trips securely and masks stream keys`() {
        val cipher = SoftwareAesGcmCipher()
        val secret = "yt_live_9876_secret_stream_key"
        val encrypted1 = cipher.encrypt(secret)
        val encrypted2 = cipher.encrypt(secret)
        assertNotEquals(encrypted1, encrypted2) // Randomized IV per encryption
        assertFalse(encrypted1.contains(secret))
        assertEquals(secret, cipher.decrypt(encrypted1))
        assertEquals("••••••••_key", StreamKeyMasker.mask(secret))
    }

    @Test
    fun `loop timestamp coordinator preserves strict monotonicity across single and playlist loops`() {
        val coordinator = LoopTimestampCoordinator(targetFps = 30, audioSampleRate = 44100)
        val pts1 = coordinator.mapVideoPtsUs(0L)
        val pts2 = coordinator.mapVideoPtsUs(33_333L)
        val pts3 = coordinator.mapVideoPtsUs(66_666L)
        assertTrue(pts1 < pts2 && pts2 < pts3)

        // Advance audio samples past video slightly
        val a1 = coordinator.advanceAudioSamples(1024)
        val a2 = coordinator.advanceAudioSamples(1024)
        val a3 = coordinator.advanceAudioSamples(1024)
        assertTrue(a1 < a2 && a2 < a3)

        // Loop back to timestamp 0 of next video in playlist
        coordinator.onClipTransition(isNewLoopCycle = false)
        val nextClipPts0 = coordinator.mapVideoPtsUs(0L)
        assertTrue("Expected $nextClipPts0 > $pts3", nextClipPts0 > pts3)

        // Wrap playlist back to index 0
        coordinator.onClipTransition(isNewLoopCycle = true)
        assertEquals(1L, coordinator.loopIterations)
        val cycle2Pts0 = coordinator.mapVideoPtsUs(0L)
        assertTrue(cycle2Pts0 > nextClipPts0)
    }

    @Test
    fun `avc annex-b parser builds valid AVCDecoderConfigurationRecord and AVCC NALUs`() {
        val annexBConfig = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0xC0.toByte(), 0x1F,
            0x00, 0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte()
        )
        val spsPps = AvcConfigParser.extractSpsPps(annexBConfig)!!
        val record = AvcConfigParser.buildAvcDecoderConfigRecord(spsPps.first, spsPps.second)
        assertEquals(0x01.toByte(), record[0])
        assertEquals(0x42.toByte(), record[1])

        val idrAnnexB = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte(), 0x21)
        val avcc = AvcConfigParser.annexBToAvcc(idrAnnexB)
        val len = ByteBuffer.wrap(avcc, 0, 4).getInt()
        assertEquals(4, len)

        val flvTag = FlvTagMuxer.buildAvcVideoPayload(avcc, isKeyFrame = true)
        assertEquals(0x17.toByte(), flvTag[0])
        assertEquals(0x01.toByte(), flvTag[1])
    }

    @Test
    fun `platform adapters enforce platform-specific rules`() {
        val fb = AdapterRegistry.forType(DestinationType.FACEBOOK_LIVE)
        val fbWarnings = fb.validateConfig("rtmp://live-api.facebook.com/rtmp/", true, EncodingProfile())
        assertTrue(fbWarnings.any { !it.isBlocking && it.message.contains("RTMPS", ignoreCase = true) })

        val yt = AdapterRegistry.forType(DestinationType.YOUTUBE_LIVE)
        val ytErrors = yt.validateConfig("rtmp://a.rtmp.youtube.com/live2", false, EncodingProfile())
        assertTrue(ytErrors.any { it.isBlocking })
    }

    @Test
    fun `rtmp client completes real handshake connect createStream and publish against local test server`() {
        val server = ServerSocket(0)
        val port = server.localPort

        val serverThread = thread(start = true) {
            server.use { srv ->
                srv.accept().use { clientSocket ->
                    val inp = BufferedInputStream(clientSocket.getInputStream())
                    val out = BufferedOutputStream(clientSocket.getOutputStream())

                    // C0 + C1
                    val c0 = inp.read()
                    assertEquals(0x03, c0)
                    val c1 = ByteArray(1536)
                    var read = 0
                    while (read < 1536) {
                        val n = inp.read(c1, read, 1536 - read)
                        if (n < 0) break
                        read += n
                    }
                    // S0 + S1 + S2
                    out.write(0x03)
                    out.write(ByteArray(1536))
                    out.write(c1)
                    out.flush()

                    // Read C2
                    val c2 = ByteArray(1536)
                    var r2 = 0
                    while (r2 < 1536) {
                        val n = inp.read(c2, r2, 1536 - r2)
                        if (n < 0) break
                        r2 += n
                    }

                    // Helper to send AMF0 command message back on csid 3
                    fun sendAmfReply(payload: ByteArray) {
                        out.write(0x03) // fmt=0, csid=3
                        out.write(byteArrayOf(0, 0, 0))
                        out.write(byteArrayOf(((payload.size shr 16) and 0xFF).toByte(), ((payload.size shr 8) and 0xFF).toByte(), (payload.size and 0xFF).toByte()))
                        out.write(20) // AMF0 command
                        out.write(byteArrayOf(0, 0, 0, 0))
                        out.write(payload)
                        out.flush()
                    }

                    // Respond to connect (_result txn 1.0), createStream (_result txn 4.0), publish (onStatus)
                    Thread.sleep(50)
                    val connectReply = ByteArrayOutputStream().apply {
                        Amf0Writer.writeString(this, "_result")
                        Amf0Writer.writeNumber(this, 1.0)
                        Amf0Writer.writeObject(this, mapOf("fmsVer" to "FMS/3,0,1,123"))
                        Amf0Writer.writeObject(this, mapOf("code" to "NetConnection.Connect.Success"))
                    }.toByteArray()
                    sendAmfReply(connectReply)

                    Thread.sleep(50)
                    val createReply = ByteArrayOutputStream().apply {
                        Amf0Writer.writeString(this, "_result")
                        Amf0Writer.writeNumber(this, 4.0)
                        Amf0Writer.writeNull(this)
                        Amf0Writer.writeNumber(this, 1.0)
                    }.toByteArray()
                    sendAmfReply(createReply)

                    Thread.sleep(50)
                    val publishReply = ByteArrayOutputStream().apply {
                        Amf0Writer.writeString(this, "onStatus")
                        Amf0Writer.writeNumber(this, 0.0)
                        Amf0Writer.writeNull(this)
                        Amf0Writer.writeObject(this, mapOf("level" to "status", "code" to "NetStream.Publish.Start", "description" to "Publishing live"))
                    }.toByteArray()
                    sendAmfReply(publishReply)

                    Thread.sleep(200)
                }
            }
        }

        val client = RtmpClient()
        val result = client.testConnection("rtmp://127.0.0.1:$port/live", "test_stream_key")
        assertTrue(result.success)
        assertTrue(result.serverDetails.contains("Publishing"))
        serverThread.join(2000)
    }
}
