package com.example.streamingengine.muxer

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

object FlvTagMuxer {

    fun buildOnMetaDataPayload(
        width: Int,
        height: Int,
        fps: Int,
        videoBitrateKbps: Int,
        audioBitrateKbps: Int,
        audioSampleRate: Int = 44100,
        audioChannels: Int = 2
    ): ByteArray {
        val out = ByteArrayOutputStream()
        Amf0Writer.writeString(out, "@setDataFrame")
        Amf0Writer.writeString(out, "onMetaData")
        val props = linkedMapOf<String, Any>(
            "width" to width.toDouble(),
            "height" to height.toDouble(),
            "videodatarate" to videoBitrateKbps.toDouble(),
            "framerate" to fps.toDouble(),
            "videocodecid" to 7.0, // H.264 / AVC
            "audiodatarate" to audioBitrateKbps.toDouble(),
            "audiosamplerate" to audioSampleRate.toDouble(),
            "audiosamplesize" to 16.0,
            "stereo" to (audioChannels >= 2),
            "audiocodecid" to 10.0, // AAC
            "encoder" to "LoopCast Live Android MediaCodec"
        )
        Amf0Writer.writeEcmaArray(out, props)
        return out.toByteArray()
    }

    fun buildAvcSequenceHeaderPayload(avcConfigRecord: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(5 + avcConfigRecord.size)
        out.write(0x17) // FrameType=1 (keyframe), CodecID=7 (AVC)
        out.write(0x00) // AVCPacketType = 0 (AVC sequence header)
        out.write(0x00) // CompositionTime = 0
        out.write(0x00)
        out.write(0x00)
        out.write(avcConfigRecord)
        return out.toByteArray()
    }

    fun buildAvcVideoPayload(
        avccFrameData: ByteArray,
        isKeyFrame: Boolean,
        compositionTimeMs: Int = 0
    ): ByteArray {
        val out = ByteArrayOutputStream(5 + avccFrameData.size)
        out.write(if (isKeyFrame) 0x17 else 0x27) // Keyframe=1 or Inter=2, CodecID=7 (AVC)
        out.write(0x01) // AVCPacketType = 1 (AVC NALU)
        out.write((compositionTimeMs shr 16) and 0xFF)
        out.write((compositionTimeMs shr 8) and 0xFF)
        out.write(compositionTimeMs and 0xFF)
        out.write(avccFrameData)
        return out.toByteArray()
    }

    fun buildAacSequenceHeaderPayload(audioSpecificConfig: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(2 + audioSpecificConfig.size)
        out.write(0xAF) // SoundFormat=10 (AAC), SoundRate=3 (44kHz), SoundSize=1 (16bit), SoundType=1 (Stereo)
        out.write(0x00) // AACPacketType = 0 (AAC sequence header)
        out.write(audioSpecificConfig)
        return out.toByteArray()
    }

    fun buildAacAudioPayload(rawAacFrame: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(2 + rawAacFrame.size)
        out.write(0xAF)
        out.write(0x01) // AACPacketType = 1 (AAC raw)
        out.write(rawAacFrame)
        return out.toByteArray()
    }
}

object Amf0Writer {
    private const val TYPE_NUMBER = 0x00
    private const val TYPE_BOOLEAN = 0x01
    private const val TYPE_STRING = 0x02
    private const val TYPE_OBJECT = 0x03
    private const val TYPE_NULL = 0x05
    private const val TYPE_ECMA_ARRAY = 0x08
    private const val TYPE_OBJECT_END = 0x09

    fun writeNumber(out: ByteArrayOutputStream, value: Double) {
        out.write(TYPE_NUMBER)
        val buf = ByteBuffer.allocate(8).putDouble(value)
        out.write(buf.array())
    }

    fun writeBoolean(out: ByteArrayOutputStream, value: Boolean) {
        out.write(TYPE_BOOLEAN)
        out.write(if (value) 1 else 0)
    }

    fun writeString(out: ByteArrayOutputStream, value: String) {
        out.write(TYPE_STRING)
        writeUtf8Short(out, value)
    }

    fun writeNull(out: ByteArrayOutputStream) {
        out.write(TYPE_NULL)
    }

    fun writeObject(out: ByteArrayOutputStream, map: Map<String, Any?>) {
        out.write(TYPE_OBJECT)
        for ((k, v) in map) {
            writeUtf8Short(out, k)
            writeValue(out, v)
        }
        out.write(0x00)
        out.write(0x00)
        out.write(TYPE_OBJECT_END)
    }

    fun writeEcmaArray(out: ByteArrayOutputStream, map: Map<String, Any?>) {
        out.write(TYPE_ECMA_ARRAY)
        val lenBuf = ByteBuffer.allocate(4).putInt(map.size)
        out.write(lenBuf.array())
        for ((k, v) in map) {
            writeUtf8Short(out, k)
            writeValue(out, v)
        }
        out.write(0x00)
        out.write(0x00)
        out.write(TYPE_OBJECT_END)
    }

    private fun writeValue(out: ByteArrayOutputStream, value: Any?) {
        when (value) {
            null -> writeNull(out)
            is Number -> writeNumber(out, value.toDouble())
            is Boolean -> writeBoolean(out, value)
            is String -> writeString(out, value)
            is Map<*, *> -> {
                @Suppress("UNCHECKED_CAST")
                writeObject(out, value as Map<String, Any?>)
            }
            else -> writeString(out, value.toString())
        }
    }

    private fun writeUtf8Short(out: ByteArrayOutputStream, value: String) {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        out.write((bytes.size shr 8) and 0xFF)
        out.write(bytes.size and 0xFF)
        out.write(bytes)
    }
}

object Amf0Reader {
    fun readAll(data: ByteArray): List<Any?> {
        val buf = ByteBuffer.wrap(data)
        val result = mutableListOf<Any?>()
        while (buf.hasRemaining()) {
            result.add(readValue(buf))
        }
        return result
    }

    private fun readValue(buf: ByteBuffer): Any? {
        if (!buf.hasRemaining()) return null
        return when (buf.get().toInt() and 0xFF) {
            0x00 -> if (buf.remaining() >= 8) buf.getDouble() else 0.0
            0x01 -> if (buf.hasRemaining()) buf.get().toInt() != 0 else false
            0x02 -> readShortString(buf)
            0x03 -> readObject(buf)
            0x05, 0x06 -> null
            0x08 -> {
                if (buf.remaining() >= 4) buf.getInt()
                readObject(buf)
            }
            0x0A -> {
                val count = if (buf.remaining() >= 4) buf.getInt() else 0
                (0 until count.coerceIn(0, 1024)).map { readValue(buf) }
            }
            0x0C -> {
                val len = if (buf.remaining() >= 4) buf.getInt() else 0
                val bytes = ByteArray(len.coerceIn(0, buf.remaining()))
                buf.get(bytes)
                String(bytes, StandardCharsets.UTF_8)
            }
            else -> null
        }
    }

    private fun readObject(buf: ByteBuffer): Map<String, Any?> {
        val map = linkedMapOf<String, Any?>()
        while (buf.remaining() >= 3) {
            val len = buf.getShort().toInt() and 0xFFFF
            if (len == 0 && buf.hasRemaining() && (buf.get().toInt() and 0xFF) == 0x09) {
                break
            }
            val keyBytes = ByteArray(len.coerceIn(0, buf.remaining()))
            buf.get(keyBytes)
            val key = String(keyBytes, StandardCharsets.UTF_8)
            val value = readValue(buf)
            map[key] = value
        }
        return map
    }

    private fun readShortString(buf: ByteBuffer): String {
        if (buf.remaining() < 2) return ""
        val len = buf.getShort().toInt() and 0xFFFF
        val bytes = ByteArray(len.coerceIn(0, buf.remaining()))
        buf.get(bytes)
        return String(bytes, StandardCharsets.UTF_8)
    }
}
