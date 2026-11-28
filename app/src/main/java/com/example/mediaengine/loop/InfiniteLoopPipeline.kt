package com.example.mediaengine.loop

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Process
import com.example.domain.model.EncodingProfile
import com.example.domain.model.LoopMode
import com.example.domain.model.VideoSource
import com.example.mediaengine.encoder.EglSurfaceRenderer
import com.example.mediaengine.encoder.SharedHardwareEncoder
import com.example.mediaengine.synchronization.LoopTimestampCoordinator
import com.example.streamingengine.packet.EncodedPacket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer

data class LoopPipelineStatus(
    val isRunning: Boolean = false,
    val currentVideoTitle: String = "No media loaded",
    val currentIndex: Int = 0,
    val totalInQueue: Int = 0,
    val loopIteration: Long = 0L,
    val loopMode: LoopMode = LoopMode.SINGLE_VIDEO,
    val encodedVideoFrames: Long = 0L,
    val encodedAudioFrames: Long = 0L,
    val lastError: String? = null
)

/**
 * Centralized infinite video loop media pipeline.
 * Decodes local or remote videos sequentially via MediaExtractor + MediaCodec, renders frames via
 * OpenGL ES onto a single shared MediaCodec H.264/AAC hardware encoder, and outputs monotonic
 * EncodedPackets continuously until explicitly stopped.
 */
class InfiniteLoopPipeline(
    private val context: Context,
    private val onPacket: (EncodedPacket) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pipelineJob: Job? = null

    private val _status = MutableStateFlow(LoopPipelineStatus())
    val status: StateFlow<LoopPipelineStatus> = _status.asStateFlow()

    @Volatile
    private var activeEncoder: SharedHardwareEncoder? = null

    @Volatile
    private var playlistSources: List<VideoSource> = emptyList()

    @Volatile
    private var currentLoopMode: LoopMode = LoopMode.SINGLE_VIDEO

    @Volatile
    private var currentProfile: EncodingProfile = EncodingProfile()

    fun configureQueue(
        sources: List<VideoSource>,
        loopMode: LoopMode,
        encodingProfile: EncodingProfile
    ) {
        playlistSources = sources
        currentLoopMode = loopMode
        currentProfile = encodingProfile
        _status.value = _status.value.copy(
            totalInQueue = sources.size,
            loopMode = loopMode,
            currentVideoTitle = sources.firstOrNull()?.title ?: "No media loaded"
        )
    }

    fun requestKeyFrame() {
        activeEncoder?.requestKeyFrame()
    }

    @Synchronized
    fun startIfNeeded(
        sources: List<VideoSource>,
        loopMode: LoopMode,
        encodingProfile: EncodingProfile
    ) {
        configureQueue(sources, loopMode, encodingProfile)
        if (pipelineJob?.isActive == true) return
        if (sources.isEmpty()) {
            _status.value = _status.value.copy(
                isRunning = false,
                lastError = "Select at least one video or playlist before starting broadcast."
            )
            return
        }

        pipelineJob = scope.launch {
            Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
            val coordinator = LoopTimestampCoordinator(
                targetFps = encodingProfile.fps,
                audioSampleRate = SharedHardwareEncoder.AUDIO_SAMPLE_RATE
            )
            val encoder = SharedHardwareEncoder(encodingProfile) { packet ->
                if (packet.kind.name == "VIDEO_FRAME") {
                    _status.value = _status.value.copy(
                        encodedVideoFrames = _status.value.encodedVideoFrames + 1
                    )
                } else if (packet.kind.name == "AUDIO_FRAME") {
                    _status.value = _status.value.copy(
                        encodedAudioFrames = _status.value.encodedAudioFrames + 1
                    )
                }
                onPacket(packet)
            }

            var eglRenderer: EglSurfaceRenderer? = null
            try {
                encoder.start()
                activeEncoder = encoder
                val encoderSurface = encoder.inputSurface
                    ?: throw IllegalStateException("MediaCodec encoder input surface unavailable")
                eglRenderer = EglSurfaceRenderer(
                    encoderInputSurface = encoderSurface,
                    targetWidth = encodingProfile.width,
                    targetHeight = encodingProfile.height
                )
                val decoderOutputSurface = eglRenderer.init()

                _status.value = _status.value.copy(
                    isRunning = true,
                    loopIteration = 1L,
                    lastError = null
                )

                var index = 0
                var firstClip = true
                while (isActive) {
                    val queue = playlistSources
                    if (queue.isEmpty()) break
                    if (currentLoopMode == LoopMode.SINGLE_VIDEO) {
                        index = 0
                    } else if (index >= queue.size) {
                        index = 0
                    }

                    val source = queue[index]
                    if (!firstClip) {
                        val isNewCycle = currentLoopMode == LoopMode.SINGLE_VIDEO || index == 0
                        coordinator.onClipTransition(isNewLoopCycle = isNewCycle)
                    }
                    firstClip = false

                    _status.value = _status.value.copy(
                        currentVideoTitle = source.title,
                        currentIndex = index,
                        totalInQueue = queue.size,
                        loopIteration = coordinator.loopIterations + 1L
                    )

                    playSingleSourceThroughEncoder(
                        source = source,
                        decoderOutputSurface = decoderOutputSurface,
                        eglRenderer = eglRenderer,
                        encoder = encoder,
                        coordinator = coordinator,
                        targetFps = encodingProfile.fps,
                        shouldContinue = { isActive }
                    )

                    if (currentLoopMode == LoopMode.PLAYLIST_INFINITE) {
                        index = (index + 1) % queue.size.coerceAtLeast(1)
                    }
                }
            } catch (e: Exception) {
                _status.value = _status.value.copy(
                    lastError = "Encoder pipeline error: ${e.message ?: "unknown failure"}"
                )
            } finally {
                activeEncoder = null
                runCatching { encoder.drainVideoEncoder(endOfStream = true) }
                runCatching { eglRenderer?.release() }
                runCatching { encoder.stopAndRelease() }
                _status.value = _status.value.copy(isRunning = false)
            }
        }
    }

    @Synchronized
    fun stop() {
        pipelineJob?.cancel()
        pipelineJob = null
    }

    private fun playSingleSourceThroughEncoder(
        source: VideoSource,
        decoderOutputSurface: android.view.Surface,
        eglRenderer: EglSurfaceRenderer,
        encoder: SharedHardwareEncoder,
        coordinator: LoopTimestampCoordinator,
        targetFps: Int,
        shouldContinue: () -> Boolean
    ) {
        val extractor = MediaExtractor()
        var videoDecoder: MediaCodec? = null
        var audioExtractor: MediaExtractor? = null
        var audioDecoder: MediaCodec? = null

        val framePeriodNs = 1_000_000_000L / targetFps.coerceIn(15, 60)
        val samplesPerAacFrame = 1024
        val silenceFrameBytes = ByteArray(samplesPerAacFrame * 4) // 16-bit stereo PCM silence

        try {
            if (source.isRemote) {
                extractor.setDataSource(source.uriString, emptyMap())
            } else {
                extractor.setDataSource(context, Uri.parse(source.uriString), null)
            }

            var videoTrackIndex = -1
            var videoFormat: MediaFormat? = null
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null

            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") && videoTrackIndex < 0) {
                    videoTrackIndex = i
                    videoFormat = fmt
                } else if (mime.startsWith("audio/") && audioTrackIndex < 0) {
                    audioTrackIndex = i
                    audioFormat = fmt
                }
            }

            if (videoTrackIndex < 0 || videoFormat == null) {
                throw IllegalStateException("No decodable video track in ${source.title}")
            }

            val vWidth = if (videoFormat.containsKey(MediaFormat.KEY_WIDTH)) videoFormat.getInteger(MediaFormat.KEY_WIDTH) else 1280
            val vHeight = if (videoFormat.containsKey(MediaFormat.KEY_HEIGHT)) videoFormat.getInteger(MediaFormat.KEY_HEIGHT) else 720
            eglRenderer.updateAspectRatio(vWidth, vHeight)

            extractor.selectTrack(videoTrackIndex)
            val vMime = videoFormat.getString(MediaFormat.KEY_MIME)!!
            videoDecoder = MediaCodec.createDecoderByType(vMime).apply {
                configure(videoFormat, decoderOutputSurface, null, 0)
                start()
            }

            if (audioTrackIndex >= 0 && audioFormat != null) {
                audioExtractor = MediaExtractor().apply {
                    if (source.isRemote) setDataSource(source.uriString, emptyMap())
                    else setDataSource(context, Uri.parse(source.uriString), null)
                    selectTrack(audioTrackIndex)
                }
                val aMime = audioFormat.getString(MediaFormat.KEY_MIME)!!
                audioDecoder = MediaCodec.createDecoderByType(aMime).apply {
                    configure(audioFormat, null, null, 0)
                    start()
                }
            }

            val vInfo = MediaCodec.BufferInfo()
            val aInfo = MediaCodec.BufferInfo()
            var videoInputDone = false
            var videoOutputDone = false
            var audioInputDone = (audioDecoder == null)
            var audioOutputDone = (audioDecoder == null)

            var audioSampleRate = if (audioFormat?.containsKey(MediaFormat.KEY_SAMPLE_RATE) == true) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else SharedHardwareEncoder.AUDIO_SAMPLE_RATE
            var audioChannels = if (audioFormat?.containsKey(MediaFormat.KEY_CHANNEL_COUNT) == true) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2

            val wallStartNs = System.nanoTime()
            var clipFirstVideoPtsUs = -1L

            while (!videoOutputDone && shouldContinue()) {
                // 1. Feed video decoder
                if (!videoInputDone) {
                    val inIdx = videoDecoder.dequeueInputBuffer(2_000L)
                    if (inIdx >= 0) {
                        val buf = videoDecoder.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            videoDecoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            videoInputDone = true
                        } else {
                            videoDecoder.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                // 2. Drain video decoder -> render via OpenGL ES -> drain H.264 encoder
                val outIdx = videoDecoder.dequeueOutputBuffer(vInfo, 2_000L)
                if (outIdx >= 0) {
                    val doRender = vInfo.size > 0
                    if ((vInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        videoOutputDone = true
                    }
                    if (clipFirstVideoPtsUs < 0 && doRender) {
                        clipFirstVideoPtsUs = vInfo.presentationTimeUs
                    }

                    videoDecoder.releaseOutputBuffer(outIdx, doRender)
                    if (doRender) {
                        val clipRelPtsUs = (vInfo.presentationTimeUs - clipFirstVideoPtsUs).coerceAtLeast(0L)
                        val monotonicPtsUs = coordinator.mapVideoPtsUs(clipRelPtsUs)

                        // Real-time pacing so live RTMP output stays near 1.0x speed
                        val targetWallNs = wallStartNs + (clipRelPtsUs * 1000L)
                        val sleepNs = targetWallNs - System.nanoTime()
                        if (sleepNs > 1_000_000L) {
                            Thread.sleep((sleepNs / 1_000_000L).coerceAtMost(40L))
                        }

                        eglRenderer.awaitNewFrameAndRender(monotonicPtsUs * 1000L)
                        encoder.drainVideoEncoder(endOfStream = false)
                    }
                }

                // 3. Feed & drain audio decoder or pad silent AAC frames to keep audio continuous
                if (audioDecoder != null && audioExtractor != null && !audioOutputDone) {
                    if (!audioInputDone) {
                        val aInIdx = audioDecoder.dequeueInputBuffer(0L)
                        if (aInIdx >= 0) {
                            val buf = audioDecoder.getInputBuffer(aInIdx)!!
                            val size = audioExtractor.readSampleData(buf, 0)
                            if (size < 0) {
                                audioDecoder.queueInputBuffer(aInIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                audioInputDone = true
                            } else {
                                audioDecoder.queueInputBuffer(aInIdx, 0, size, audioExtractor.sampleTime, 0)
                                audioExtractor.advance()
                            }
                        }
                    }
                    val aOutIdx = audioDecoder.dequeueOutputBuffer(aInfo, 0L)
                    if (aOutIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val newFmt = audioDecoder.outputFormat
                        if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            audioSampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            audioChannels = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    } else if (aOutIdx >= 0) {
                        val outBuf = audioDecoder.getOutputBuffer(aOutIdx)
                        if (outBuf != null && aInfo.size > 0) {
                            val rawPcm = ByteArray(aInfo.size)
                            outBuf.position(aInfo.offset)
                            outBuf.limit(aInfo.offset + aInfo.size)
                            outBuf.get(rawPcm)
                            val normalizedPcm = normalizePcmTo44100Stereo(rawPcm, audioSampleRate, audioChannels)
                            val sampleFrames = normalizedPcm.size / 4
                            val audioPtsUs = coordinator.advanceAudioSamples(sampleFrames)
                            encoder.feedAudioPcm(normalizedPcm, audioPtsUs)
                        }
                        audioDecoder.releaseOutputBuffer(aOutIdx, false)
                        if ((aInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            audioOutputDone = true
                        }
                    }
                } else {
                    // Keep audio PTS caught up with video PTS using silent PCM when video has no audio track
                    while (coordinator.currentAudioPtsUs() + 23_220L < coordinator.currentMasterPtsUs()) {
                        val audioPtsUs = coordinator.advanceAudioSamples(samplesPerAacFrame)
                        encoder.feedAudioPcm(silenceFrameBytes, audioPtsUs)
                    }
                }
            }
        } catch (e: Exception) {
            _status.value = _status.value.copy(
                lastError = "Clip playback warning (${source.title}): ${e.message ?: "decode error"}"
            )
            // Keep video frame alive briefly so loop moves on without black frames or crashing
            val ptsNs = (coordinator.currentMasterPtsUs() + framePeriodNs / 1000L) * 1000L
            eglRenderer.drawFallbackOrLastFrame(ptsNs)
            encoder.drainVideoEncoder(false)
            Thread.sleep(250L)
        } finally {
            runCatching { videoDecoder?.stop() }
            runCatching { videoDecoder?.release() }
            runCatching { audioDecoder?.stop() }
            runCatching { audioDecoder?.release() }
            runCatching { extractor.release() }
            runCatching { audioExtractor?.release() }
        }
    }

    private fun normalizePcmTo44100Stereo(
        input: ByteArray,
        srcSampleRate: Int,
        srcChannels: Int
    ): ByteArray {
        val targetRate = SharedHardwareEncoder.AUDIO_SAMPLE_RATE
        val safeChannels = srcChannels.coerceIn(1, 2)
        val safeRate = srcSampleRate.coerceIn(8000, 192000)
        if (safeRate == targetRate && safeChannels == 2) return input

        val bytesPerSrcFrame = safeChannels * 2
        val srcFrames = input.size / bytesPerSrcFrame
        if (srcFrames <= 0) return ByteArray(0)

        val dstFrames = ((srcFrames.toLong() * targetRate) / safeRate).toInt().coerceAtLeast(1)
        val out = ByteBuffer.allocate(dstFrames * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val srcBuf = ByteBuffer.wrap(input).order(java.nio.ByteOrder.LITTLE_ENDIAN)

        for (i in 0 until dstFrames) {
            val srcIdx = ((i.toLong() * srcFrames) / dstFrames).toInt().coerceIn(0, srcFrames - 1)
            val byteOffset = srcIdx * bytesPerSrcFrame
            val left = srcBuf.getShort(byteOffset)
            val right = if (safeChannels == 2 && byteOffset + 2 < input.size - 1) {
                srcBuf.getShort(byteOffset + 2)
            } else {
                left
            }
            out.putShort(left)
            out.putShort(right)
        }
        return out.array()
    }
}
