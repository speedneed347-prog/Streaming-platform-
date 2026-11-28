package com.example.streamingengine.destination

import com.example.core.common.UrlValidationResult
import com.example.core.common.UrlValidator
import com.example.streamingengine.muxer.Amf0Reader
import com.example.streamingengine.muxer.Amf0Writer
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class RtmpEndpoint(
    val isTls: Boolean,
    val host: String,
    val port: Int,
    val app: String,
    val tcUrl: String
)

data class RtmpTestResult(
    val success: Boolean,
    val latencyMs: Long,
    val serverDetails: String
)

/**
 * Native Kotlin RTMP / RTMPS client implementing the RTMP 1.0 wire protocol:
 * - C0/C1/C2 handshake
 * - TLS socket with hostname verification for RTMPS
 * - Chunk stream multiplexing (Type 0 / Type 3 headers, SetChunkSize)
 * - AMF0 NetConnection + NetStream publish lifecycle
 */
open class RtmpClient {

    private var socket: Socket? = null
    private var input: BufferedInputStream? = null
    private var output: BufferedOutputStream? = null

    private var outChunkSize = DEFAULT_CHUNK_SIZE
    private var inChunkSize = DEFAULT_CHUNK_SIZE
    private var streamId = 1
    private var transactionId = 1.0
    private var bytesReceived = 0L
    private var windowAckSize = 2_500_000L
    private var lastAckSent = 0L

    private val chunkBuffers = HashMap<Int, IncomingChunkState>()

    @Volatile
    var isConnected: Boolean = false
        private set

    open fun connectAndPublish(serverUrl: String, streamKey: String): RtmpTestResult {
        val parsed = parseEndpoint(serverUrl)
        val cleanKey = streamKey.trim()
        if (cleanKey.isEmpty()) {
            throw IOException("Stream key is empty.")
        }

        val startMs = System.currentTimeMillis()
        try {
            openSocket(parsed)
            performHandshake()

            // Set outgoing chunk size to 4096 for low-overhead video packets
            sendSetChunkSize(TARGET_CHUNK_SIZE)
            outChunkSize = TARGET_CHUNK_SIZE

            // 1. connect
            val connectTxn = nextTxnId()
            sendCommand(
                csid = 3,
                msgStreamId = 0,
                commandName = "connect",
                txnId = connectTxn,
                commandObject = linkedMapOf(
                    "app" to parsed.app,
                    "type" to "nonprivate",
                    "flashVer" to "FMLE/3.0 (compatible; LoopCastLive/1.0)",
                    "tcUrl" to parsed.tcUrl,
                    "fpad" to false,
                    "capabilities" to 15.0,
                    "audioCodecs" to 1024.0, // AAC (0x0400)
                    "videoCodecs" to 128.0, // H.264 (0x0080)
                    "videoFunction" to 1.0
                ),
                args = emptyList()
            )
            awaitCommandResult(connectTxn, "connect")

            // 2. releaseStream & FCPublish (expected by YouTube, Facebook, Wowza, Nginx-RTMP)
            sendCommand(3, 0, "releaseStream", nextTxnId(), null, listOf(cleanKey))
            sendCommand(3, 0, "FCPublish", nextTxnId(), null, listOf(cleanKey))

            // 3. createStream
            val createTxn = nextTxnId()
            sendCommand(3, 0, "createStream", createTxn, null, emptyList())
            val createReply = awaitCommandResult(createTxn, "createStream")
            streamId = (createReply.lastOrNull() as? Number)?.toInt()?.takeIf { it > 0 } ?: 1

            // 4. publish
            sendCommand(8, streamId, "publish", 0.0, null, listOf(cleanKey, "live"))
            val publishStatus = awaitPublishStart()

            val latency = System.currentTimeMillis() - startMs
            isConnected = true
            return RtmpTestResult(
                success = true,
                latencyMs = latency,
                serverDetails = publishStatus
            )
        } catch (e: Exception) {
            closeQuietly()
            throw e
        }
    }

    fun testConnection(serverUrl: String, streamKey: String): RtmpTestResult {
        val result = connectAndPublish(serverUrl, streamKey)
        closeQuietly()
        return result
    }

    open fun sendMetadata(timestampMs: Int, amfPayload: ByteArray) {
        writeChunkedMessage(
            csid = 4,
            timestampMs = timestampMs,
            messageTypeId = MSG_DATA_AMF0,
            messageStreamId = streamId,
            payload = amfPayload
        )
        flushOutput()
    }

    open fun sendAudio(timestampMs: Int, flvAudioPayload: ByteArray): Long {
        val t0 = System.nanoTime()
        writeChunkedMessage(
            csid = 4,
            timestampMs = timestampMs,
            messageTypeId = MSG_AUDIO,
            messageStreamId = streamId,
            payload = flvAudioPayload
        )
        flushOutput()
        return (System.nanoTime() - t0) / 1_000_000L
    }

    open fun sendVideo(timestampMs: Int, flvVideoPayload: ByteArray): Long {
        val t0 = System.nanoTime()
        writeChunkedMessage(
            csid = 6,
            timestampMs = timestampMs,
            messageTypeId = MSG_VIDEO,
            messageStreamId = streamId,
            payload = flvVideoPayload
        )
        flushOutput()
        return (System.nanoTime() - t0) / 1_000_000L
    }

    open fun closeGracefully() {
        if (isConnected) {
            runCatching {
                sendCommand(3, 0, "FCUnpublish", 0.0, null, emptyList())
                sendCommand(8, streamId, "deleteStream", 0.0, null, listOf(streamId.toDouble()))
                flushOutput()
            }
        }
        closeQuietly()
    }

    fun closeQuietly() {
        isConnected = false
        runCatching { output?.close() }
        runCatching { input?.close() }
        runCatching { socket?.close() }
        output = null
        input = null
        socket = null
        chunkBuffers.clear()
    }

    private fun openSocket(endpoint: RtmpEndpoint) {
        val rawSocket = Socket()
        rawSocket.tcpNoDelay = true
        rawSocket.soTimeout = SOCKET_TIMEOUT_MS
        rawSocket.connect(InetSocketAddress(endpoint.host, endpoint.port), CONNECT_TIMEOUT_MS)

        if (endpoint.isTls) {
            val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val sslSocket = sslFactory.createSocket(
                rawSocket,
                endpoint.host,
                endpoint.port,
                true
            ) as SSLSocket
            sslSocket.soTimeout = SOCKET_TIMEOUT_MS
            sslSocket.startHandshake()
            val verifier = HttpsURLConnection.getDefaultHostnameVerifier()
            if (!verifier.verify(endpoint.host, sslSocket.session)) {
                sslSocket.close()
                throw SSLPeerUnverifiedException("TLS certificate hostname mismatch for ${endpoint.host}")
            }
            socket = sslSocket
        } else {
            socket = rawSocket
        }
        input = BufferedInputStream(socket!!.getInputStream(), 32768)
        output = BufferedOutputStream(socket!!.getOutputStream(), 32768)
    }

    private fun performHandshake() {
        val out = output ?: throw IOException("Socket output closed")
        val inp = input ?: throw IOException("Socket input closed")

        val c0c1 = ByteArray(1 + HANDSHAKE_SIZE)
        c0c1[0] = 0x03 // RTMP version 3
        SecureRandom().nextBytes(c0c1.sliceArray(1..HANDSHAKE_SIZE).also {
            System.arraycopy(it, 0, c0c1, 1, HANDSHAKE_SIZE)
        })
        // Zero timestamp & zero version in C1
        for (i in 1..8) c0c1[i] = 0
        out.write(c0c1)
        out.flush()

        val s0 = inp.read()
        if (s0 != 0x03) {
            throw IOException("Unsupported RTMP server handshake version: $s0")
        }
        val s1 = readFully(inp, HANDSHAKE_SIZE)
        val s2 = readFully(inp, HANDSHAKE_SIZE)
        if (s2.size != HANDSHAKE_SIZE) {
            throw IOException("Incomplete S2 handshake")
        }

        // Send C2 echoing S1
        out.write(s1)
        out.flush()
    }

    private fun sendSetChunkSize(chunkSize: Int) {
        val payload = ByteBuffer.allocate(4).putInt(chunkSize).array()
        writeChunkedMessage(2, 0, MSG_SET_CHUNK_SIZE, 0, payload)
        flushOutput()
    }

    private fun sendAckIfNeeded() {
        if (windowAckSize > 0 && bytesReceived - lastAckSent >= windowAckSize / 2) {
            lastAckSent = bytesReceived
            val payload = ByteBuffer.allocate(4).putInt((bytesReceived and 0xFFFFFFFFL).toInt()).array()
            writeChunkedMessage(2, 0, MSG_ACK, 0, payload)
            flushOutput()
        }
    }

    private fun sendCommand(
        csid: Int,
        msgStreamId: Int,
        commandName: String,
        txnId: Double,
        commandObject: Map<String, Any?>?,
        args: List<Any?>
    ) {
        val out = ByteArrayOutputStream()
        Amf0Writer.writeString(out, commandName)
        Amf0Writer.writeNumber(out, txnId)
        if (commandObject != null) {
            Amf0Writer.writeObject(out, commandObject)
        } else {
            Amf0Writer.writeNull(out)
        }
        for (arg in args) {
            when (arg) {
                null -> Amf0Writer.writeNull(out)
                is Number -> Amf0Writer.writeNumber(out, arg.toDouble())
                is Boolean -> Amf0Writer.writeBoolean(out, arg)
                is String -> Amf0Writer.writeString(out, arg)
                else -> Amf0Writer.writeString(out, arg.toString())
            }
        }
        writeChunkedMessage(csid, 0, MSG_COMMAND_AMF0, msgStreamId, out.toByteArray())
        flushOutput()
    }

    private fun awaitCommandResult(expectedTxnId: Double, phase: String): List<Any?> {
        val deadline = System.currentTimeMillis() + CONNECT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val msg = readNextMessage()
            if (msg.typeId == MSG_COMMAND_AMF0) {
                val decoded = Amf0Reader.readAll(msg.payload)
                val cmd = decoded.getOrNull(0) as? String ?: continue
                val txn = (decoded.getOrNull(1) as? Number)?.toDouble()
                if (cmd == "_error" && txn == expectedTxnId) {
                    val info = decoded.getOrNull(3) as? Map<*, *>
                    val desc = info?.get("description")?.toString() ?: "Server rejected $phase"
                    throw IOException("RTMP $phase rejected: $desc")
                }
                if (cmd == "_result" && txn == expectedTxnId) {
                    return decoded
                }
            }
        }
        throw IOException("Timed out waiting for RTMP $phase response")
    }

    private fun awaitPublishStart(): String {
        val deadline = System.currentTimeMillis() + CONNECT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val msg = readNextMessage()
            if (msg.typeId == MSG_COMMAND_AMF0) {
                val decoded = Amf0Reader.readAll(msg.payload)
                val cmd = decoded.getOrNull(0) as? String ?: continue
                if (cmd == "onStatus") {
                    val info = decoded.getOrNull(3) as? Map<*, *>
                    val code = info?.get("code")?.toString().orEmpty()
                    val level = info?.get("level")?.toString().orEmpty()
                    val desc = info?.get("description")?.toString().orEmpty()
                    if (level == "error" || code.contains("Failed", ignoreCase = true) || code.contains("BadName", ignoreCase = true)) {
                        throw IOException("Stream rejected ($code): ${desc.ifEmpty { "Verify stream key and server URL" }}")
                    }
                    if (code == "NetStream.Publish.Start" || level == "status") {
                        return desc.ifEmpty { code.ifEmpty { "Publishing started" } }
                    }
                } else if (cmd == "_error") {
                    val info = decoded.getOrNull(3) as? Map<*, *>
                    val desc = info?.get("description")?.toString() ?: "Publish rejected"
                    throw IOException("RTMP publish error: $desc")
                }
            }
        }
        throw IOException("Timed out waiting for NetStream.Publish.Start")
    }

    private fun readNextMessage(): RtmpMessage {
        val inp = input ?: throw IOException("Socket input closed")
        while (true) {
            val b0 = inp.read()
            if (b0 < 0) throw EOFException("RTMP server closed connection")
            bytesReceived++

            val fmt = (b0 ushr 6) and 0x03
            var csid = b0 and 0x3F
            if (csid == 0) {
                val b1 = inp.read()
                if (b1 < 0) throw EOFException()
                bytesReceived++
                csid = 64 + b1
            } else if (csid == 1) {
                val ext = readFully(inp, 2)
                bytesReceived += 2
                csid = 64 + (ext[0].toInt() and 0xFF) + ((ext[1].toInt() and 0xFF) * 256)
            }

            val state = chunkBuffers.getOrPut(csid) { IncomingChunkState() }
            when (fmt) {
                0 -> {
                    val hdr = readFully(inp, 11)
                    bytesReceived += 11
                    state.timestamp = readUInt24(hdr, 0)
                    state.messageLength = readUInt24(hdr, 3)
                    state.messageTypeId = hdr[6].toInt() and 0xFF
                    state.messageStreamId = readInt32LE(hdr, 7)
                    state.hasExtendedTs = state.timestamp == 0xFFFFFF
                    if (state.hasExtendedTs) {
                        val extTs = readFully(inp, 4)
                        bytesReceived += 4
                        state.timestamp = ByteBuffer.wrap(extTs).getInt()
                    }
                    state.buffer.reset()
                }
                1 -> {
                    val hdr = readFully(inp, 7)
                    bytesReceived += 7
                    val delta = readUInt24(hdr, 0)
                    state.messageLength = readUInt24(hdr, 3)
                    state.messageTypeId = hdr[6].toInt() and 0xFF
                    state.hasExtendedTs = delta == 0xFFFFFF
                    val effectiveDelta = if (state.hasExtendedTs) {
                        val extTs = readFully(inp, 4)
                        bytesReceived += 4
                        ByteBuffer.wrap(extTs).getInt()
                    } else delta
                    state.timestamp += effectiveDelta
                    state.buffer.reset()
                }
                2 -> {
                    val hdr = readFully(inp, 3)
                    bytesReceived += 3
                    val delta = readUInt24(hdr, 0)
                    state.hasExtendedTs = delta == 0xFFFFFF
                    val effectiveDelta = if (state.hasExtendedTs) {
                        val extTs = readFully(inp, 4)
                        bytesReceived += 4
                        ByteBuffer.wrap(extTs).getInt()
                    } else delta
                    state.timestamp += effectiveDelta
                    state.buffer.reset()
                }
                3 -> {
                    if (state.hasExtendedTs) {
                        readFully(inp, 4)
                        bytesReceived += 4
                    }
                }
            }

            val remaining = (state.messageLength - state.buffer.size()).coerceAtLeast(0)
            val toRead = minOf(inChunkSize, remaining)
            if (toRead > 0) {
                val chunk = readFully(inp, toRead)
                bytesReceived += toRead
                state.buffer.write(chunk)
            }
            sendAckIfNeeded()

            if (state.buffer.size() >= state.messageLength) {
                val payload = state.buffer.toByteArray()
                state.buffer.reset()
                when (state.messageTypeId) {
                    MSG_SET_CHUNK_SIZE -> {
                        if (payload.size >= 4) {
                            inChunkSize = ByteBuffer.wrap(payload).getInt().coerceIn(128, 65536)
                        }
                    }
                    MSG_WINDOW_ACK_SIZE -> {
                        if (payload.size >= 4) {
                            windowAckSize = ByteBuffer.wrap(payload).getInt().toLong() and 0xFFFFFFFFL
                        }
                    }
                    MSG_USER_CONTROL -> {
                        // Respond to PingRequest (eventType == 6) with PingResponse (eventType == 7)
                        if (payload.size >= 6) {
                            val eventType = ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
                            if (eventType == 6) {
                                val pong = payload.copyOf()
                                pong[0] = 0x00
                                pong[1] = 0x07
                                writeChunkedMessage(2, 0, MSG_USER_CONTROL, 0, pong)
                                flushOutput()
                            }
                        }
                    }
                    else -> return RtmpMessage(state.messageTypeId, state.timestamp, payload)
                }
            }
        }
    }

    private fun writeChunkedMessage(
        csid: Int,
        timestampMs: Int,
        messageTypeId: Int,
        messageStreamId: Int,
        payload: ByteArray
    ) {
        val out = output ?: throw IOException("Socket output closed")
        val ts = timestampMs.coerceAtLeast(0)
        val useExtTs = ts >= 0xFFFFFF
        val headerTs = if (useExtTs) 0xFFFFFF else ts

        // Chunk Type 0 basic header + 11-byte message header
        writeBasicHeader(out, fmt = 0, csid = csid)
        writeUInt24(out, headerTs)
        writeUInt24(out, payload.size)
        out.write(messageTypeId and 0xFF)
        writeInt32LE(out, messageStreamId)
        if (useExtTs) {
            writeInt32BE(out, ts)
        }

        var offset = 0
        while (offset < payload.size) {
            if (offset > 0) {
                writeBasicHeader(out, fmt = 3, csid = csid)
                if (useExtTs) {
                    writeInt32BE(out, ts)
                }
            }
            val chunkLen = minOf(outChunkSize, payload.size - offset)
            out.write(payload, offset, chunkLen)
            offset += chunkLen
        }
    }

    private fun writeBasicHeader(out: BufferedOutputStream, fmt: Int, csid: Int) {
        val fmtBits = (fmt and 0x03) shl 6
        when {
            csid in 2..63 -> out.write(fmtBits or csid)
            csid in 64..319 -> {
                out.write(fmtBits)
                out.write(csid - 64)
            }
            else -> {
                out.write(fmtBits or 1)
                val v = csid - 64
                out.write(v and 0xFF)
                out.write((v shr 8) and 0xFF)
            }
        }
    }

    private fun flushOutput() {
        output?.flush()
    }

    private fun nextTxnId(): Double = transactionId++

    private fun readFully(inp: BufferedInputStream, len: Int): ByteArray {
        val buf = ByteArray(len)
        var readTotal = 0
        while (readTotal < len) {
            val n = inp.read(buf, readTotal, len - readTotal)
            if (n < 0) throw EOFException("Unexpected end of RTMP stream")
            readTotal += n
        }
        return buf
    }

    private fun writeUInt24(out: BufferedOutputStream, value: Int) {
        out.write((value shr 16) and 0xFF)
        out.write((value shr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeInt32LE(out: BufferedOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value shr 8) and 0xFF)
        out.write((value shr 16) and 0xFF)
        out.write((value shr 24) and 0xFF)
    }

    private fun writeInt32BE(out: BufferedOutputStream, value: Int) {
        out.write((value shr 24) and 0xFF)
        out.write((value shr 16) and 0xFF)
        out.write((value shr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun readUInt24(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 16) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8) or
            (buf[offset + 2].toInt() and 0xFF)
    }

    private fun readInt32LE(buf: ByteArray, offset: Int): Int {
        return (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8) or
            ((buf[offset + 2].toInt() and 0xFF) shl 16) or
            ((buf[offset + 3].toInt() and 0xFF) shl 24)
    }

    private data class IncomingChunkState(
        var timestamp: Int = 0,
        var messageLength: Int = 0,
        var messageTypeId: Int = 0,
        var messageStreamId: Int = 0,
        var hasExtendedTs: Boolean = false,
        val buffer: ByteArrayOutputStream = ByteArrayOutputStream()
    )

    private data class RtmpMessage(
        val typeId: Int,
        val timestamp: Int,
        val payload: ByteArray
    )

    companion object {
        private const val DEFAULT_CHUNK_SIZE = 128
        private const val TARGET_CHUNK_SIZE = 4096
        private const val HANDSHAKE_SIZE = 1536
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val SOCKET_TIMEOUT_MS = 12_000

        private const val MSG_SET_CHUNK_SIZE = 1
        private const val MSG_ACK = 3
        private const val MSG_USER_CONTROL = 4
        private const val MSG_WINDOW_ACK_SIZE = 5
        private const val MSG_AUDIO = 8
        private const val MSG_VIDEO = 9
        private const val MSG_DATA_AMF0 = 18
        private const val MSG_COMMAND_AMF0 = 20

        fun parseEndpoint(serverUrl: String): RtmpEndpoint {
            val validation = UrlValidator.validateRtmpUrl(serverUrl)
            if (validation is UrlValidationResult.Invalid) {
                throw IllegalArgumentException(validation.reason)
            }
            val valid = validation as UrlValidationResult.Valid
            val uri = URI(valid.normalizedUrl)
            val app = uri.rawPath.orEmpty().trim('/')
            val defaultPort = if (valid.isTls) 443 else 1935
            val portPart = if (uri.port > 0 && uri.port != defaultPort) ":${uri.port}" else ""
            val scheme = if (valid.isTls) "rtmps" else "rtmp"
            val tcUrl = "$scheme://${valid.host}$portPart/$app"
            return RtmpEndpoint(
                isTls = valid.isTls,
                host = valid.host,
                port = valid.port,
                app = app,
                tcUrl = tcUrl
            )
        }
    }
}
