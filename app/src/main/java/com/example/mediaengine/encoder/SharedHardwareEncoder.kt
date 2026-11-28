package com.example.mediaengine.encoder

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.view.Surface
import com.example.domain.model.EncodingProfile
import com.example.streamingengine.packet.AvcConfigParser
import com.example.streamingengine.packet.EncodedPacket
import com.example.streamingengine.packet.PacketKind
import java.nio.ByteBuffer

/**
 * Shared hardware H.264/AVC and AAC-LC MediaCodec encoder.
 * Emits normalized EncodedPacket objects to the StreamRouter for multi-destination fan-out.
 */
class SharedHardwareEncoder(
    private val profile: EncodingProfile,
    private val onPacket: (EncodedPacket) -> Unit
) {
    private var videoEncoder: MediaCodec? = null
    private var audioEncoder: MediaCodec? = null
    var inputSurface: Surface? = null
        private set

    private val videoBufferInfo = MediaCodec.BufferInfo()
    private val audioBufferInfo = MediaCodec.BufferInfo()

    @Volatile
    private var isStarted = false

    @Volatile
    private var emittedVideoConfig = false

    @Volatile
    private var emittedAudioConfig = false

    @Synchronized
    fun start() {
        if (isStarted) return
        emittedVideoConfig = false
        emittedAudioConfig = false

        val vFormat = MediaFormat.createVideoFormat(
            MediaFormat.MIMETYPE_VIDEO_AVC,
            profile.width,
            profile.height
        ).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, profile.videoBitrateKbps * 1000)
            setInteger(MediaFormat.KEY_FRAME_RATE, profile.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, profile.keyframeIntervalSec.coerceIn(1, 5))
            if (profile.cbrMode) {
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
            }
        }

        val vCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        vCodec.configure(vFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = vCodec.createInputSurface()
        vCodec.start()

        val aFormat = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            AUDIO_SAMPLE_RATE,
            AUDIO_CHANNELS
        ).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, profile.audioBitrateKbps * 1000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }

        val aCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        aCodec.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        aCodec.start()

        videoEncoder = vCodec
        audioEncoder = aCodec
        inputSurface = surface
        isStarted = true
    }

    fun requestKeyFrame() {
        val codec = videoEncoder ?: return
        if (!isStarted) return
        runCatching {
            val params = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            }
            codec.setParameters(params)
        }
    }

    fun drainVideoEncoder(endOfStream: Boolean = false) {
        val codec = videoEncoder ?: return
        if (!isStarted) return
        if (endOfStream) {
            runCatching { codec.signalEndOfInputStream() }
        }
        while (true) {
            val outIndex = codec.dequeueOutputBuffer(videoBufferInfo, 0L)
            if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!endOfStream) break
                break
            } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                emitVideoConfigFromFormat(codec.outputFormat)
            } else if (outIndex >= 0) {
                val buffer = codec.getOutputBuffer(outIndex)
                if (buffer != null && videoBufferInfo.size > 0) {
                    val bytes = ByteArray(videoBufferInfo.size)
                    buffer.position(videoBufferInfo.offset)
                    buffer.limit(videoBufferInfo.offset + videoBufferInfo.size)
                    buffer.get(bytes)

                    val isConfig = (videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (isConfig) {
                        val spsPps = AvcConfigParser.extractSpsPps(bytes)
                        if (spsPps != null) {
                            val avcRecord = AvcConfigParser.buildAvcDecoderConfigRecord(spsPps.first, spsPps.second)
                            emittedVideoConfig = true
                            onPacket(
                                EncodedPacket(
                                    kind = PacketKind.VIDEO_CONFIG,
                                    ptsUs = 0L,
                                    dtsUs = 0L,
                                    isKeyFrame = true,
                                    data = avcRecord,
                                    width = profile.width,
                                    height = profile.height,
                                    fps = profile.fps
                                )
                            )
                        }
                    } else {
                        if (!emittedVideoConfig) {
                            emitVideoConfigFromFormat(codec.outputFormat)
                        }
                        val isKey = (videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                        val avcc = AvcConfigParser.annexBToAvcc(bytes)
                        onPacket(
                            EncodedPacket(
                                kind = PacketKind.VIDEO_FRAME,
                                ptsUs = videoBufferInfo.presentationTimeUs,
                                dtsUs = videoBufferInfo.presentationTimeUs,
                                isKeyFrame = isKey,
                                data = avcc,
                                width = profile.width,
                                height = profile.height,
                                fps = profile.fps
                            )
                        )
                    }
                }
                codec.releaseOutputBuffer(outIndex, false)
                if ((videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            }
        }
    }

    fun feedAudioPcm(pcmBytes: ByteArray, ptsUs: Long) {
        val codec = audioEncoder ?: return
        if (!isStarted) return

        var offset = 0
        while (offset < pcmBytes.size) {
            val inIdx = codec.dequeueInputBuffer(5_000L)
            if (inIdx >= 0) {
                val buf = codec.getInputBuffer(inIdx) ?: break
                buf.clear()
                val chunk = minOf(buf.remaining(), pcmBytes.size - offset)
                buf.put(pcmBytes, offset, chunk)
                val chunkPts = ptsUs + ((offset / 4L) * 1_000_000L / AUDIO_SAMPLE_RATE)
                codec.queueInputBuffer(inIdx, 0, chunk, chunkPts, 0)
                offset += chunk
            } else {
                drainAudioEncoder()
            }
        }
        drainAudioEncoder()
    }

    fun drainAudioEncoder() {
        val codec = audioEncoder ?: return
        if (!isStarted) return
        while (true) {
            val outIndex = codec.dequeueOutputBuffer(audioBufferInfo, 0L)
            if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                break
            } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                emitAudioConfigFromFormat(codec.outputFormat)
            } else if (outIndex >= 0) {
                val buffer = codec.getOutputBuffer(outIndex)
                if (buffer != null && audioBufferInfo.size > 0) {
                    val bytes = ByteArray(audioBufferInfo.size)
                    buffer.position(audioBufferInfo.offset)
                    buffer.limit(audioBufferInfo.offset + audioBufferInfo.size)
                    buffer.get(bytes)

                    val isConfig = (audioBufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (isConfig) {
                        emittedAudioConfig = true
                        onPacket(
                            EncodedPacket(
                                kind = PacketKind.AUDIO_CONFIG,
                                ptsUs = 0L,
                                dtsUs = 0L,
                                isKeyFrame = false,
                                data = bytes,
                                sampleRate = AUDIO_SAMPLE_RATE,
                                channelCount = AUDIO_CHANNELS
                            )
                        )
                    } else {
                        if (!emittedAudioConfig) {
                            emitAudioConfigFromFormat(codec.outputFormat)
                        }
                        onPacket(
                            EncodedPacket(
                                kind = PacketKind.AUDIO_FRAME,
                                ptsUs = audioBufferInfo.presentationTimeUs,
                                dtsUs = audioBufferInfo.presentationTimeUs,
                                isKeyFrame = false,
                                data = bytes,
                                sampleRate = AUDIO_SAMPLE_RATE,
                                channelCount = AUDIO_CHANNELS
                            )
                        )
                    }
                }
                codec.releaseOutputBuffer(outIndex, false)
            }
        }
    }

    private fun emitVideoConfigFromFormat(format: MediaFormat) {
        val csd0 = format.getByteBuffer("csd-0")?.let { toByteArray(it) } ?: return
        val csd1 = format.getByteBuffer("csd-1")?.let { toByteArray(it) }
        val spsPps = AvcConfigParser.extractSpsPps(csd0, csd1) ?: return
        val avcRecord = AvcConfigParser.buildAvcDecoderConfigRecord(spsPps.first, spsPps.second)
        emittedVideoConfig = true
        onPacket(
            EncodedPacket(
                kind = PacketKind.VIDEO_CONFIG,
                ptsUs = 0L,
                dtsUs = 0L,
                isKeyFrame = true,
                data = avcRecord,
                width = profile.width,
                height = profile.height,
                fps = profile.fps
            )
        )
    }

    private fun emitAudioConfigFromFormat(format: MediaFormat) {
        val csd0 = format.getByteBuffer("csd-0")?.let { toByteArray(it) }
            ?: byteArrayOf(0x12, 0x10) // AAC-LC 44.1kHz Stereo fallback ASC
        emittedAudioConfig = true
        onPacket(
            EncodedPacket(
                kind = PacketKind.AUDIO_CONFIG,
                ptsUs = 0L,
                dtsUs = 0L,
                isKeyFrame = false,
                data = csd0,
                sampleRate = AUDIO_SAMPLE_RATE,
                channelCount = AUDIO_CHANNELS
            )
        )
    }

    private fun toByteArray(buffer: ByteBuffer): ByteArray {
        val dup = buffer.duplicate()
        val arr = ByteArray(dup.remaining())
        dup.get(arr)
        return arr
    }

    @Synchronized
    fun stopAndRelease() {
        isStarted = false
        runCatching { videoEncoder?.stop() }
        runCatching { videoEncoder?.release() }
        runCatching { audioEncoder?.stop() }
        runCatching { audioEncoder?.release() }
        runCatching { inputSurface?.release() }
        videoEncoder = null
        audioEncoder = null
        inputSurface = null
    }

    companion object {
        const val AUDIO_SAMPLE_RATE = 44100
        const val AUDIO_CHANNELS = 2
    }
}
