package com.example.streamingengine.destination

import com.example.domain.model.DestinationRuntime
import com.example.domain.model.DestinationState
import com.example.domain.model.DestinationStats
import com.example.domain.model.StreamDestination
import com.example.domain.model.StreamingResult
import com.example.domain.model.StreamingSessionRecord
import com.example.streamingengine.muxer.FlvTagMuxer
import com.example.streamingengine.packet.EncodedPacket
import com.example.streamingengine.packet.PacketKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.min

/**
 * Independent streaming output worker for a single destination.
 * Runs its own RTMP/RTMPS socket, bounded packet queue, state machine, and retry backoff
 * so failures or congestion never block or terminate other destinations.
 */
class DestinationOutputWorker(
    initialDestination: StreamDestination,
    private val decryptKey: suspend (String) -> String,
    private val getCachedConfigs: () -> Pair<EncodedPacket?, EncodedPacket?>,
    private val requestKeyFrame: () -> Unit,
    private val onSessionFinished: suspend (StreamingSessionRecord) -> Unit,
    private val rtmpClientFactory: () -> RtmpClient = { RtmpClient() }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var workerJob: Job? = null
    private var tickerJob: Job? = null

    private val packetQueue = Channel<EncodedPacket>(capacity = MAX_QUEUE_CAPACITY)

    private val _runtime = MutableStateFlow(DestinationRuntime(initialDestination))
    val runtime: StateFlow<DestinationRuntime> = _runtime.asStateFlow()

    @Volatile
    private var stopRequested = false

    fun updateDestinationMetadata(updated: StreamDestination) {
        _runtime.value = _runtime.value.copy(destination = updated)
    }

    fun start(autoReconnect: Boolean) {
        if (workerJob?.isActive == true) return
        stopRequested = false
        val dest = _runtime.value.destination
        val sessionId = UUID.randomUUID().toString()
        val sessionStartMs = System.currentTimeMillis()
        val errorHistory = mutableListOf<String>()
        var reconnectCount = 0
        var droppedPackets = 0
        var sentBytesTotal = 0L
        var sentVideoFrames = 0L
        var sentAudioFrames = 0L
        var maxBitrateKbps = 0
        var bitrateAccumulator = 0L
        var bitrateSamples = 0

        drainQueue()

        workerJob = scope.launch {
            var currentResult = StreamingResult.STOPPED_BY_USER
            var activeClient: RtmpClient? = null

            // Start 1-second telemetry & bitrate sampler
            var bytesWindow = 0L
            var lastSampleTimeMs = System.currentTimeMillis()
            var lastLatencyMs = 0L

            tickerJob?.cancel()
            tickerJob = scope.launch {
                while (isActive) {
                    delay(1_000L)
                    val now = System.currentTimeMillis()
                    val elapsedMs = (now - lastSampleTimeMs).coerceAtLeast(1L)
                    val currentKbps = ((bytesWindow * 8L) / elapsedMs).toInt().coerceAtLeast(0)
                    bytesWindow = 0L
                    lastSampleTimeMs = now
                    if (currentKbps > maxBitrateKbps) maxBitrateKbps = currentKbps
                    if (currentKbps > 0) {
                        bitrateAccumulator += currentKbps
                        bitrateSamples++
                    }
                    val curState = _runtime.value.state
                    val liveDur = if (curState == DestinationState.STREAMING) now - sessionStartMs else _runtime.value.stats.liveDurationMs
                    _runtime.value = _runtime.value.copy(
                        stats = _runtime.value.stats.copy(
                            actualBitrateKbps = if (curState == DestinationState.STREAMING) currentKbps else 0,
                            sentBytes = sentBytesTotal,
                            sentVideoFrames = sentVideoFrames,
                            sentAudioFrames = sentAudioFrames,
                            droppedPackets = droppedPackets,
                            latencyMs = lastLatencyMs,
                            reconnectCount = reconnectCount,
                            startedAtMs = sessionStartMs,
                            liveDurationMs = liveDur
                        )
                    )
                }
            }

            try {
                val streamKey = decryptKey(dest.id)
                if (streamKey.isBlank()) {
                    val msg = "Stream key is missing or empty."
                    errorHistory.add(msg)
                    currentResult = StreamingResult.FAILED
                    setState(DestinationState.FAILED, msg)
                    return@launch
                }

                var attempt = 0
                var backoffMs = dest.retryPolicy.initialBackoffMs

                while (isActive && !stopRequested) {
                    val isReconnect = attempt > 0
                    setState(
                        if (isReconnect) DestinationState.RECONNECTING else DestinationState.CONNECTING,
                        error = null
                    )

                    val client = rtmpClientFactory()
                    activeClient = client

                    try {
                        val connectResult = client.connectAndPublish(dest.serverUrl, streamKey)
                        lastLatencyMs = connectResult.latencyMs
                        setState(DestinationState.CONNECTED, error = null)

                        // Send metadata
                        val profile = dest.encodingProfile
                        val metaPayload = FlvTagMuxer.buildOnMetaDataPayload(
                            width = profile.width,
                            height = profile.height,
                            fps = profile.fps,
                            videoBitrateKbps = profile.videoBitrateKbps,
                            audioBitrateKbps = profile.audioBitrateKbps
                        )
                        client.sendMetadata(0, metaPayload)

                        // Send cached AVC/AAC sequence headers if encoder is already running
                        val (cachedVideoCfg, cachedAudioCfg) = getCachedConfigs()
                        if (cachedVideoCfg != null) {
                            val seq = FlvTagMuxer.buildAvcSequenceHeaderPayload(cachedVideoCfg.data)
                            client.sendVideo(0, seq)
                        }
                        if (cachedAudioCfg != null) {
                            val seq = FlvTagMuxer.buildAacSequenceHeaderPayload(cachedAudioCfg.data)
                            client.sendAudio(0, seq)
                        }
                        requestKeyFrame()

                        setState(DestinationState.STREAMING, error = null)
                        attempt = 0
                        backoffMs = dest.retryPolicy.initialBackoffMs

                        var sentVideoConfig = cachedVideoCfg != null
                        var sentAudioConfig = cachedAudioCfg != null
                        var awaitingKeyFrame = true
                        var basePtsUs = -1L

                        for (packet in packetQueue) {
                            if (stopRequested || !isActive) break

                            when (packet.kind) {
                                PacketKind.VIDEO_CONFIG -> {
                                    val payload = FlvTagMuxer.buildAvcSequenceHeaderPayload(packet.data)
                                    client.sendVideo(0, payload)
                                    sentBytesTotal += payload.size
                                    bytesWindow += payload.size
                                    sentVideoConfig = true
                                }
                                PacketKind.AUDIO_CONFIG -> {
                                    val payload = FlvTagMuxer.buildAacSequenceHeaderPayload(packet.data)
                                    client.sendAudio(0, payload)
                                    sentBytesTotal += payload.size
                                    bytesWindow += payload.size
                                    sentAudioConfig = true
                                }
                                PacketKind.VIDEO_FRAME -> {
                                    if (!sentVideoConfig) continue
                                    if (awaitingKeyFrame) {
                                        if (!packet.isKeyFrame) {
                                            requestKeyFrame()
                                            continue
                                        }
                                        awaitingKeyFrame = false
                                        if (basePtsUs < 0L) basePtsUs = packet.ptsUs
                                    }
                                    val relMs = ((packet.ptsUs - basePtsUs).coerceAtLeast(0L) / 1000L).toInt()
                                    val payload = FlvTagMuxer.buildAvcVideoPayload(packet.data, packet.isKeyFrame)
                                    lastLatencyMs = client.sendVideo(relMs, payload)
                                    sentBytesTotal += payload.size
                                    bytesWindow += payload.size
                                    sentVideoFrames++
                                }
                                PacketKind.AUDIO_FRAME -> {
                                    if (!sentAudioConfig || awaitingKeyFrame) continue
                                    val relMs = ((packet.ptsUs - basePtsUs).coerceAtLeast(0L) / 1000L).toInt()
                                    val payload = FlvTagMuxer.buildAacAudioPayload(packet.data)
                                    client.sendAudio(relMs, payload)
                                    sentBytesTotal += payload.size
                                    bytesWindow += payload.size
                                    sentAudioFrames++
                                }
                            }
                        }

                        if (stopRequested) {
                            currentResult = StreamingResult.STOPPED_BY_USER
                            break
                        }
                    } catch (ce: CancellationException) {
                        currentResult = StreamingResult.STOPPED_BY_USER
                        throw ce
                    } catch (e: Exception) {
                        val safeMessage = sanitizeErrorMessage(e.message ?: "Connection failed")
                        errorHistory.add(safeMessage)
                        client.closeQuietly()
                        activeClient = null

                        if (stopRequested) {
                            currentResult = StreamingResult.STOPPED_BY_USER
                            break
                        }

                        attempt++
                        if (!autoReconnect || attempt > dest.retryPolicy.maxRetries) {
                            currentResult = StreamingResult.FAILED
                            setState(DestinationState.FAILED, safeMessage)
                            break
                        }

                        reconnectCount++
                        setState(
                            DestinationState.RECONNECTING,
                            "Reconnect #$reconnectCount in ${backoffMs / 1000}s: $safeMessage"
                        )
                        delay(backoffMs)
                        backoffMs = min(
                            (backoffMs * dest.retryPolicy.backoffMultiplier).toLong(),
                            dest.retryPolicy.maxBackoffMs
                        )
                    } finally {
                        activeClient?.closeGracefully()
                        activeClient = null
                    }
                }
            } finally {
                tickerJob?.cancel()
                activeClient?.closeGracefully()
                val endedAtMs = System.currentTimeMillis()
                val avgBitrate = if (bitrateSamples > 0) (bitrateAccumulator / bitrateSamples).toInt() else 0
                if (_runtime.value.state != DestinationState.FAILED) {
                    setState(DestinationState.DISCONNECTED, _runtime.value.stats.lastError)
                }
                val finalStateStats = _runtime.value.stats
                onSessionFinished(
                    StreamingSessionRecord(
                        sessionId = sessionId,
                        destinationId = dest.id,
                        destinationName = dest.displayName,
                        destinationType = dest.type,
                        startedAtMs = sessionStartMs,
                        endedAtMs = endedAtMs,
                        durationMs = (endedAtMs - sessionStartMs).coerceAtLeast(0L),
                        resolutionLabel = dest.encodingProfile.resolutionLabel,
                        fps = dest.encodingProfile.fps,
                        avgBitrateKbps = avgBitrate,
                        maxBitrateKbps = maxBitrateKbps,
                        reconnectCount = reconnectCount,
                        droppedPackets = finalStateStats.droppedPackets,
                        errorHistory = errorHistory.toList(),
                        result = currentResult
                    )
                )
            }
        }
    }

    fun offerPacket(packet: EncodedPacket) {
        val st = _runtime.value.state
        if (!st.isActive) return
        val sent = packetQueue.trySend(packet)
        if (sent.isFailure) {
            // Bounded drop-head strategy when destination network stalls; never blocks StreamRouter
            if (packet.kind == PacketKind.VIDEO_FRAME || packet.kind == PacketKind.AUDIO_FRAME) {
                packetQueue.tryReceive()
                packetQueue.trySend(packet)
                val cur = _runtime.value.stats
                _runtime.value = _runtime.value.copy(
                    stats = cur.copy(droppedPackets = cur.droppedPackets + 1)
                )
            }
        }
    }

    fun stop() {
        stopRequested = true
        if (_runtime.value.state.isActive) {
            setState(DestinationState.STOPPING, null)
        }
        workerJob?.cancel()
        tickerJob?.cancel()
        drainQueue()
    }

    fun reconnect(autoReconnect: Boolean) {
        scope.launch {
            stop()
            workerJob?.join()
            start(autoReconnect)
        }
    }

    private fun setState(state: DestinationState, error: String?) {
        val current = _runtime.value
        _runtime.value = current.copy(
            state = state,
            stats = current.stats.copy(
                lastError = error,
                actualBitrateKbps = if (state == DestinationState.STREAMING) current.stats.actualBitrateKbps else 0
            )
        )
    }

    private fun drainQueue() {
        while (packetQueue.tryReceive().isSuccess) {
            // discard stale frames
        }
    }

    private fun sanitizeErrorMessage(raw: String): String {
        return raw.take(180)
    }

    companion object {
        private const val MAX_QUEUE_CAPACITY = 240
    }
}
